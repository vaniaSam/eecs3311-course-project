package mealplanner.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import mealplanner.model.MealPlan;
import mealplanner.model.PantryItem;
import mealplanner.model.Recipe;
import mealplanner.model.ShoppingList;
import mealplanner.model.UserProfile;
import mealplanner.model.ValidationResult;
import mealplanner.service.PantryService;
import mealplanner.service.RecipeMatch;
import mealplanner.service.RecipeService;

/**
 * Builds the tool set for the {@link KitchenAssistant}. Each tool wraps an
 * existing service method, so the assistant reasons over the same data and
 * rules as the rest of the application. Look-up tools are always present;
 * action tools (profile changes, plan generation, recommendations, recipe
 * generation) are added when {@link KitchenActions} are supplied.
 */
public final class KitchenTools {

    private KitchenTools() {
    }

    /** Read-only tools only. */
    public static List<AgentTool> create(RecipeService recipes, PantryService pantry, PlanValidator validator,
                                         Supplier<UserProfile> profile, Supplier<MealPlan> plan,
                                         Supplier<ShoppingList> shoppingList) {
        return create(recipes, pantry, validator, profile, plan, shoppingList, null);
    }

    /** Look-up tools plus, when {@code actions} is not {@code null}, the action tools. */
    public static List<AgentTool> create(RecipeService recipes, PantryService pantry, PlanValidator validator,
                                         Supplier<UserProfile> profile, Supplier<MealPlan> plan,
                                         Supplier<ShoppingList> shoppingList, KitchenActions actions) {
        List<AgentTool> tools = new ArrayList<>();
        tools.add(AgentTool.of("search_recipes", "keyword search over the recipe collection (names, ingredients, tags); not for the user's plan. "
            + "input: {\"query\":\"vegan pasta\"}", in -> searchAnyWords(recipes, JsonExtractor.string(in, "query", ""))));
        tools.add(AgentTool.of("recipes_with_ingredients", "recipes using any of the given ingredients, cookable "
            + "first. input: {\"ingredients\":\"egg, spinach\"}", in -> {
                List<String> names = new ArrayList<>();
                for (String s : JsonExtractor.string(in, "ingredients", "").split(",")) {
                    if (!s.isBlank()) {
                        names.add(s.trim());
                    }
                }
                if (names.isEmpty()) {
                    throw new IllegalArgumentException("ingredients is required");
                }
                List<RecipeMatch> found = recipes.findUsingNames(names, pantry.getPantry());
                StringBuilder sb = new StringBuilder();
                found.stream().limit(10).forEach(m -> sb.append(m.summary()).append('\n'));
                return found.isEmpty() ? "No recipes use those ingredients." : sb.toString();
            }));
        tools.add(AgentTool.of("get_recipe", "full recipe details. input: {\"id\":\"r03\"}", in -> {
            String id = JsonExtractor.string(in, "id", "");
            return recipes.findByIdOrName(id).map(Recipe::describe)
                .orElseThrow(() -> new IllegalArgumentException("unknown recipe id " + id));
        }));
        tools.add(AgentTool.of("check_recipe_for_user", "checks a recipe against the user's restrictions and "
            + "dislikes. input: {\"id\":\"r03\"}", in -> {
                String id = JsonExtractor.string(in, "id", "");
                Recipe r = recipes.findByIdOrName(id)
                    .orElseThrow(() -> new IllegalArgumentException("unknown recipe id " + id));
                ValidationResult v = validator.checkRecipe(r, profile.get());
                return v.isValid() ? "OK for this user (keyword check only). " + v.getWarnings()
                    : "NOT suitable: " + String.join("; ", v.getErrors());
            }));
        tools.add(AgentTool.of("list_pantry", "all pantry items with quantities and expiry dates. input: {}",
            in -> {
                StringBuilder sb = new StringBuilder();
                for (PantryItem i : pantry.getPantry().getItems()) {
                    sb.append(i).append(i.isExpired() ? " [EXPIRED]" : "").append('\n');
                }
                return sb.length() == 0 ? "The pantry is empty." : sb.toString();
            }));
        tools.add(AgentTool.of("expiring_items", "non-expired items expiring within N days. input: {\"days\":3}",
            in -> {
                int days = in.has("days") ? in.get("days").getAsInt() : 3;
                List<PantryItem> items = pantry.expiringWithin(days);
                return items.isEmpty() ? "Nothing expires within " + days + " days." : join(items);
            }));
        tools.add(AgentTool.of("list_leftovers", "usable leftovers. input: {}", in -> {
            List<PantryItem> items = pantry.findLeftovers();
            return items.isEmpty() ? "No usable leftovers." : join(items);
        }));
        tools.add(AgentTool.of("get_profile", "the user's budget, preferences, dislikes and restrictions. input: {}",
            in -> profile.get().describe()));
        tools.add(AgentTool.of("get_meal_plan", "the user's current meal plan (days, meals, recipe ids). input: {}", in -> {
            MealPlan p = plan.get();
            return p == null ? "No meal plan has been generated yet." : p.describe();
        }));
        tools.add(AgentTool.of("get_shopping_list", "the current shopping list for the plan. input: {}", in -> {
            ShoppingList list = shoppingList.get();
            return list == null ? "No meal plan, so no shopping list yet." : list.describe();
        }));
        if (actions != null) {
            addActionTools(tools, actions);
        }
        return tools;
    }

