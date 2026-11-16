package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.testing.browser.BrowserPageInspector;
import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:auto-scan-tests;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "huntassist.ollama.model=", "logging.level.root=OFF"
})
class XssAutoScanServiceTest {
    @TempDir static Path temporary;
    @Autowired ProjectService projects;
    @Autowired XssAutoScanService scans;
    @Autowired JdbcTemplate database;
    @MockitoBean TestingService testing;
    @MockitoBean BrowserPageInspector inspector;

    private UUID project;
    private final URI page = URI.create("http://127.0.0.1:8787/discover");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) throws Exception {
        String memoryRoot = temporary.toRealPath().resolve("memory").toString();
        properties.add("huntassist.memory-root", () -> memoryRoot);
    }

    @BeforeEach
    void setup() {
        project = projects.create("Automatic scan fixture", List.of("127.0.0.1"), List.of(),
                "Synthetic lab only").id();
        when(testing.validateTarget(project, page.toASCIIString())).thenReturn(page);
    }

    @Test
    void backgroundStartReturnsReadableProgressWhileScopeAndConcurrentRequestsFailPromptly() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(inspector.discover(eq(page), any(EphemeralBrowserSession.class), any())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Test did not release inspection");
            return new BrowserPageInspector.Discovery(page.toASCIIString(), 200, List.of(), 0, List.of());
        });
        String outside = "http://outside.example.test/";
        when(testing.validateTarget(project, outside)).thenThrow(AppException.refused("Target is outside workspace scope"));
        var started = scans.start(project, page.toASCIIString(), Map.of("Authorization", "Bearer synthetic-start-secret"));
        try {
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(started.status()).isEqualTo("RUNNING");
            assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
                assertThat(scans.show(project, started.id()).status()).isEqualTo("RUNNING");
                assertThatThrownBy(() -> scans.start(project, outside, Map.of()))
                        .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.code()).isEqualTo(AppException.Code.REFUSED));
                assertThatThrownBy(() -> scans.start(project, page.toASCIIString(), Map.of()))
                        .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.code()).isEqualTo(AppException.Code.CONFLICT));
                assertThatThrownBy(() -> scans.scan(project, page.toASCIIString(), Map.of()))
                        .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.code()).isEqualTo(AppException.Code.CONFLICT));
            });
            assertThat(database.queryForObject("select count(*) from testing_scan where project_id = ?", Integer.class, project)).isOne();
            assertThat(database.queryForObject("select scan_json from testing_scan where id = ?", String.class, started.id()))
                    .doesNotContain("synthetic-start-secret", "Authorization", "Bearer");
        } finally { release.countDown(); }
        assertThat(awaitFinished(scans, started).status()).isEqualTo("COMPLETED");
    }

    @Test
    void failedBackgroundDiscoveryReleasesTheSingleScanSlot() throws Exception {
        when(inspector.discover(eq(page), any(EphemeralBrowserSession.class), any()))
                .thenThrow(AppException.unavailable("Synthetic discovery failure"))
                .thenReturn(new BrowserPageInspector.Discovery(page.toASCIIString(), 200, List.of(), 0, List.of()));
        var first = scans.start(project, page.toASCIIString(), Map.of());
        var failed = awaitFinished(scans, first);
        assertThat(failed.status()).isEqualTo("INCOMPLETE");
        assertThat(failed.finishedAt()).isNotNull();
        assertThat(failed.warnings()).anyMatch(note -> note.contains("Synthetic discovery failure"));
        XssAutoScanService.Scan next = null;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (next == null && System.nanoTime() < deadline) {
            try { next = scans.scan(project, page.toASCIIString(), Map.of()); }
            catch (AppException busy) {
                if (busy.code() != AppException.Code.CONFLICT) throw busy;
                Thread.sleep(10);
            }
        }
        assertThat(next).isNotNull();
        assertThat(next.status()).isEqualTo("COMPLETED");
    }

    @Test
    void shutdownInterruptsTheWorkerAndPersistsATerminalStateWithoutSessionMaterial() throws Exception {
        var owned = new XssAutoScanService(projects, testing, inspector, database);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(inspector.discover(eq(page), any(EphemeralBrowserSession.class), any())).thenAnswer(call -> {
            entered.countDown();
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                interrupted.countDown();
                throw new AppException(AppException.Code.CANCELLED, "Synthetic scan interrupted");
            }
            return new BrowserPageInspector.Discovery(page.toASCIIString(), 200, List.of(), 0, List.of());
        });
        var started = owned.start(project, page.toASCIIString(), Map.of("Cookie", "synthetic-stop-secret=value"));
        try {
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            owned.stopWorker();
            assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
            var finished = owned.show(project, started.id());
            assertThat(finished.status()).isEqualTo("INTERRUPTED");
            assertThat(finished.finishedAt()).isNotNull();
            assertThat(database.queryForObject("select scan_json from testing_scan where id = ?", String.class, started.id()))
                    .doesNotContain("synthetic-stop-secret");
            assertThatThrownBy(() -> owned.start(project, page.toASCIIString(), Map.of()))
                    .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.code()).isEqualTo(AppException.Code.UNAVAILABLE));
        } finally { release.countDown(); owned.stopWorker(); }
    }

    @Test
    void shutdownCannotBeOverwrittenByAProgressWriteAlreadyInFlight() throws Exception {
        CountDownLatch progressEntered = new CountDownLatch(1);
        CountDownLatch releaseProgress = new CountDownLatch(1);
        CountDownLatch shutdownWrite = new CountDownLatch(1);
        CountDownLatch holdInspection = new CountDownLatch(1);
        var heldDatabase = new JdbcTemplate(database.getDataSource()) {
            @Override public int update(String sql, Object... args) {
                if (sql.startsWith("update testing_scan set status = ?")) {
                    if (args[0].equals("RUNNING") && progressEntered.getCount() > 0) {
                        progressEntered.countDown();
                        boolean interrupted = false;
                        while (true) {
                            try { releaseProgress.await(); break; }
                            catch (InterruptedException stop) { interrupted = true; }
                        }
                        if (interrupted) Thread.currentThread().interrupt();
                    } else if (args[0].equals("INTERRUPTED")) shutdownWrite.countDown();
                }
                return super.update(sql, args);
            }
        };
        var owned = new XssAutoScanService(projects, testing, inspector, heldDatabase);
        var candidate = new BrowserPageInspector.Candidate(page + "?q=hello", "q", "QUERY", "GET_FORM");
        when(inspector.discover(eq(page), any(EphemeralBrowserSession.class), any()))
                .thenReturn(new BrowserPageInspector.Discovery(page.toASCIIString(), 200, List.of(candidate), 0, List.of()));
        when(testing.inspect(eq(project), eq("xss"), eq(candidate.url()), eq("q"), eq("QUERY"),
                any(EphemeralBrowserSession.class))).thenAnswer(call -> {
                    try { holdInspection.await(5, TimeUnit.SECONDS); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    throw new AppException(AppException.Code.CANCELLED, "Synthetic inspection stopped");
                });
        var started = owned.start(project, page.toASCIIString(), Map.of());
        Thread shutdown = null;
        try {
            assertThat(progressEntered.await(2, TimeUnit.SECONDS)).isTrue();
            shutdown = Thread.ofPlatform().start(owned::stopWorker);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (shutdown.getState() != Thread.State.BLOCKED && shutdownWrite.getCount() > 0
                    && System.nanoTime() < deadline) Thread.sleep(1);
            // Shutdown must wait for the in-flight write, then persist INTERRUPTED last.
            assertThat(shutdown.getState()).isEqualTo(Thread.State.BLOCKED);
            assertThat(shutdownWrite.getCount()).isOne();
        } finally {
            releaseProgress.countDown();
            if (shutdown != null) shutdown.join(3_000);
            holdInspection.countDown();
            owned.stopWorker();
        }
        assertThat(shutdown).isNotNull();
        assertThat(shutdown.isAlive()).isFalse();
        assertThat(owned.show(project, started.id()).status()).isEqualTo("INTERRUPTED");
    }

    private XssAutoScanService.Scan awaitFinished(XssAutoScanService service, XssAutoScanService.Scan started)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        XssAutoScanService.Scan current;
        do {
            current = service.show(started.projectId(), started.id());
            if (!current.status().equals("RUNNING")) return current;
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Background scan did not reach a terminal state");
    }

    @Test
    void harmlesslyInspectsCandidatesAndSkipsActivePlanningWithoutReflection() {
        var candidate = new BrowserPageInspector.Candidate(
                "http://127.0.0.1:8787/no-reflection?q=hello", "q", "QUERY", "GET form");
        when(inspector.discover(eq(page), any(EphemeralBrowserSession.class), any())).thenReturn(new BrowserPageInspector.Discovery(
                page.toASCIIString(), 200, List.of(candidate), 0, List.of("bounded discovery")));
        var marker = new TestingService.ProbeOutcome("baseline", "Harmless marker baseline",
                "http://127.0.0.1:8787/no-reflection?q=huntassist-abc", "NO_SIGNAL", 200,
                false, false, "", "", 0, 1, List.of("marker checked"));
        when(testing.inspect(eq(project), eq("xss"), eq(candidate.url()), eq("q"), eq("QUERY"),
                any(EphemeralBrowserSession.class)))
                .thenReturn(new TestingService.Inspection(marker, "huntassist-abc"));

        XssAutoScanService.Scan scan = scans.scan(project, page.toASCIIString(), Map.of());

        assertThat(scan.status()).isEqualTo("COMPLETED");
        assertThat(scan.discoveredCount()).isOne();
        assertThat(scan.reflectedCount()).isZero();
        assertThat(scan.testedCount()).isZero();
        assertThat(scan.attempts()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo("NOT_REFLECTED");
            assertThat(item.source()).isEqualTo("GET form");
            assertThat(item.notes()).anyMatch(note -> note.startsWith("Discovered on:"));
        });
        assertThat(scans.show(project, scan.id())).isEqualTo(scan);
        assertThat(scans.history(project)).extracting(XssAutoScanService.Scan::id).contains(scan.id());
        verify(testing, never()).plan(any(), any(), any(), any(), any(), any(), any());
        verify(testing, never()).run(any(), any(), anyMap());
    }

    @Test
    void doesNotTreatAnErrorOrDeniedPageAsACompletedScan() {
        var candidate = new BrowserPageInspector.Candidate(
                "http://127.0.0.1:8787/discover?q=hello", "q", "QUERY", "PAGE_QUERY");
        when(inspector.discover(eq(page), any(EphemeralBrowserSession.class), any())).thenReturn(new BrowserPageInspector.Discovery(
                page.toASCIIString(), 403, List.of(candidate), 0, List.of("Access denied")));

        XssAutoScanService.Scan scan = scans.scan(project, page.toASCIIString(), Map.of());

        assertThat(scan.status()).isEqualTo("INCOMPLETE");
        assertThat(scan.discoveredCount()).isZero();
        assertThat(scan.attempts()).isEmpty();
        assertThat(scan.warnings()).anyMatch(value -> value.contains("HTTP 403"));
        verify(testing, never()).inspect(any(), any(), any(), any(), any(), anyMap());
        verify(testing, never()).plan(any(), any(), any(), any(), any(), any(), any());
        verify(testing, never()).run(any(), any(), anyMap());
    }

    @Test
    void infersContextThenUsesTheNormalMemoryPlanAndBrowserRunWithoutPersistingSession() {
        String secret = "synthetic-private-session";
        Map<String,String> headers = Map.of("Authorization", "Bearer " + secret);
        var candidate = new BrowserPageInspector.Candidate(
                "http://127.0.0.1:8787/reflect?q=hello", "q", "QUERY", "query link");
        when(inspector.discover(eq(page), any(EphemeralBrowserSession.class), any())).thenReturn(new BrowserPageInspector.Discovery(
                page.toASCIIString(), 200, List.of(candidate), 0, List.of()));
        String markerValue = "huntassist-contextmarker";
        var marker = new TestingService.ProbeOutcome("baseline", "Harmless marker baseline",
                "http://127.0.0.1:8787/reflect?q=" + markerValue, "REFLECTION_ONLY", 200,
                true, false, "<main><div>" + markerValue + "</div></main>", "", 0, 1, List.of());
        when(testing.inspect(eq(project), eq("xss"), eq(candidate.url()), eq("q"), eq("QUERY"),
                any(EphemeralBrowserSession.class)))
                .thenReturn(new TestingService.Inspection(marker, markerValue));
        UUID planId = UUID.randomUUID();
        var probe = new TestingService.Probe("memory-html", "Memory HTML witness", "HTML_TEXT",
                "<svg/onload=window.__huntassistProof('{{NONCE}}')>",
                "Synthetic executable recipe for the application-service test.", List.of(),
                "MODEL_COMPILED", "", "");
        var plan = new TestingService.Plan(planId, project, "xss", candidate.url(), "q", "QUERY",
                "HTML_TEXT", null, Instant.now(), "MODEL_COMPILED", 4, List.of(), List.of(probe), List.of(), 64);
        when(testing.plan(project, "xss", candidate.url(), "q", "QUERY", "HTML_TEXT", null)).thenReturn(plan);
        var execution = new TestingService.ProbeOutcome("memory-html", "Memory HTML witness",
                candidate.url(), "EXECUTION_OBSERVED", 200, true, true, "", "", 0, 1, List.of());
        var run = new TestingService.Run(UUID.randomUUID(), project, planId, "COMPLETED", Instant.now(),
                Instant.now(), List.of(execution), "lesson-one", List.of());
        when(testing.run(eq(project), eq(planId), any(EphemeralBrowserSession.class))).thenReturn(run);

        XssAutoScanService.Scan scan = scans.scan(project, page.toASCIIString(), headers);

        assertThat(scan.status()).isEqualTo("COMPLETED");
        assertThat(scan.reflectedCount()).isOne();
        assertThat(scan.testedCount()).isOne();
        assertThat(scan.executionObservedCount()).isOne();
        assertThat(scan.focusRunId()).isEqualTo(run.id());
        assertThat(scan.attempts()).singleElement().satisfies(item -> {
            assertThat(item.context()).isEqualTo("HTML_TEXT");
            assertThat(item.status()).isEqualTo("EXECUTION_OBSERVED");
            assertThat(item.planId()).isEqualTo(planId);
            assertThat(item.runId()).isEqualTo(run.id());
        });
        verify(inspector).discover(eq(page), any(EphemeralBrowserSession.class), any());
        verify(testing).run(eq(project), eq(planId), any(EphemeralBrowserSession.class));
        String persisted = database.queryForObject("select scan_json from testing_scan where id = ?", String.class, scan.id());
        assertThat(persisted).doesNotContain(secret, "Authorization", "Bearer");
    }

    @Test
    void recordsUnsupportedContextWithoutTryingToRunAnEmptyPlan() {
        var candidate = new BrowserPageInspector.Candidate(
                "http://127.0.0.1:8787/reflect?q=hello", "q", "QUERY", "query link");
        when(inspector.discover(eq(page), any(EphemeralBrowserSession.class), any())).thenReturn(
                new BrowserPageInspector.Discovery(page.toASCIIString(), 200, List.of(candidate), 0, List.of()));
        String markerValue = "huntassist-contextmarker";
        var marker = new TestingService.ProbeOutcome("baseline", "Harmless marker baseline",
                "http://127.0.0.1:8787/reflect?q=" + markerValue, "REFLECTION_ONLY", 200,
                true, false, "<main><div>" + markerValue + "</div></main>", "", 0, 1, List.of());
        when(testing.inspect(eq(project), eq("xss"), eq(candidate.url()), eq("q"), eq("QUERY"),
                any(EphemeralBrowserSession.class)))
                .thenReturn(new TestingService.Inspection(marker, markerValue));
        UUID planId = UUID.randomUUID();
        var plan = new TestingService.Plan(planId, project, "xss", candidate.url(), "q", "QUERY",
                "HTML_TEXT", null, Instant.now(), "MODEL_PARTIAL", 4, List.of(), List.of(),
                List.of("The cited technique requires a workflow this runner cannot execute."), 0);
        when(testing.plan(project, "xss", candidate.url(), "q", "QUERY", "HTML_TEXT", null)).thenReturn(plan);

        XssAutoScanService.Scan scan = scans.scan(project, page.toASCIIString(), Map.of());

        assertThat(scan.status()).isEqualTo("INCOMPLETE");
        assertThat(scan.testedCount()).isZero();
        assertThat(scan.executionObservedCount()).isZero();
        assertThat(scan.attempts()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo("UNSUPPORTED");
            assertThat(item.planId()).isEqualTo(planId);
            assertThat(item.runId()).isNull();
            assertThat(item.notes()).anyMatch(note -> note.contains("no executable recipe"));
        });
        verify(testing, never()).run(any(), any(), anyMap());
    }

    @Test
    void failedLinkedPagesCountTowardTheTwentyFourPageCrawlLimit() {
        List<String> links = java.util.stream.IntStream.range(0, 30)
                .mapToObj(index -> "http://127.0.0.1:8787/child-" + index).toList();
        when(inspector.discover(any(URI.class), any(EphemeralBrowserSession.class), any()))
                .thenAnswer(invocation -> {
                    URI requested = invocation.getArgument(0);
                    if (requested.equals(page)) {
                        return new BrowserPageInspector.Discovery(page.toASCIIString(), 200,
                                List.of(), 0, links, List.of());
                    }
                    throw AppException.unavailable("Synthetic linked-page failure");
                });

        XssAutoScanService.Scan scan = scans.scan(project, page.toASCIIString(), Map.of());

        assertThat(scan.status()).isEqualTo("INCOMPLETE");
        assertThat(scan.warnings()).anyMatch(note -> note.contains("twenty-four-page crawl limit"));
        verify(inspector, times(24)).discover(any(URI.class), any(EphemeralBrowserSession.class), any());
    }

    @Test
    void deniedLinkedPagesNeverContributeActiveTestCandidates() {
        URI denied = URI.create("http://127.0.0.1:8787/private");
        var deniedCandidate = new BrowserPageInspector.Candidate(
                "http://127.0.0.1:8787/private?q=hello", "q", "QUERY", "GET_FORM");
        when(inspector.discover(any(URI.class), any(EphemeralBrowserSession.class), any()))
                .thenAnswer(invocation -> {
                    URI requested = invocation.getArgument(0);
                    return requested.equals(page)
                            ? new BrowserPageInspector.Discovery(page.toASCIIString(), 200,
                                    List.of(), 0, List.of(denied.toASCIIString()), List.of())
                            : new BrowserPageInspector.Discovery(denied.toASCIIString(), 403,
                                    List.of(deniedCandidate), 0, List.of(), List.of("Access denied"));
                });

        XssAutoScanService.Scan scan = scans.scan(project, page.toASCIIString(), Map.of());

        assertThat(scan.status()).isEqualTo("INCOMPLETE");
        assertThat(scan.discoveredCount()).isZero();
        assertThat(scan.attempts()).isEmpty();
        verify(testing, never()).inspect(any(), any(), any(), any(), any(),
                any(EphemeralBrowserSession.class));
    }

    @Test
    void automaticScanSubmitsAtMostThreeStrictPostForms() {
        URI firstAction = page.resolve("/search-one");
        URI secondAction = page.resolve("/search-two");
        var firstForm = new BrowserPageInspector.FormTarget(page.toASCIIString(), firstAction.toASCIIString(), 0,
                BrowserPageInspector.formFingerprint(page, firstAction, 0, "searchQuery"));
        var secondForm = new BrowserPageInspector.FormTarget(page.toASCIIString(), secondAction.toASCIIString(), 1,
                BrowserPageInspector.formFingerprint(page, secondAction, 1, "filterQuery"));
        var first = new BrowserPageInspector.Candidate(page.toASCIIString(), "searchQuery", "POST_FORM",
                "POST_FORM", page.toASCIIString(), firstForm);
        var second = new BrowserPageInspector.Candidate(page.toASCIIString(), "filterQuery", "POST_FORM",
                "POST_FORM", page.toASCIIString(), secondForm);
        var more = java.util.stream.IntStream.range(2,4).mapToObj(index -> {
            URI action = page.resolve("/search-" + index);
            var form = new BrowserPageInspector.FormTarget(page.toASCIIString(), action.toASCIIString(), index,
                    BrowserPageInspector.formFingerprint(page, action, index, "query"));
            return new BrowserPageInspector.Candidate(page.toASCIIString(), "query", "POST_FORM", "POST_FORM", page.toASCIIString(), form);
        }).toList();
        when(inspector.discover(eq(page), any(EphemeralBrowserSession.class), any()))
                .thenReturn(new BrowserPageInspector.Discovery(page.toASCIIString(), 200,
                        List.of(first, second, more.get(0), more.get(1)), 0, List.of()));
        var marker = new TestingService.ProbeOutcome("baseline", "Harmless marker baseline",
                page.toASCIIString(), "NO_SIGNAL", 200, false, false, "", "", 0, 2,
                List.of("marker checked"), "huntassist-post-marker");
        when(testing.inspectForm(eq(project), eq("xss"), any(TestingService.FormSpec.class),
                anyString(), any(EphemeralBrowserSession.class)))
                .thenReturn(new TestingService.Inspection(marker, marker.marker()));

        XssAutoScanService.Scan scan = scans.scan(project, page.toASCIIString(), Map.of());

        assertThat(scan.status()).isEqualTo("INCOMPLETE");
        assertThat(scan.discoveredCount()).isEqualTo(4);
        assertThat(scan.attempts()).extracting(XssAutoScanService.Attempt::status)
                .containsExactly("NOT_REFLECTED", "NOT_REFLECTED", "NOT_REFLECTED", "SKIPPED_POST_LIMIT");
        assertThat(scan.warnings()).anyMatch(note -> note.contains("at most three eligible POST forms"));
        verify(testing, times(3)).inspectForm(eq(project), eq("xss"),
                any(TestingService.FormSpec.class), anyString(), any(EphemeralBrowserSession.class));
    }
}
