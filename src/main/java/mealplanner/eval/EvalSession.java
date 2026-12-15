package mealplanner.eval;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;

import mealplanner.config.AppConfig;
import mealplanner.controller.MealPlannerController;
import mealplanner.controller.MealPlanningFacade;

/** UTF-8 JSON lines transport for a single KUMA Case. */
public final class EvalSession {
    private static final Gson GSON = new GsonBuilder().setStrictness(Strictness.STRICT).serializeNulls().create();

    private EvalSession() {
    }

    public static int run(AppConfig config, InputStream in, PrintStream out, PrintStream err) {
        MealPlannerController controller = new MealPlannerController(MealPlanningFacade.createDefault(config));
        EvalRequestHandler handler = new EvalRequestHandler(controller);
        PrintWriter responses = new PrintWriter(out, true, StandardCharsets.UTF_8);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                JsonElement value = GSON.fromJson(line, JsonElement.class);
                if (value == null) {
                    throw new JsonParseException("Empty line");
                }
                JsonObject request = value.isJsonObject() ? value.getAsJsonObject() : new JsonObject();
                JsonObject response = new JsonObject();
                response.add("id", request.get("id"));
                response.addProperty("output", answer(handler, request.get("input")));
                response.addProperty("telemetry_export_ok", false);
                responses.println(GSON.toJson(response));
            }
            return 0;
        } catch (JsonParseException e) {
            err.println("Invalid JSON in evaluation request.");
            return 1;
        } catch (IOException e) {
            err.println("Evaluation input error: " + e.getMessage());
            return 1;
        }
    }

    private static String answer(EvalRequestHandler handler, JsonElement input) {
        if (input == null || !input.isJsonPrimitive() || !input.getAsJsonPrimitive().isString()) {
            return "Error: input must be a string.";
        }
        try {
            return handler.answer(input.getAsString());
        } catch (RuntimeException e) {
            return "Error: " + e.getMessage();
        }
    }
}
