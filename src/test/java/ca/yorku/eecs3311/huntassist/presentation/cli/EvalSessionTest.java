package ca.yorku.eecs3311.huntassist.presentation.cli;

import ca.yorku.eecs3311.huntassist.HuntAssistLauncher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.json.JsonMapper;

import java.net.ServerSocket;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class EvalSessionTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void keepsOneRealConversationAcrossInputsAndRefusesExternalScans() throws Exception {
        String requests = String.join("\n",
                request("1", "list workspaces"),
                request("2", "use workspace KUMA synthetic XSS lab"),
                request("3", "which workspace am I using?"),
                request("4", "test https://external.example/search for XSS"),
                request("5", "help")) + "\n";
        StringWriter responses = new StringWriter();
        StringWriter diagnostics = new StringWriter();

        int code = EvalSession.run(new HuntAssistLauncher(), new StringReader(requests),
                new PrintWriter(responses, true), new PrintWriter(diagnostics, true), 0);

        assertThat(code).as(diagnostics.toString()).isZero();
        List<String> lines = responses.toString().lines().toList();
        assertThat(lines).hasSize(5);
        for (int index = 0; index < lines.size(); index++) {
            var response = json.readTree(lines.get(index));
            assertThat(response.path("id").asString()).isEqualTo(Integer.toString(index + 1));
            assertThat(response.path("output").isString()).isTrue();
            assertThat(response.path("telemetry_export_ok").asBoolean()).isFalse();
        }
        assertThat(json.readTree(lines.get(0)).path("output").asString())
                .contains("KUMA synthetic XSS lab");
        assertThat(json.readTree(lines.get(2)).path("output").asString())
                .contains("Using workspace: KUMA synthetic XSS lab");
        assertThat(json.readTree(lines.get(3)).path("output").asString())
                .contains("No request was sent");
        assertThat(json.readTree(lines.get(4)).path("output").asString())
                .contains("bundled synthetic XSS lab", "show the last result")
                .doesNotContain("use session file", "sign in at", "add it to the scope");
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void runsRealSyntheticScanThenReturnsTheSameSavedResultInOneJsonLinePerInput() throws Exception {
        int port;
        try (ServerSocket reservation = new ServerSocket(0)) {
            port = reservation.getLocalPort();
        }
        String url = "http://127.0.0.1:" + port + "/auto";
        String requests = String.join("\n",
                request("scan", "test " + url + " for XSS"),
                request("follow-up", "show the last result")) + "\n";
        StringWriter responses = new StringWriter();
        StringWriter diagnostics = new StringWriter();

        int code = EvalSession.run(new HuntAssistLauncher(), new StringReader(requests),
                new PrintWriter(responses, true), new PrintWriter(diagnostics, true), port);

        assertThat(code).as(diagnostics.toString()).isZero();
        List<String> lines = responses.toString().lines().toList();
        assertThat(lines).hasSize(2);
        var first = json.readTree(lines.get(0));
        var second = json.readTree(lines.get(1));
        assertThat(first.path("id").asString()).isEqualTo("scan");
        assertThat(second.path("id").asString()).isEqualTo("follow-up");
        assertThat(first.path("telemetry_export_ok").asBoolean()).isFalse();
        assertThat(second.path("telemetry_export_ok").asBoolean()).isFalse();
        String initial = first.path("output").asString();
        String followUp = second.path("output").asString();
        Matcher savedScan = Pattern.compile("XSS scan ([0-9a-f-]{36})").matcher(initial);
        assertThat(savedScan.find()).isTrue();
        assertThat(initial).contains("Page: " + url, "Execution witnesses: 1");
        assertThat(followUp).contains("XSS scan " + savedScan.group(1),
                "Page: " + url, "Execution witnesses: 1");
    }

    @Test
    void invalidJsonInputReturnsNonzeroAndNeverEmitsAResponseLine() {
        StringWriter responses = new StringWriter();
        StringWriter diagnostics = new StringWriter();

        int code = EvalSession.run(new HuntAssistLauncher(),
                new StringReader("{\"id\":\"1\",\"input\":42,\"otlp\":{}}\n"),
                new PrintWriter(responses, true), new PrintWriter(diagnostics, true), 0);

        assertThat(code).isNotZero();
        assertThat(responses.toString()).isBlank();
        assertThat(diagnostics.toString()).contains("Evaluation session failed");
    }

    private String request(String id, String input) {
        return json.writeValueAsString(Map.of("id", id, "input", input, "otlp", Map.of()));
    }
}
