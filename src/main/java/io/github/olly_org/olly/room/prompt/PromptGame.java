package io.github.olly_org.olly.room.prompt;

import io.github.olly_org.olly.room.Participant;
import io.github.olly_org.olly.room.RoomGame;
import io.github.olly_org.olly.room.RoomInput;
import io.github.olly_org.olly.room.RoomInputException;
import io.github.olly_org.olly.room.RoomTransition;
import io.github.olly_org.olly.room.Viewer;
import io.github.olly_org.olly.room.prompt.PromptState.Phase;
import io.github.olly_org.olly.room.prompt.PromptState.Submission;
import io.github.olly_org.olly.session.SessionKind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Jackbox-style prompt game: players submit answers to a prompt, vote on anonymized submissions
 * (never their own), then reveal authors and award points to the authors.
 */
@Component
class PromptGame implements RoomGame<PromptState> {
  static final int MIN_PLAYERS = 2;
  static final int MAX_PROMPT_LENGTH = 300;
  static final int MIN_PHASE_SECONDS = 1;
  static final int MAX_PHASE_SECONDS = 300;
  static final int DEFAULT_SUBMIT_SECONDS = 60;
  static final int DEFAULT_VOTE_SECONDS = 45;
  static final long POINTS_PER_VOTE = 100;
  static final long WINNER_BONUS = 200;

  private final TextModerator moderator;
  private final JsonMapper json;

  @Autowired
  PromptGame(TextModerator moderator, JsonMapper json) {
    this.moderator = moderator;
    this.json = json;
  }

  @Override
  public SessionKind kind() {
    return SessionKind.PROMPT;
  }

  @Override
  public RoomTransition<PromptState> initialState(UUID roomId, Instant now) {
    return RoomTransition.of(PromptState.initial());
  }

  @Override
  public RoomTransition<PromptState> onJoin(
      PromptState state, Participant participant, Instant now) {
    if (state.phase() == Phase.FINISHED) {
      throw new RoomInputException("The game has already finished.");
    }
    Map<UUID, String> players = new LinkedHashMap<>(state.players());
    players.put(participant.id(), participant.displayName());
    Map<UUID, Long> scores = new LinkedHashMap<>(state.scores());
    scores.putIfAbsent(participant.id(), 0L);
    PromptState next =
        new PromptState(
            state.phase(),
            state.round(),
            state.prompt(),
            state.submitSeconds(),
            state.voteSeconds(),
            state.deadline(),
            players,
            scores,
            state.submissions(),
            state.votes(),
            state.winners(),
            state.roundPoints());
    return RoomTransition.withDeadline(next, next.deadline());
  }

  @Override
  public RoomTransition<PromptState> onInput(PromptState state, RoomInput input, Instant now) {
    if (state.phase() == Phase.FINISHED) {
      throw new RoomInputException("The game has already finished.");
    }
    return switch (input.kind()) {
      case "start_round" -> startRound(state, input, now);
      case "submit" -> submitAnswer(state, input, now);
      case "moderate" -> moderateSubmission(state, input, now);
      case "close_submissions" -> closeSubmissionsByHost(state, input, now);
      case "vote" -> castVote(state, input, now);
      case "close_voting" -> closeVotingByHost(state, input, now);
      case "finish" -> finishGame(state, input);
      default -> throw new RoomInputException("Unknown prompt input '" + input.kind() + "'.");
    };
  }

  @Override
  public RoomTransition<PromptState> onTick(PromptState state, Instant now) {
    if (state.deadline() == null || state.deadline().isAfter(now)) {
      return RoomTransition.withDeadline(state, state.deadline());
    }
    return switch (state.phase()) {
      case SUBMITTING -> advanceFromSubmitting(state, now);
      case VOTING -> revealAndScore(state);
      case LOBBY, REVEAL, FINISHED -> RoomTransition.of(state);
    };
  }

  @Override
  public JsonNode view(PromptState state, Viewer viewer) {
    ObjectNode root = JsonNodeFactory.instance.objectNode();
    root.put("phase", state.phase().name());
    root.put("round", state.round());
    if (state.prompt() != null) {
      root.put("prompt", state.prompt());
    } else {
      root.putNull("prompt");
    }
    if (state.deadline() != null) {
      root.put("deadline", state.deadline().toString());
    } else {
      root.putNull("deadline");
    }
    root.put("viewerRole", viewer instanceof Viewer.Host ? "HOST" : "PLAYER");

    ArrayNode playersNode = root.putArray("players");
    for (RankedPlayer entry : rankedPlayers(state)) {
      playersNode
          .addObject()
          .put("id", entry.id().toString())
          .put("displayName", entry.displayName())
          .put("score", entry.score())
          .put("rank", entry.rank());
    }

    switch (state.phase()) {
      case LOBBY -> root.put("minPlayers", MIN_PLAYERS);
      case SUBMITTING -> addSubmittingView(root, state, viewer);
      case VOTING -> addVotingView(root, state, viewer);
      case REVEAL, FINISHED -> addRevealView(root, state);
    }
    return root;
  }

