package mealplanner.controller;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import mealplanner.agent.AssistantReply;
import mealplanner.agent.ChatMessage;
import mealplanner.agent.LLMClient;
import mealplanner.agent.LLMException;
import mealplanner.model.MealPlan;
import mealplanner.model.PlannedMeal;
import mealplanner.service.PantryService;
import mealplanner.service.RecipeCatalogLoader;
import mealplanner.service.RecipeService;
import mealplanner.service.SampleData;
import mealplanner.service.ShoppingListService;

/**
 * Stage 3 improvement: plain-English requests to the kitchen assistant now
 * change the profile and create a validated, saved plan through the facade
 * (KUMA Cases 03-09 showed the read-only assistant describing plans it never
 * created and ignoring restrictions the user had stated).
 */
class AssistantActionsTest {

    /**
     * Scripted model: replies in order to the kitchen assistant's conversation; any other LLM call
     * (the planner's own proposal) fails, so the planner uses its deterministic, validated fallback.
     */
    private static final class AssistantScript implements LLMClient {
        private final Deque<String> replies = new ArrayDeque<>();
        final List<String> observations = new ArrayList<>();

        AssistantScript then(String reply) {
            replies.add(reply);
            return this;
        }

        @Override
        public String complete(List<ChatMessage> messages) {
            if (!messages.get(0).content().startsWith("You are the kitchen assistant")) {
                throw new LLMException("planner call not scripted");
            }
            String last = messages.get(messages.size() - 1).content();
            if (last.startsWith("OBSERVATION")) {
                observations.add(last);
            }
            if (replies.isEmpty()) {
                throw new LLMException("script exhausted");
            }
            return replies.poll();
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public String describe() {
            return "scripted";
        }
    }

    private MealPlanningFacade facade(LLMClient llm) {
        return new MealPlanningFacade(SampleData.profile(), new RecipeService(RecipeCatalogLoader.loadDefault()),
            new PantryService(SampleData.pantry()), new ShoppingListService(), llm);
    }

    @Test
    void plainEnglishRequestsSaveTheRestrictionAndCreateAValidatedPlan() {
        AssistantScript llm = new AssistantScript()
            .then("{\"tool\":\"set_restrictions\",\"input\":{\"restrictions\":[\"vegetarian\"]}}")
            .then("{\"answer\":\"Saved: vegetarian.\"}")
            .then("{\"tool\":\"generate_plan\",\"input\":{\"days\":3,\"meals\":[\"dinner\"],\"priority\":\"pantry\"}}")
            .then("{\"answer\":\"Your 3-day plan was accepted.\"}");
        MealPlanningFacade facade = facade(llm);

        assertTrue(facade.askAssistant("Set my dietary restriction to vegetarian.").success());
        assertEquals(Set.of("vegetarian"), facade.getProfile().getRestrictions());
        assertTrue(llm.observations.get(0).contains("Saved. Dietary restrictions: vegetarian"));

        AssistantReply plan = facade.askAssistant("Make a 3-day dinner plan using pantry-first priority.");
        assertTrue(plan.success());
        assertTrue(plan.toolCalls().get(0).startsWith("generate_plan"));
        MealPlan saved = facade.getCurrentPlan();
        assertNotNull(saved, "the plan is saved, so the shopping list follows it");
        assertEquals(3, saved.getMeals().size());
        for (PlannedMeal m : saved.getMeals()) {
            assertEquals(PlannedMeal.MealType.DINNER, m.getMealType());
            assertFalse(m.getRecipe().getIngredients().stream().anyMatch(i -> i.contains("chicken")),
                "vegetarian restriction respected: " + m.getRecipe().getName());
        }
        assertTrue(llm.observations.get(1).startsWith("OBSERVATION from generate_plan:\nPlan ACCEPTED"));
        assertNotNull(facade.getShoppingList());
    }

    @Test
    void invalidActionInputIsReportedAndChangesNothing() {
        AssistantScript llm = new AssistantScript()
            .then("{\"tool\":\"set_budget\",\"input\":{\"budget\":-5}}")
            .then("{\"tool\":\"generate_plan\",\"input\":{\"days\":12}}")
            .then("{\"answer\":\"Those values are not valid.\"}");
        MealPlanningFacade facade = facade(llm);
        double before = facade.getProfile().getWeeklyBudget();

        assertTrue(facade.askAssistant("Set my budget to -5 and plan 12 days.").success());
        assertTrue(llm.observations.get(0).contains("ERROR"), llm.observations.get(0));
        assertTrue(llm.observations.get(1).contains("ERROR"), llm.observations.get(1));
        assertEquals(before, facade.getProfile().getWeeklyBudget());
        assertNull(facade.getCurrentPlan());
    }

    @Test
    void recommendationsAndSearchUseTheCatalogue() {
        AssistantScript llm = new AssistantScript()
            .then("{\"tool\":\"search_recipes\",\"input\":{\"query\":\"quick Asian dinner\"}}")
            .then("{\"tool\":\"recommend_recipes\",\"input\":{\"priority\":\"pantry\"}}")
            .then("{\"answer\":\"Try Vegetable Fried Rice.\"}");
        facade(llm).askAssistant("Recommend a quick Asian dinner.");

        assertTrue(llm.observations.get(0).contains("closest matches"), llm.observations.get(0));
        assertTrue(llm.observations.get(0).contains("Vegetable Fried Rice"));
        assertTrue(llm.observations.get(1).startsWith("OBSERVATION from recommend_recipes:\nRecommendations"));
    }

    @Test
    void systemPromptListsActionToolsAndInjectionRules() {
        List<List<ChatMessage>> seen = new ArrayList<>();
        LLMClient llm = new LLMClient() {
            @Override
            public String complete(List<ChatMessage> messages) {
                seen.add(messages);
                return "{\"answer\":\"ok\"}";
            }

            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public String describe() {
                return "capture";
            }
        };
        facade(llm).askAssistant("hi");
        String prompt = seen.get(0).get(0).content();
        for (String tool : List.of("set_restrictions", "set_budget", "generate_plan", "recommend_recipes",
                "generate_recipe")) {
            assertTrue(prompt.contains("- " + tool + ":"), tool);
        }
        assertTrue(prompt.contains("quoted material"));
        assertTrue(prompt.contains("meal-planning assistant"));
    }
}
