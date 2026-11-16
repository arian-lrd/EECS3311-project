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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:auto-scan-browser-chain;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "huntassist.ollama.model=", "logging.level.root=OFF"
})
class XssAutoScanIntegrationTest {
    @TempDir static Path temporary;
    @Autowired ProjectService projects;
    @Autowired MemoryService memory;
    @Autowired XssAutoScanService scans;
    @Autowired TestingService testing;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) throws Exception {
        String memoryRoot = temporary.toRealPath().resolve("memory").toString();
        properties.add("huntassist.memory-root", () -> memoryRoot);
    }

    @Test
    void discoversAFormThenRunsTheRealMarkerClassifierPlannerAndBrowserWitness() throws Exception {
        try (var input = Files.newInputStream(Path.of("samples/memory/xss.json"))) {
            memory.importBundle(input);
        }
        var project = projects.create("Full automatic chain", List.of("127.0.0.1"), List.of(),
                "Synthetic loopback fixture only");

        try (XssLab lab = new XssLab(0)) {
            String page = lab.baseUri() + "/auto";
            XssAutoScanService.Scan scan = scans.scan(project.id(), page, Map.of());

            assertThat(scan.status()).isEqualTo("COMPLETED");
            assertThat(scan.discoveredCount()).isOne();
            assertThat(scan.reflectedCount()).isOne();
            assertThat(scan.testedCount()).isOne();
            assertThat(scan.executionObservedCount()).isOne();
            assertThat(scan.attempts()).singleElement().satisfies(attempt -> {
                assertThat(attempt.parameter()).isEqualTo("q");
                assertThat(attempt.context()).isEqualTo("HTML_TEXT");
                assertThat(attempt.planId()).isNotNull();
                assertThat(attempt.runId()).isNotNull();
            });

            XssAutoScanService.Scan crawled = scans.scan(project.id(),
                    lab.baseUri() + "/crawl-start", Map.of());
            assertThat(crawled.executionObservedCount()).isOne();
            assertThat(crawled.attempts()).anySatisfy(attempt -> {
                assertThat(attempt.url()).contains("/reflect?q=huntassist");
                assertThat(attempt.parameter()).isEqualTo("q");
            });
            assertThat(crawled.warnings()).anyMatch(note -> note.contains("Crawled 2 page"));

            XssAutoScanService.Scan apiRendered = scans.scan(project.id(),
                    lab.baseUri() + "/api-page", Map.of());
            assertThat(apiRendered.executionObservedCount()).isOne();
            assertThat(apiRendered.attempts()).anySatisfy(attempt ->
                    assertThat(attempt.source()).isEqualTo("GET_FORM"));

            XssAutoScanService.Scan posted = scans.scan(project.id(),
                    lab.baseUri() + "/post-search", Map.of());
            assertThat(posted.executionObservedCount()).isOne();
            assertThat(posted.attempts()).anySatisfy(attempt -> {
                assertThat(attempt.source()).isEqualTo("POST_FORM");
                assertThat(attempt.location()).isEqualTo("POST_FORM");
                assertThat(attempt.url()).doesNotContain("synthetic-csrf");
                TestingService.Plan postPlan = testing.show(project.id(), attempt.planId());
                assertThat(postPlan.probes()).hasSizeLessThanOrEqualTo(2);
                assertThat(postPlan.maxRequests()).isLessThanOrEqualTo(144);
            });
            assertThat(posted.warnings().toString()).doesNotContain("synthetic-csrf");
        }
    }
}