  @Override
  public byte[] serialize(PromptState state) {
    return json.writeValueAsBytes(state);
  }

  @Override
  public PromptState deserialize(byte[] bytes) {
    return json.readValue(bytes, PromptState.class);
  }

  private RoomTransition<PromptState> startRound(PromptState state, RoomInput input, Instant now) {
    requireHost(input.actor(), "Only the host can start a round.");
    if (state.phase() != Phase.LOBBY && state.phase() != Phase.REVEAL) {
      throw new RoomInputException(
          "Cannot start a new round while in phase " + state.phase() + ".");
    }
    if (state.players().size() < MIN_PLAYERS) {
      throw new RoomInputException(
          "At least " + MIN_PLAYERS + " players must join before starting a round.");
    }
    JsonNode promptNode = input.payload().get("prompt");
    if (promptNode == null || !promptNode.isString() || promptNode.stringValue().isBlank()) {
      throw new RoomInputException("A non-blank prompt is required.");
    }
    String prompt = promptNode.stringValue().strip();
    if (prompt.length() > MAX_PROMPT_LENGTH) {
      throw new RoomInputException("Prompt can be at most " + MAX_PROMPT_LENGTH + " characters.");
    }
    int submitSeconds = readDuration(input.payload(), "submitSeconds", state.submitSeconds());
    int voteSeconds = readDuration(input.payload(), "voteSeconds", state.voteSeconds());
    Instant deadline = now.plusSeconds(submitSeconds);

    PromptState next =
        new PromptState(
            Phase.SUBMITTING,
            state.round() + 1,
            prompt,
            submitSeconds,
            voteSeconds,
            deadline,
            state.players(),
            state.scores(),
            Map.of(),
            Map.of(),
            List.of(),
            Map.of());
    return RoomTransition.withDeadline(next, deadline);
  }

  private RoomTransition<PromptState> submitAnswer(
      PromptState state, RoomInput input, Instant now) {
    UUID playerId = requirePlayer(input.actor(), "Only joined players can submit an answer.");
    if (state.phase() != Phase.SUBMITTING) {
      throw new RoomInputException("Submissions are not open right now.");
    }
    if (!state.players().containsKey(playerId)) {
      throw new RoomInputException("You must join the room before submitting.");
    }
    if (state.deadline() != null && now.isAfter(state.deadline())) {
      throw new RoomInputException("The submission window has closed.");
    }

    JsonNode textNode = input.payload().get("text");
    String rawText = textNode != null && textNode.isString() ? textNode.stringValue() : null;
    String moderated = moderator.moderate(rawText);

    // Deterministic anonymized id per round and player so sorting by id never reveals join order.
    String submissionId = submissionIdFor(state.round(), playerId);
    Submission existing = state.submissions().get(submissionId);
    if (existing != null && existing.hidden()) {
      throw new RoomInputException("Your submission was removed by moderation.");
    }

    Map<String, Submission> submissions = new LinkedHashMap<>(state.submissions());
    submissions.put(
        submissionId,
        existing == null
            ? new Submission(submissionId, playerId, moderated, false)
            : existing.withText(moderated));

    PromptState updated =
        new PromptState(
            state.phase(),
            state.round(),
            state.prompt(),
            state.submitSeconds(),
            state.voteSeconds(),
            state.deadline(),
            state.players(),
            state.scores(),
            submissions,
            state.votes(),
            state.winners(),
            state.roundPoints());

    if (allPlayersSubmitted(updated)) {
      return advanceFromSubmitting(updated, now);
    }
    return RoomTransition.withDeadline(updated, updated.deadline());
  }

