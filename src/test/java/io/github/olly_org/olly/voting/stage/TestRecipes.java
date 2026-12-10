package io.github.olly_org.olly.voting.stage;

import java.util.List;

/** The built-in recipes, for tests outside this package. */
public final class TestRecipes {
  private TestRecipes() {}

  public static Recipes builtIn() {
    return new Recipes(List.of(new RecipeConfiguration().pollRecipe()));
  }
}
