package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XssTestingModuleTest {
    private static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();

    @TempDir
    Path temporary;

    private MemoryService memory;

    @BeforeEach
    void setup() throws Exception {
        memory = new MemoryService(temporary.toRealPath().resolve("memory").toString());
        importKnowledge("HTML reflection and DOM innerHTML", "Map HTML reflections",
                "Locate reflected HTML and DOM sinks.", "HTML page");
    }

    @Test
    void bundledDemoMemorySupportsTextareaAndStoredReadbackWithCitations() throws Exception {
        try (var bundle = java.nio.file.Files.newInputStream(Path.of("samples/memory/xss.json"))) {
            memory.importBundle(bundle);
        }
        var module = new XssTestingModule(memory, "");
        var textarea = module.propose(new TestingModule.Input(
                "http://127.0.0.1/practice/textarea?text=marker", "text", "QUERY", "RCDATA_TEXTAREA"));
        assertThat(textarea.probes()).isNotEmpty()
                .allSatisfy(probe -> assertThat(probe.context()).isEqualTo("RCDATA_TEXTAREA"));
        assertThat(textarea.references()).extracting(TestingService.KnowledgeRef::id)
                .contains("synthetic-textarea-context");
        assertThat(memory.read("xss").methods()).anySatisfy(method -> {
            assertThat(method.key()).isEqualTo("synthetic-stored-readback");
            assertThat(method.steps()).anyMatch(step -> step.contains("subsequent GET"));
        });
    }

    @Test
    void validUnsupportedOnlyModelResponseRemainsPartialWithoutFallback() throws Exception {
        String response = """
                {"recipes":[],"unsupported":[{"referenceId":"method","reason":"OUT_OF_SCOPE",
                "explanation":"The cited workflow is outside the bounded GET runner."}]}
                """;
        AtomicReference<String> requestBody = new AtomicReference<>();
        var server = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            byte[] body = JSON.writeValueAsBytes(Map.of("message", Map.of("content", response)));
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var module = new XssTestingModule(memory, "test-model",
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/chat"));
            var proposal = module.propose(new TestingModule.Input(
                    "http://127.0.0.1/?q=value", "q", "QUERY", "HTML_TEXT"));

            assertThat(proposal.plannerStatus()).isEqualTo("MODEL_PARTIAL");
            assertThat(proposal.probes()).isEmpty();
            assertThat(proposal.references()).extracting(TestingService.KnowledgeRef::id)
                    .containsExactly("method");
            assertThat(proposal.warnings()).anyMatch(value -> value.contains("OUT_OF_SCOPE"))
                    .noneMatch(value -> value.toLowerCase().contains("fallback"));
            var format = JSON.readTree(requestBody.get()).path("format");
            var recipeProperties = format.path("properties").path("recipes").path("items").path("properties");
            assertThat(recipeProperties.path("targetContext").path("enum").get(0).asText())
                    .isEqualTo("HTML");
            assertThat(recipeProperties.path("boundary").path("enum").get(0).asText())
                    .isEqualTo("NONE");
            List<String> carriers = new java.util.ArrayList<>();
            recipeProperties.path("carrier").path("enum").forEach(value -> carriers.add(value.asText()));
            assertThat(carriers).containsExactly("IMG_ERROR", "SVG_ONLOAD");
            assertThat(recipeProperties.path("inputLocation").path("enum").get(0).asText())
                    .isEqualTo("QUERY");
            List<String> allowedReferences = new java.util.ArrayList<>();
            recipeProperties.path("referenceIds").path("items").path("enum")
                    .forEach(value -> allowedReferences.add(value.asText()));
            assertThat(allowedReferences).containsExactly("method");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void autoFallbackSpansMajorParserContexts() {
        importKnowledge("img/src/onerror </select textarea </script attribute javascript string "
                        + "template literal innerHTML",
                "Cross-context techniques", "Exercise each cited parser context.", "Parser contexts");

        var proposal = new XssTestingModule(memory, "").propose(new TestingModule.Input(
                "http://127.0.0.1/?q=value", "q", "QUERY", "AUTO"));

        assertThat(proposal.probes()).extracting(TestingService.Probe::context).containsExactly(
                "HTML_TEXT", "SELECT_OPTION", "RCDATA_TEXTAREA", "SCRIPT_DATA",
                "HTML_ATTRIBUTE_DOUBLE", "JS_STRING_SINGLE", "JS_TEMPLATE", "DOM_HTML");
    }

    @Test
    void legacyHtmlAliasIncludesNestedHtmlParserContexts() {
        importKnowledge("</select> textarea rcdata title plain-text style raw text </script> "
                        + "script terminator comment -->",
                "Parser boundary cases", "Exercise the cited nested parser boundaries.",
                "Nested parser contexts");

        var proposal = new XssTestingModule(memory, "").propose(new TestingModule.Input(
                "http://127.0.0.1/?q=value", "q", "QUERY", "HTML"));

        assertThat(proposal.probes()).extracting(TestingService.Probe::context).containsExactly(
                "SELECT_OPTION", "RCDATA_TEXTAREA", "RCDATA_TITLE", "RAWTEXT_STYLE",
                "SCRIPT_DATA", "HTML_COMMENT");
    }

    @Test
    void modelPromptIncludesLessonsAndCapsTheEntireSerializedPrompt() throws Exception {
        for (int index = 0; index < 40; index++) {
            String noisyTitle = ("Lesson \"" + index + "\\").repeat(30);
            var lesson = memory.teach("xss", noisyTitle,
                    ("Approved lesson " + index + " with HTML attribute and innerHTML guidance. ").repeat(80), "");
            memory.decideLesson("xss", lesson.id(), "approve");
        }
        AtomicReference<String> requestBody = new AtomicReference<>();
        var server = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            byte[] body = JSON.writeValueAsBytes(Map.of("message", Map.of("content", """
                    {"recipes":[],"unsupported":[{"referenceId":"method","reason":"INSUFFICIENT_EVIDENCE",
                    "explanation":"The bounded reference does not establish an executable recipe."}]}
                    """)));
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var module = new XssTestingModule(memory, "test-model",
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/chat"));
            module.propose(new TestingModule.Input(
                    "http://127.0.0.1/?q=value", "q", "QUERY", "AUTO"));

            var envelope = JSON.readTree(requestBody.get());
            assertThat(envelope.path("format").path("type").asText()).isEqualTo("object");
            assertThat(envelope.path("format").path("additionalProperties").asBoolean()).isFalse();
            String userPrompt = envelope.path("messages").get(1).path("content").asText();
            var references = JSON.readTree(userPrompt).path("memoryReferences");
            assertThat(userPrompt.length()).isLessThanOrEqualTo(8_000);
            assertThat(references.size()).isLessThanOrEqualTo(4);
            List<String> kinds = new java.util.ArrayList<>();
            references.forEach(reference -> kinds.add(reference.path("kind").asText()));
            assertThat(kinds).contains("APPROVED_LESSON");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void duplicateReferenceIdentifiersAcrossMethodsAndLessonsAreRejected() {
        var lesson = memory.teach("xss", "Reviewed observation", "HTML reflection guidance.", "");
        memory.decideLesson("xss", lesson.id(), "approve");
        importKnowledge("HTML reflection", "Colliding method", "Inspect HTML reflection.", "HTML page", lesson.id());

        assertThatThrownBy(() -> new XssTestingModule(memory, "").propose(new TestingModule.Input(
                "http://127.0.0.1/?q=value", "q", "QUERY", "HTML_TEXT")))
                .hasMessageContaining("ambiguous reference identifier");
    }

    @Test
    void successfulModelPlanIsReusedAcrossTargetsAndDraftLessonsWithCurrentRevision() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (MockModel model = new MockModel((request, exchange) -> {
            calls.incrementAndGet();
            reply(exchange, 200, modelEnvelope(recipeResponse(request)));
        })) {
            var module = new XssTestingModule(memory, "test-model", model.endpoint());
            var first = module.propose(new TestingModule.Input("http://127.0.0.1/first", "q", "QUERY", "HTML_TEXT"));
            memory.teach("xss", "Unreviewed result", "This draft must not alter executable knowledge.", "");
            var second = module.propose(new TestingModule.Input("http://127.0.0.1/second", "term", "QUERY", "HTML_TEXT"));

            assertThat(calls).hasValue(1);
            assertThat(first.plannerStatus()).isEqualTo("MODEL_COMPILED");
            assertThat(second.plannerStatus()).isEqualTo("MODEL_COMPILED");
            assertThat(second.memoryRevision()).isEqualTo(memory.read("xss").revision()).isGreaterThan(first.memoryRevision());
            assertThat(second.references()).isEqualTo(first.references());
            assertThat(second.probes()).isEqualTo(first.probes());
            assertThat(second.warnings()).anyMatch(w -> w.startsWith("Reused a note-based model plan"));
        }
    }

    @Test
    void approvedLessonsAndChangedSourceKnowledgeInvalidateModelPlanReuse() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (MockModel model = new MockModel((request, exchange) -> {
            calls.incrementAndGet();
            reply(exchange, 200, modelEnvelope(recipeResponse(request)));
        })) {
            var module = new XssTestingModule(memory, "test-model", model.endpoint());
            var input = new TestingModule.Input("http://127.0.0.1/page", "q", "QUERY", "HTML_TEXT");
            var original = module.propose(input);
            var lesson = memory.teach("xss", "Reviewed behavior", "A cited HTML parser observation.", "");
            memory.decideLesson("xss", lesson.id(), "approve");
            module.propose(input);
            assertThat(calls).hasValue(2);

            importKnowledge("Changed source: HTML reflection and a precise parser boundary.",
                    "Revised mapping", "Inspect the updated HTML boundary.", "HTML content");
            var changed = module.propose(input);
            assertThat(calls).hasValue(3);
            assertThat(changed.references().getFirst().sourceHashes())
                    .isNotEqualTo(original.references().getFirst().sourceHashes());
        }
    }

    @Test
    void modelCacheSeparatesParserContextLocationAndStoredWorkflow() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<String> workflows = new java.util.ArrayList<>();
        List<String> instructions = new java.util.ArrayList<>();
        List<Integer> outputLimits = new java.util.ArrayList<>();
        try (MockModel model = new MockModel((request, exchange) -> {
            calls.incrementAndGet();
            workflows.add(prompt(request).path("workflow").asText());
            instructions.add(JSON.readTree(request).path("messages").get(0).path("content").asText());
            outputLimits.add(JSON.readTree(request).path("options").path("num_predict").asInt());
            reply(exchange, 200, modelEnvelope(recipeResponse(request)));
        })) {
            var module = new XssTestingModule(memory, "test-model", model.endpoint());
            module.propose(new TestingModule.Input("http://127.0.0.1/page", "q", "QUERY", "HTML_TEXT"));
            module.propose(new TestingModule.Input("http://127.0.0.1/page", "q", "QUERY", "HTML_ATTRIBUTE_SINGLE"));
            module.propose(new TestingModule.Input("http://127.0.0.1/page", "q", "POST_FORM", "HTML_TEXT"));
            var stored = new TestingModule.Input("http://127.0.0.1/page", "q", "POST_FORM", "HTML_TEXT", true);
            module.propose(stored);
            module.propose(stored);
            assertThat(calls).hasValue(4);
            assertThat(workflows).containsExactly("IMMEDIATE_RESPONSE_OR_DOM", "IMMEDIATE_RESPONSE_OR_DOM",
                    "IMMEDIATE_RESPONSE_OR_DOM", "CLASSIC_FORM_WRITE_AND_GET_READBACK");
            assertThat(instructions.getLast()).contains("Stored XSS is supported", "POST/redirect/GET");
            assertThat(outputLimits).allMatch(limit -> limit > 600);
        }
    }

    @Test
    void failedModelResponsesAreNotCachedAndExposeOnlySafeFailureReasons() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (MockModel model = new MockModel((request, exchange) -> {
            int attempt = calls.incrementAndGet();
            if (attempt == 1) reply(exchange, 200, JSON.writeValueAsString(Map.of("done_reason", "length",
                    "message", Map.of("content", "private-note-text-that-must-not-appear"))));
            else if (attempt == 2) reply(exchange, 503, "private-note-text-that-must-not-appear");
            else if (attempt == 3) reply(exchange, 200, modelEnvelope("not-json private-note-text-that-must-not-appear"));
            else reply(exchange, 200, modelEnvelope(recipeResponse(request)));
        })) {
            var module = new XssTestingModule(memory, "test-model", model.endpoint());
            var input = new TestingModule.Input("http://127.0.0.1/page", "q", "QUERY", "HTML_TEXT");
            var truncated = module.propose(input);
            assertThat(truncated.plannerStatus()).isEqualTo("MEMORY_RULES_MODEL_INVALID");
            assertThat(truncated.warnings()).anyMatch(w -> w.contains("output-token limit"));
            var unavailable = module.propose(input);
            assertThat(unavailable.plannerStatus()).isEqualTo("MEMORY_RULES_MODEL_UNAVAILABLE");
            assertThat(unavailable.warnings()).anyMatch(w -> w.contains("HTTP 503"));
            var invalid = module.propose(input);
            assertThat(invalid.plannerStatus()).isEqualTo("MEMORY_RULES_MODEL_INVALID");
            assertThat(invalid.warnings()).anyMatch(w -> w.contains("not valid JSON"));
            assertThat(String.join(" ", truncated.warnings()) + unavailable.warnings() + invalid.warnings())
                    .doesNotContain("private-note-text");
            assertThat(module.propose(input).plannerStatus()).isEqualTo("MODEL_COMPILED");
            assertThat(module.propose(input).plannerStatus()).isEqualTo("MODEL_COMPILED");
            assertThat(calls).hasValue(4);
        }
    }

    private static tools.jackson.databind.JsonNode prompt(String request) {
        return JSON.readTree(JSON.readTree(request).path("messages").get(1).path("content").asText());
    }

    private static String recipeResponse(String request) {
        var prompt = prompt(request);
        boolean attribute = prompt.path("requestedContext").asText().equals("HTML_ATTRIBUTE_SINGLE");
        return JSON.writeValueAsString(Map.of("recipes", List.of(Map.of(
                "id", "cited-witness", "title", "Cited local witness",
                "targetContext", attribute ? "ATTRIBUTE_SINGLE" : "HTML",
                "boundary", attribute ? "BREAK_SINGLE_ATTRIBUTE" : "NONE", "carrier", "SVG_ONLOAD",
                "syntax", "STANDARD", "encoding", "STANDARD", "inputLocation", prompt.path("inputLocation").asText(),
                "referenceIds", List.of("method"), "rationale", "The cited source supports this parser boundary.")),
                "unsupported", List.of()));
    }

    private static String modelEnvelope(String content) {
        return JSON.writeValueAsString(Map.of("done_reason", "stop", "message", Map.of("content", content)));
    }

    private static void reply(com.sun.net.httpserver.HttpExchange exchange, int status, String text) throws java.io.IOException {
        byte[] body = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    @FunctionalInterface
    private interface ModelReply { void handle(String request, com.sun.net.httpserver.HttpExchange exchange) throws java.io.IOException; }

    private static final class MockModel implements AutoCloseable {
        private final com.sun.net.httpserver.HttpServer server;
        MockModel(ModelReply handler) throws java.io.IOException {
            server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/chat", exchange -> handler.handle(
                    new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), exchange));
            server.start();
        }
        URI endpoint() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/chat"); }
        @Override public void close() { server.stop(0); }
    }

    private void importKnowledge(String source, String title, String steps, String appliesWhen) {
        importKnowledge(source, title, steps, appliesWhen, "method");
    }

    private void importKnowledge(String source, String title, String steps, String appliesWhen, String methodId) {
        var bundle = new MemoryService.Bundle(1, "xss",
                List.of(new MemoryService.SourceInput("note", "Note", "", "", "", source, List.of())),
                List.of(new MemoryService.MethodInput(methodId, title, List.of(appliesWhen), List.of(),
                        List.of(steps), List.of(), List.of(), List.of("note"))));
        memory.importBundle(new ByteArrayInputStream(JSON.writeValueAsBytes(bundle)));
    }
}