  private RoomTransition<PromptState> moderateSubmission(
      PromptState state, RoomInput input, Instant now) {
    requireHost(input.actor(), "Only the host can moderate submissions.");
    if (state.phase() != Phase.SUBMITTING && state.phase() != Phase.VOTING) {
      throw new RoomInputException(
          "Submissions can only be moderated during submitting or voting.");
    }
    JsonNode idNode = input.payload().get("submissionId");
    if (idNode == null || !idNode.isString() || idNode.stringValue().isBlank()) {
      throw new RoomInputException("submissionId is required.");
    }
    String submissionId = idNode.stringValue().strip();
    Submission existing = state.submissions().get(submissionId);
    if (existing == null) {
      throw new RoomInputException("Submission '" + submissionId + "' was not found.");
    }
    boolean hidden = input.payload().path("hidden").asBoolean(true);

    Map<String, Submission> submissions = new LinkedHashMap<>(state.submissions());
    submissions.put(submissionId, existing.withHidden(hidden));

    Map<UUID, String> votes = new LinkedHashMap<>(state.votes());
    if (hidden) {
      votes.entrySet().removeIf(entry -> entry.getValue().equals(submissionId));
    }

    PromptState updated =
        new PromptState(
            state.phase(),
            state.round(),
            state.prompt(),
            state.submitSeconds(),
            state.voteSeconds(),
            state.deadline(),
            state.players(),
            state.scores(),
            submissions,
            votes,
            state.winners(),
            state.roundPoints());

    if (updated.phase() == Phase.VOTING) {
      if (visibleSubmissions(updated).size() < 2 || allEligiblePlayersVoted(updated)) {
        return revealAndScore(updated);
      }
    }
    return RoomTransition.withDeadline(updated, updated.deadline());
  }

  private RoomTransition<PromptState> closeSubmissionsByHost(
      PromptState state, RoomInput input, Instant now) {
    requireHost(input.actor(), "Only the host can close submissions.");
    if (state.phase() != Phase.SUBMITTING) {
      throw new RoomInputException("Submissions are not open.");
    }
    return advanceFromSubmitting(state, now);
  }

  private RoomTransition<PromptState> castVote(PromptState state, RoomInput input, Instant now) {
    UUID playerId = requirePlayer(input.actor(), "Only joined players can vote.");
    if (state.phase() != Phase.VOTING) {
      throw new RoomInputException("Voting is not open right now.");
    }
    if (!state.players().containsKey(playerId)) {
      throw new RoomInputException("You must join the room before voting.");
    }
    if (state.deadline() != null && now.isAfter(state.deadline())) {
      throw new RoomInputException("Voting has closed.");
    }
    JsonNode idNode = input.payload().get("submissionId");
    if (idNode == null || !idNode.isString() || idNode.stringValue().isBlank()) {
      throw new RoomInputException("submissionId is required.");
    }
    String submissionId = idNode.stringValue().strip();
    Submission target = state.submissions().get(submissionId);
    if (target == null || target.hidden()) {
      throw new RoomInputException("Submission '" + submissionId + "' isn't available for voting.");
    }
    if (target.authorId().equals(playerId)) {
      throw new RoomInputException("You can't vote for your own submission.");
    }

    Map<UUID, String> votes = new LinkedHashMap<>(state.votes());
    votes.put(playerId, submissionId);

    PromptState updated =
        new PromptState(
            state.phase(),
            state.round(),
            state.prompt(),
            state.submitSeconds(),
            state.voteSeconds(),
            state.deadline(),
            state.players(),
            state.scores(),
            state.submissions(),
            votes,
            state.winners(),
            state.roundPoints());

    if (allEligiblePlayersVoted(updated)) {
      return revealAndScore(updated);
    }
    return RoomTransition.withDeadline(updated, updated.deadline());
  }

  private RoomTransition<PromptState> closeVotingByHost(
      PromptState state, RoomInput input, Instant now) {
    requireHost(input.actor(), "Only the host can close voting.");
    if (state.phase() != Phase.VOTING) {
      throw new RoomInputException("Voting is not open.");
    }
    return revealAndScore(state);
  }

  private RoomTransition<PromptState> finishGame(PromptState state, RoomInput input) {
    requireHost(input.actor(), "Only the host can finish the game.");
    PromptState finished =
        new PromptState(
            Phase.FINISHED,
            state.round(),
            state.prompt(),
            state.submitSeconds(),
            state.voteSeconds(),
            null,
            state.players(),
            state.scores(),
            state.submissions(),
            state.votes(),
            state.winners(),
            state.roundPoints());
    return RoomTransition.of(finished);
  }

