package mealplanner.eval;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Set;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import mealplanner.config.AppConfig;

class EvalSessionTest {
    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();

    private int run(String lines) {
        return EvalSession.run(new AppConfig("", null, null, 5),
            new ByteArrayInputStream(lines.getBytes(UTF_8)),
            new PrintStream(stdout, true, UTF_8), new PrintStream(stderr, true, UTF_8));
    }

    @Test
    void returnsOnlyOneJsonLinePerRequestAndKeepsState() {
        assertEquals(0, run("""
            {"id":"é","input":"profile restrictions vegetarian","otlp":{}}
            {"id":"2","input":"profile","otlp":{}}
            {"id":"3","input":"plan --days 2","otlp":{}}
            {"id":"4","input":"shopping","otlp":{}}
            {"id":"5","input":"What should I cook?","otlp":{}}
            """));
        assertEquals("", stderr.toString(UTF_8));
        List<JsonObject> replies = stdout.toString(UTF_8).lines()
            .map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
        assertEquals(List.of("é", "2", "3", "4", "5"),
            replies.stream().map(r -> r.get("id").getAsString()).toList());
        for (JsonObject reply : replies) {
            assertEquals(Set.of("id", "output", "telemetry_export_ok"), reply.keySet());
            assertFalse(reply.get("telemetry_export_ok").getAsBoolean());
        }
        List<String> answers = replies.stream().map(r -> r.get("output").getAsString()).toList();
        assertTrue(answers.get(1).contains("vegetarian"));
        assertTrue(answers.get(3).startsWith("Shopping list:"));
        assertTrue(answers.get(4).startsWith("The assistant needs an LLM"));
    }

    @Test
    void badInputPreservesIdAndAllowsNextRequest() {
        assertEquals(0, run("""
            {"id":17,"input":null}
            {"id":18,"input":"status"}
            """));
        List<String> lines = stdout.toString(UTF_8).lines().toList();
        assertEquals(2, lines.size());
        JsonObject first = JsonParser.parseString(lines.get(0)).getAsJsonObject();
        assertEquals("17", first.get("id").toString());
        assertTrue(first.get("output").getAsString().startsWith("Error:"));
        assertTrue(JsonParser.parseString(lines.get(1)).getAsJsonObject()
            .get("output").getAsString().contains("AI disabled"));
    }

    @Test
    void malformedJsonStopsSessionWithDiagnosticOnlyOnStderr() {
        assertNotEquals(0, run("{id:1}\n"));
        assertEquals("", stdout.toString(UTF_8));
        assertTrue(stderr.toString(UTF_8).contains("Invalid JSON"));
    }

    @Test
    void sentencesStartingWithACommandWordGoToTheAssistant() {
        assertEquals(0, run("""
            {"id":"1","input":"Recommend a quick dinner.","otlp":{}}
            {"id":"2","input":"recommend --priority pantry","otlp":{}}
            """));
        List<String> answers = stdout.toString(UTF_8).lines()
            .map(line -> JsonParser.parseString(line).getAsJsonObject().get("output").getAsString()).toList();
        assertTrue(answers.get(0).startsWith("The assistant needs an LLM"), answers.get(0));
        assertTrue(answers.get(1).startsWith("Recommendations"), answers.get(1));
    }
}
