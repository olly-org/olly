package io.github.olly_org.olly.voting.stage;

import io.github.olly_org.olly.session.InteractionKind;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The built-in kinds' recipes. */
@Configuration(proxyBeanMethods = false)
class RecipeConfiguration {
  @Bean
  Recipe pollRecipe() {
    return new Recipe(
        InteractionKind.POLL,
        new ChoiceInput(),
        new CountAggregator(),
        new PluralityResolver(),
        new NoScorer());
  }

  @Bean
  Recipe quizRecipe() {
    return new Recipe(
        InteractionKind.QUIZ,
        new ChoiceInput(),
        new CountAggregator(),
        new AnswerKeyResolver(),
        new SpeedScorer());
  }
}