  private RoomTransition<PromptState> advanceFromSubmitting(PromptState state, Instant now) {
    List<Submission> visible = visibleSubmissions(state);
    if (visible.size() < 2) {
      return revealAndScore(state);
    }
    Instant voteDeadline = now.plusSeconds(state.voteSeconds());
    PromptState voting =
        new PromptState(
            Phase.VOTING,
            state.round(),
            state.prompt(),
            state.submitSeconds(),
            state.voteSeconds(),
            voteDeadline,
            state.players(),
            state.scores(),
            state.submissions(),
            Map.of(),
            List.of(),
            Map.of());
    return RoomTransition.withDeadline(voting, voteDeadline);
  }

  private RoomTransition<PromptState> revealAndScore(PromptState state) {
    List<Submission> visible = visibleSubmissions(state);
    Map<String, Long> voteCounts = new HashMap<>();
    for (Submission submission : visible) {
      voteCounts.put(submission.id(), 0L);
    }
    for (String votedSubmissionId : state.votes().values()) {
      voteCounts.computeIfPresent(votedSubmissionId, (_, count) -> count + 1);
    }

    long maxVotes = voteCounts.values().stream().mapToLong(Long::longValue).max().orElse(0L);
    List<String> winners =
        maxVotes == 0
            ? List.of()
            : voteCounts.entrySet().stream()
                .filter(entry -> entry.getValue() == maxVotes)
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    Set<String> winnerSet = Set.copyOf(winners);

    Map<UUID, Long> roundPoints = new LinkedHashMap<>();
    for (Submission submission : visible) {
      long votesForSubmission = voteCounts.getOrDefault(submission.id(), 0L);
      long points = votesForSubmission * POINTS_PER_VOTE;
      if (winnerSet.contains(submission.id())) {
        points += WINNER_BONUS;
      }
      if (points > 0) {
        roundPoints.merge(submission.authorId(), points, Long::sum);
      }
    }

    Map<UUID, Long> scores = new LinkedHashMap<>(state.scores());
    roundPoints.forEach((authorId, pts) -> scores.merge(authorId, pts, Long::sum));

    PromptState revealed =
        new PromptState(
            Phase.REVEAL,
            state.round(),
            state.prompt(),
            state.submitSeconds(),
            state.voteSeconds(),
            null,
            state.players(),
            scores,
            state.submissions(),
            state.votes(),
            winners,
            roundPoints);
    return RoomTransition.withPoints(revealed, null, roundPoints);
  }

  private void addSubmittingView(ObjectNode root, PromptState state, Viewer viewer) {
    root.put("submittedCount", state.submissions().size());
    root.put("totalPlayers", state.players().size());
    switch (viewer) {
      case Viewer.Player player -> {
        Submission own =
            state.submissions().get(submissionIdFor(state.round(), player.participantId()));
        if (own == null) {
          root.putNull("yourSubmission");
        } else {
          root.putObject("yourSubmission")
              .put("id", own.id())
              .put("text", own.text())
              .put("hidden", own.hidden());
        }
      }
      case Viewer.Host _ -> {
        ArrayNode list = root.putArray("submissions");
        state.submissions().values().stream()
            .sorted(Comparator.comparing(Submission::id))
            .forEach(sub ->
                list.addObject()
                    .put("id", sub.id())
                    .put("text", sub.text())
                    .put("hidden", sub.hidden()));
      }
    }
  }

  private void addVotingView(ObjectNode root, PromptState state, Viewer viewer) {
    List<Submission> visible = visibleSubmissions(state);
    root.put("votedCount", state.votes().size());
    root.put("eligibleVoterCount", eligibleVoters(state).size());
    ArrayNode list = root.putArray("submissions");
    for (Submission sub : visible) {
      ObjectNode item = list.addObject().put("id", sub.id()).put("text", sub.text());
      if (viewer instanceof Viewer.Player player) {
        item.put("isOwn", sub.authorId().equals(player.participantId()));
      }
    }
    if (viewer instanceof Viewer.Player player) {
      String chosen = state.votes().get(player.participantId());
      if (chosen != null) {
        root.put("yourVote", chosen);
      } else {
        root.putNull("yourVote");
      }
    } else {
      long hiddenCount = state.submissions().values().stream().filter(Submission::hidden).count();
      root.put("hiddenCount", hiddenCount);
    }
  }

