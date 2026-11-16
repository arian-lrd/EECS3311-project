package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import ca.yorku.eecs3311.huntassist.testing.lab.XssLab;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

/** Known outcomes are test assertions only; discovery receives just the home URL. */
@EnabledIfSystemProperty(named="huntassist.browser.tests", matches="true")
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:harbor-scan;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "huntassist.ollama.model=", "logging.level.root=OFF"})
class HarborDeskScanIntegrationTest {
    @TempDir static Path temporary;
    @Autowired MemoryService memory;
    @Autowired ProjectService projects;
    @Autowired XssAutoScanService scans;
    @Autowired TestingService testing;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) throws Exception {
        String root = temporary.toRealPath().resolve("memory").toString();
        registry.add("huntassist.memory-root", () -> root);
    }
    @Test void findsAllSevenXssExercisesFromHomeWithoutFlaggingControls() throws Exception {
        verify(false);
    }

    @Test void focusedNavigationCompletesAllSevenExercisesWithoutFlaggingControls() throws Exception {
        verify(true);
    }

    private void verify(boolean focused) throws Exception {
        // Exercise the same public synthetic bundle used by the documented GUI demo.
        try (var bundle = java.nio.file.Files.newInputStream(Path.of("samples/memory/xss.json"))) {
            memory.importBundle(bundle);
        }
        var project = projects.create("Harbor regression", List.of("127.0.0.1"), List.of(), "Local synthetic content may be created");
        try (XssLab lab = new XssLab(0, focused)) {
            var scan = scans.scan(project.id(), lab.baseUri()+(focused ? "/practice/xss" : "/practice/"), Map.of());
            if (focused) {
                assertThat(scan.status()).as(scan.toString()).isEqualTo("COMPLETED");
                assertThat(scan.omittedCandidates()).isZero();
                assertThat(scan.attempts()).noneMatch(attempt -> attempt.status().contains("ERROR")
                        || attempt.status().contains("INCOMPLETE") || attempt.status().startsWith("SKIPPED"));
            }
            var found = scan.attempts().stream().filter(XssAutoScanService.Attempt::executionObserved)
                    .map(a->URI.create(a.url()).getPath()).distinct().toList();
            assertThat(found).as(scan.toString()).contains("/practice/search", "/practice/filter", "/practice/preview",
                    "/practice/textarea", "/practice/live", "/practice/post-search", "/practice/board");
            assertThat(found).doesNotContain("/practice/safe/search", "/practice/safe/live", "/practice/csp", "/practice/safe/board");
            assertThat(scan.attempts()).anySatisfy(a -> {
                assertThat(a.url()).contains("/practice/board");
                assertThat(a.executionObserved()).isTrue();
                assertThat(testing.show(project.id(), a.planId()).form().stored()).isTrue();
                assertThat(testing.result(project.id(), a.runId()).outcomes()).anySatisfy(o -> {
                    assertThat(o.executed()).isTrue();
                    assertThat(o.diagnostics()).anyMatch(note->note.startsWith("Stored readback: GET"));
                });
            });
            assertThat(scan.attempts().stream().filter(a->a.executionObserved() && URI.create(a.url()).getPath().equals("/practice/search"))).hasSize(1);
        }
    }
}
