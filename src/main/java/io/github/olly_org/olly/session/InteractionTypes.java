package io.github.olly_org.olly.session;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class InteractionTypes {
  private final Map<InteractionKind, InteractionType> byKind;

  InteractionTypes(List<InteractionType> types) {
    this.byKind =
        types.stream()
            .collect(
                Collectors.toUnmodifiableMap(
                    InteractionType::kind,
                    Function.identity(),
                    (first, second) -> {
                      throw new IllegalStateException(
                          "Two interaction types registered for kind '" + first.kind() + "'.");
                    }));
  }

  public Optional<InteractionType> find(InteractionKind kind) {
    return Optional.ofNullable(byKind.get(kind));
  }

  public InteractionType require(InteractionKind kind) {
    InteractionType type = byKind.get(kind);
    if (type == null) {
      throw new UnknownInteractionKindException(kind, byKind.keySet());
    }
    return type;
  }

  public Collection<InteractionType> all() {
    return byKind.values();
  }
}
