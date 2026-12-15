package mealplanner.controller;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import mealplanner.agent.KitchenActions;
import mealplanner.agent.PlanGenerationResult;
import mealplanner.agent.Recommendation;
import mealplanner.agent.RecipeGenerationResult;
import mealplanner.agent.RecommendationResult;
import mealplanner.model.PlanPriority;
import mealplanner.model.PlanRequest;
import mealplanner.model.PlannedMeal.MealType;
import mealplanner.model.UserProfile;
import mealplanner.model.ValidationResult;

/**
 * Implements the kitchen assistant's action tools on top of the
 * {@link MealPlanningFacade} (Stage 3 improvement). Every action goes through
 * the facade methods that the GUI and CLI already use, so profile validation,
 * plan validation, the shopping-list observer and the edit history behave the
 * same no matter how the request was made.
 */
final class AssistantActions implements KitchenActions {

    private final MealPlanningFacade facade;

    AssistantActions(MealPlanningFacade facade) {
        this.facade = facade;
    }

    @Override
    public String setRestrictions(List<String> restrictions) {
        UserProfile profile = facade.getProfile();
        Set<String> values = new LinkedHashSet<>();
        for (String r : restrictions) {
            values.add(r.trim().toLowerCase(Locale.ROOT));
        }
        profile.setRestrictions(values);
        return "Saved. Dietary restrictions: " + (profile.getRestrictions().isEmpty() ? "(none)"
            : String.join(", ", profile.getRestrictions()));
    }

    @Override
    public String setBudget(double weeklyBudget) {
        facade.getProfile().setWeeklyBudget(weeklyBudget);
        return String.format("Saved. Weekly budget: $%.2f", facade.getProfile().getWeeklyBudget());
    }

    @Override
    public String generatePlan(int days, List<String> mealTypes, String priority) {
        Set<MealType> types = EnumSet.noneOf(MealType.class);
        for (String t : mealTypes) {
            types.add(MealType.parse(t));
        }
        PlanRequest req = new PlanRequest(facade.getProfile(), LocalDate.now(), priority(priority), "", days, types, 2);
        List<String> errors = req.validationErrors();
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
        PlanGenerationResult r = facade.generatePlan(req);
        StringBuilder sb = new StringBuilder(r.accepted()
            ? "Plan ACCEPTED after validation and saved as the current plan (the shopping list now follows it).\n"
            : "Plan NOT accepted; the current plan was not changed.\n");
        if (r.plan() != null) {
            sb.append(r.plan().describe()).append('\n');
        }
        appendValidation(sb, r.validation());
        return sb.toString().trim();
    }

    @Override
    public String recommend(String priority, String instruction) {
        PlanRequest req = PlanRequest.simple(facade.getProfile(), priority(priority), instruction);
        RecommendationResult r = facade.recommendRecipes(req, 5);
        StringBuilder sb = new StringBuilder("Recommendations (" + r.strategyName() + "):\n");
        for (Recommendation rec : r.recommendations()) {
            sb.append("- ").append(rec.recipe().getId()).append(' ').append(rec.recipe().getName())
                .append(": ").append(rec.reason()).append('\n');
        }
        if (r.recommendations().isEmpty()) {
            sb.append("(none)\n");
        }
        r.notes().forEach(n -> sb.append("Note: ").append(n).append('\n'));
        return sb.toString().trim();
    }

    @Override
    public String generateRecipe(String instruction) {
        PlanRequest req = PlanRequest.simple(facade.getProfile(), PlanPriority.PANTRY_FIRST, instruction);
        RecipeGenerationResult r = facade.generateRecipe(req);
        if (!r.success()) {
            return "Recipe generation failed: " + r.message();
        }
        StringBuilder sb = new StringBuilder(r.message()).append('\n').append(r.recipe().describe());
        appendValidation(sb, r.validation());
        return sb.append("\n(Not saved to the recipe collection.)").toString().trim();
    }

    private static PlanPriority priority(String text) {
        return text == null || text.isBlank() ? PlanPriority.PANTRY_FIRST : PlanPriority.parse(text);
    }

    private static void appendValidation(StringBuilder sb, ValidationResult v) {
        if (v == null) {
            return;
        }
        v.getErrors().forEach(e -> sb.append("Problem: ").append(e).append('\n'));
        v.getWarnings().forEach(w -> sb.append("Warning: ").append(w).append('\n'));
    }
}
