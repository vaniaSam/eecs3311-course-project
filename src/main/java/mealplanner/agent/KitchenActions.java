package mealplanner.agent;

import java.util.List;

/**
 * Actions the {@link KitchenAssistant} may take on the user's behalf (added in
 * Stage 3 after the KUMA evaluation). Each action is implemented by the
 * application facade with the same validated code that the GUI and CLI use, so
 * a plain-English request such as "set my restriction to vegetarian" or "make
 * a 3-day dinner plan" really changes the profile or creates a validated,
 * saved plan instead of the model only describing one.
 *
 * <p>Every method returns a short user-facing result, or throws
 * {@link IllegalArgumentException} for invalid input; the assistant shows the
 * error message to the model as an observation.</p>
 */
public interface KitchenActions {

    /** Replaces the dietary restrictions (an empty list clears them). */
    String setRestrictions(List<String> restrictions);

    /** Sets the weekly budget in dollars. */
    String setBudget(double weeklyBudget);

    /**
     * Generates a plan with the real planner (strategy ranking, LLM proposal
     * and validation). An accepted plan becomes the current plan, so the
     * shopping list follows it.
     *
     * @param days      1 to 7
     * @param mealTypes e.g. ["dinner"]; empty means dinner
     * @param priority  "pantry" or "budget"; blank means pantry first
     */
    String generatePlan(int days, List<String> mealTypes, String priority);

    /** Strategy-ranked recommendations that respect the saved restrictions. */
    String recommend(String priority, String instruction);

    /** Generates (but does not save) a new recipe that is validated against the profile. */
    String generateRecipe(String instruction);
}