  private void addRevealView(ObjectNode root, PromptState state) {
    List<Submission> visible = visibleSubmissions(state);
    Map<String, Long> voteCounts = new HashMap<>();
    visible.forEach(s -> voteCounts.put(s.id(), 0L));
    state.votes().values().forEach(id -> voteCounts.computeIfPresent(id, (_, c) -> c + 1));
    Set<String> winnerSet = Set.copyOf(state.winners());

    List<Submission> ordered =
        visible.stream()
            .sorted(
                Comparator.comparingLong((Submission s) -> voteCounts.getOrDefault(s.id(), 0L))
                    .reversed()
                    .thenComparing(Submission::id))
            .toList();

    ArrayNode submissionsNode = root.putArray("submissions");
    for (Submission sub : ordered) {
      long count = voteCounts.getOrDefault(sub.id(), 0L);
      boolean winner = winnerSet.contains(sub.id());
      long points = count * POINTS_PER_VOTE + (winner ? WINNER_BONUS : 0L);
      submissionsNode
          .addObject()
          .put("id", sub.id())
          .put("text", sub.text())
          .put("authorId", sub.authorId().toString())
          .put("authorName", state.players().getOrDefault(sub.authorId(), "Unknown"))
          .put("votes", count)
          .put("winner", winner)
          .put("pointsAwarded", points);
    }
    ArrayNode winnersNode = root.putArray("winners");
    state.winners().forEach(winnersNode::add);
  }

  private static boolean allPlayersSubmitted(PromptState state) {
    if (state.players().isEmpty()) {
      return false;
    }
    Set<UUID> authors =
        state.submissions().values().stream().map(Submission::authorId).collect(Collectors.toSet());
    return authors.containsAll(state.players().keySet());
  }

  private static List<Submission> visibleSubmissions(PromptState state) {
    return state.submissions().values().stream()
        .filter(sub -> !sub.hidden())
        .sorted(Comparator.comparing(Submission::id))
        .toList();
  }

  private static Set<UUID> eligibleVoters(PromptState state) {
    List<Submission> visible = visibleSubmissions(state);
    return state.players().keySet().stream()
        .filter(playerId -> visible.stream().anyMatch(sub -> !sub.authorId().equals(playerId)))
        .collect(Collectors.toSet());
  }

  private static boolean allEligiblePlayersVoted(PromptState state) {
    Set<UUID> eligible = eligibleVoters(state);
    return !eligible.isEmpty() && state.votes().keySet().containsAll(eligible);
  }

  private static List<RankedPlayer> rankedPlayers(PromptState state) {
    List<Map.Entry<UUID, String>> sorted =
        state.players().entrySet().stream()
            .sorted(
                Comparator.comparingLong(
                        (Map.Entry<UUID, String> e) -> state.scores().getOrDefault(e.getKey(), 0L))
                    .reversed()
                    .thenComparing(Map.Entry::getValue)
                    .thenComparing(Map.Entry::getKey))
            .toList();
    List<RankedPlayer> ranked = new ArrayList<>(sorted.size());
    int rank = 0;
    long previousScore = -1;
    for (int i = 0; i < sorted.size(); i++) {
      Map.Entry<UUID, String> entry = sorted.get(i);
      long score = state.scores().getOrDefault(entry.getKey(), 0L);
      if (i == 0 || score != previousScore) {
        rank = i + 1;
        previousScore = score;
      }
      ranked.add(new RankedPlayer(entry.getKey(), entry.getValue(), score, rank));
    }
    return ranked;
  }

  private static String submissionIdFor(int round, UUID authorId) {
    return UUID.nameUUIDFromBytes((round + ":" + authorId).getBytes(StandardCharsets.UTF_8))
        .toString();
  }

  private static int readDuration(JsonNode payload, String field, int fallback) {
    JsonNode node = payload.get(field);
    if (node == null || node.isNull()) {
      return fallback;
    }
    if (!node.isIntegralNumber()) {
      throw new RoomInputException(field + " must be a whole number of seconds.");
    }
    int seconds = node.asInt();
    if (seconds < MIN_PHASE_SECONDS || seconds > MAX_PHASE_SECONDS) {
      throw new RoomInputException(
          field + " must be between " + MIN_PHASE_SECONDS + " and " + MAX_PHASE_SECONDS + ".");
    }
    return seconds;
  }

  private static void requireHost(Viewer actor, String message) {
    if (!(actor instanceof Viewer.Host)) {
      throw new RoomInputException(message);
    }
  }

  private static UUID requirePlayer(Viewer actor, String message) {
    if (actor instanceof Viewer.Player player) {
      return player.participantId();
    }
    throw new RoomInputException(message);
  }

  private record RankedPlayer(UUID id, String displayName, long score, int rank) {}
}
