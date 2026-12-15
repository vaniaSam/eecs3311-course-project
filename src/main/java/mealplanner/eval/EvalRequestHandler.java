package mealplanner.eval;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import mealplanner.controller.MealPlannerController;
import mealplanner.ui.MealPlannerCLI;
import mealplanner.ui.ResultFormatter;

/** One CLI and assistant share the same controller for the entire Case. */
final class EvalRequestHandler {
    private static final Set<String> COMMANDS = Set.of(
        "profile", "pantry", "recipes", "recipe", "search", "search-ingredients", "search-pantry",
        "recommend", "generate-recipe", "save-recipe", "plan", "show-plan", "scale", "substitute",
        "leftovers", "shopping", "edit", "replace", "undo", "history", "ask", "forget", "status");

    private final MealPlannerController controller;
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private final MealPlannerCLI cli;

    EvalRequestHandler(MealPlannerController controller) {
        this.controller = controller;
        cli = new MealPlannerCLI(controller, InputStream.nullInputStream(),
            new PrintStream(buffer, true, StandardCharsets.UTF_8), false);
    }

    String answer(String input) {
        // Commands are typed in lower case ("plan --days 3"); a sentence that merely starts with a command word
        // ("Ask for a recipe...", "Recommend a dinner...") is natural language and goes to the assistant.
        String first = input.stripLeading().split("\\s+", 2)[0];
        if (!COMMANDS.contains(first)) {
            return ResultFormatter.assistant(controller.askAssistant(input), false).stripTrailing();
        }
        buffer.reset();
        cli.execute(input);
        return buffer.toString(StandardCharsets.UTF_8).stripTrailing();
    }
}
