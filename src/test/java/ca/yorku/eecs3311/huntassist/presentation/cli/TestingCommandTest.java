package ca.yorku.eecs3311.huntassist.presentation.cli;

import ca.yorku.eecs3311.huntassist.HuntAssistLauncher;
import ca.yorku.eecs3311.huntassist.testing.TestingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestingCommandTest {
    @TempDir Path temporary;
    private final UUID project = UUID.randomUUID();
    private final TestingService service = mock(TestingService.class);

    @Test
    void plansBeforeRunningAndPassesSessionHeadersWithoutPrintingThem() throws Exception {
        String target = "http://127.0.0.1:8787/reflected?q=hello";
        var reference = new TestingService.KnowledgeRef("method-one", "Method one", "METHOD",
                List.of("source-one"), Map.of("source-one", "b".repeat(64)));
        var probe = new TestingService.Probe("memory-html-123", "HTML witness", "HTML_TEXT",
                "<svg/onload=\"window.__huntassistProof('{{NONCE}}')\"></svg>", "Cited parser recipe.",
                List.of(reference.id()), "MODEL_COMPILED", "xss-recipe/v1\ncontext=HTML", "a".repeat(64));
        var plan = new TestingService.Plan(UUID.randomUUID(), project, "xss", target, "q", "QUERY", "HTML_TEXT", null,
                Instant.now(), "MODEL_COMPILED", 3, List.of(reference), List.of(probe), List.of(), 64);
        when(service.plan(project, "xss", target, "q", "QUERY", "HTML_TEXT", null)).thenReturn(plan);
        var prepared = run("test", "plan", "--project", project.toString(), "--url", target, "--parameter", "q", "--context", "HTML_TEXT", "--format", "json");
        assertThat(prepared.code()).as(prepared.err()).isZero();
        var json = JsonMapper.builder().build().readTree(prepared.out());
        assertThat(json.path("data").path("id").asString()).isEqualTo(plan.id().toString());
        verify(service, never()).run(any(), any(), anyMap());

        when(service.show(project, plan.id())).thenReturn(plan);
        var shown = run("test", "show", "--project", project.toString(), "--plan", plan.id().toString());
        assertThat(shown.code()).as(shown.err()).isZero();
        assertThat(shown.out()).contains("MODEL_COMPILED", "Java validated", "Origin: MODEL_COMPILED",
                "Recipe fingerprint: " + "a".repeat(64), "Canonical recipe: xss-recipe/v1")
                .doesNotContain("fixture-secret", "fixture-token");

        Path sessionFile = temporary.resolve("session.json");
        Files.writeString(sessionFile, "{\"Cookie\":\"fixture-secret\",\"Authorization\":\"Bearer fixture-token\"}");
        var completed = new TestingService.Run(UUID.randomUUID(), project, plan.id(), "COMPLETED", Instant.now(), Instant.now(), List.of(), "lesson-1", List.of());
        when(service.run(project, plan.id(), Map.of("Cookie", "fixture-secret", "Authorization", "Bearer fixture-token"))).thenReturn(completed);
        var executed = run("test", "run", "--project", project.toString(), "--plan", plan.id().toString(), "--headers-file", sessionFile.toString(), "--format", "json");
        assertThat(executed.code()).as(executed.err()).isZero();
        assertThat(executed.out()).contains(completed.id().toString()).doesNotContain("fixture-secret", "fixture-token");
        assertThat(executed.err()).doesNotContain("fixture-secret", "fixture-token");
        verify(service).run(project, plan.id(), Map.of("Cookie", "fixture-secret", "Authorization", "Bearer fixture-token"));
    }

    @Test
    void rejectsUnsupportedOrDuplicateHeadersBeforeCallingTheRunner() throws Exception {
        Path headers = temporary.resolve("headers.json");
        for (String invalid : List.of("", "{\"Host\":\"private-secret\"}", "{\"Cookie\":\"private-secret\",\"cookie\":\"duplicate\"}",
                "{\"Cookie\":42}", "{\"Cookie\":\"private-secret\"} trailing")) {
            Files.writeString(headers, invalid);
            var result = run("test", "run", "--project", project.toString(), "--plan", UUID.randomUUID().toString(), "--headers-file", headers.toString(), "--format", "json");
            assertThat(result.code()).isEqualTo(2);
            assertThat(result.out() + result.err()).doesNotContain("private-secret");
        }
        verify(service, never()).run(any(), any(), anyMap());
    }

    @Test
    void exposesLabAndTestHelpWithoutStartingEitherWorkflow() {
        assertThat(run("test", "--help").out()).contains("requests", "plan", "run", "history");
        assertThat(run("lab", "serve", "--help").out()).contains("--port", "loopback");
        assertThat(run("lab", "serve", "--port", "0").code()).isEqualTo(2);
        verify(service, never()).run(any(), any(), anyMap());
    }

    private Result run(String... arguments) {
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            context.registerBean(TestingService.class, () -> service);
            context.refresh();
            var launcher = new HuntAssistLauncher() {
                @Override public <T> T runWithStore(Path directory, boolean web, int port,
                                                    Function<ConfigurableApplicationContext, T> action) {
                    return action.apply(context);
                }
            };
            StringWriter out = new StringWriter();
            StringWriter err = new StringWriter();
            int code = HuntAssistCommand.run(launcher, new PrintWriter(out), new PrintWriter(err), arguments);
            return new Result(code, out.toString(), err.toString());
        }
    }

    private record Result(int code, String out, String err) {}
}