    private static void addActionTools(List<AgentTool> tools, KitchenActions actions) {
        tools.add(AgentTool.of("set_restrictions", "saves the user's dietary restrictions (replaces the current ones; "
            + "[] clears them). input: {\"restrictions\":[\"vegetarian\"]}",
            in -> actions.setRestrictions(stringList(in, "restrictions"))));
        tools.add(AgentTool.of("set_budget", "saves the weekly budget in dollars. input: {\"budget\":60}", in -> {
            if (!in.has("budget")) {
                throw new IllegalArgumentException("budget is required");
            }
            return actions.setBudget(in.get("budget").getAsDouble());
        }));
        tools.add(AgentTool.of("generate_plan", "creates, validates and SAVES a meal plan with the app's planner "
            + "(respects saved restrictions and budget); the shopping list follows it. input: "
            + "{\"days\":3,\"meals\":[\"dinner\"],\"priority\":\"pantry\"}", in -> {
                int days = in.has("days") ? in.get("days").getAsInt() : 7;
                return actions.generatePlan(days, stringList(in, "meals"), JsonExtractor.string(in, "priority", ""));
            }));
        tools.add(AgentTool.of("recommend_recipes", "strategy-ranked recipe recommendations from the catalogue that "
            + "respect the saved restrictions. input: {\"priority\":\"pantry\",\"instruction\":\"quick dinner\"}",
            in -> actions.recommend(JsonExtractor.string(in, "priority", ""),
                JsonExtractor.string(in, "instruction", ""))));
        tools.add(AgentTool.of("generate_recipe", "generates a NEW AI recipe (validated against the profile, not saved). "
            + "input: {\"instruction\":\"quick vegetarian lunch\"}",
            in -> actions.generateRecipe(JsonExtractor.string(in, "instruction", ""))));
    }

    /**
     * Recipes matching all words; if none do, recipes matching any word, best
     * match first. ("quick Asian dinner" found nothing in the KUMA evaluation
     * because no recipe contains the word "dinner".)
     */
    static String searchAnyWords(RecipeService recipes, String query) {
        List<Recipe> found = recipes.search(query);
        if (!found.isEmpty()) {
            return summaries(found);
        }
        Map<Recipe, Integer> hits = new LinkedHashMap<>();
        for (String word : query.trim().split("\\s+")) {
            if (word.length() < 3) {
                continue;
            }
            for (Recipe r : recipes.search(word)) {
                hits.merge(r, 1, Integer::sum);
            }
        }
        if (hits.isEmpty()) {
            return "No recipes found.";
        }
        List<Recipe> ranked = new ArrayList<>(hits.keySet());
        ranked.sort((a, b) -> hits.get(b) - hits.get(a));
        return "No recipe matches every word; closest matches:\n" + summaries(ranked);
    }

    /** A JSON array of strings, or a comma-separated string, as a list. */
    private static List<String> stringList(JsonObject in, String key) {
        List<String> values = new ArrayList<>();
        if (in.has(key) && in.get(key).isJsonArray()) {
            for (JsonElement e : in.getAsJsonArray(key)) {
                if (e.isJsonPrimitive() && !e.getAsString().isBlank()) {
                    values.add(e.getAsString().trim());
                }
            }
        } else {
            for (String s : JsonExtractor.string(in, key, "").split(",")) {
                if (!s.isBlank()) {
                    values.add(s.trim());
                }
            }
        }
        return values;
    }

    private static String summaries(List<Recipe> found) {
        StringBuilder sb = new StringBuilder();
        found.stream().limit(10).forEach(r -> sb.append(r.getId()).append(": ").append(r.getName()).append(" [")
            .append(String.join(",", r.getTags())).append("] ").append(r.getCookingTimeMinutes()).append(" min\n"));
        return sb.toString();
    }

    private static String join(List<?> items) {
        StringBuilder sb = new StringBuilder();
        items.forEach(i -> sb.append(i).append('\n'));
        return sb.toString();
    }
}
