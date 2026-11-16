package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.testing.browser.BrowserPageInspector;
import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import ca.yorku.eecs3311.huntassist.testing.xss.XssContextClassifier;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One-action XSS workflow: discover page inputs, check them with inert markers, infer their
 * rendering contexts, and reuse the normal memory-backed plan/run pipeline for promising inputs.
 */
@Service
public class XssAutoScanService {
    private static final int MAX_ACTIVE_ATTEMPTS = 24;
    private static final int MAX_POST_FORMS = 3;
    private static final int MAX_POST_ACTIVE_CONTEXTS = 1;
    private static final int MAX_CRAWL_PAGES = 24;
    private static final int MAX_CRAWL_DEPTH = 3;
    private static final int MAX_SITE_CANDIDATES = 64;
    private static final long MAX_CRAWL_NANOS = 90_000_000_000L;

    public record Attempt(String url, String parameter, String location, String source,
                          String context, String status, boolean reflected,
                          boolean executionObserved, UUID planId, UUID runId,
                          List<String> notes) {
        public Attempt {
            url = url == null ? "" : url;
            parameter = parameter == null ? "" : parameter;
            location = location == null ? "" : location;
            source = source == null ? "" : source;
            context = context == null ? "" : context;
            status = status == null ? "" : status;
            notes = notes == null ? List.of() : List.copyOf(notes);
        }
    }

    public record Scan(UUID id, UUID projectId, String pageUrl, String status,
                       Instant startedAt, Instant finishedAt, int discoveredCount,
                       int omittedCandidates, List<Attempt> attempts, List<String> warnings) {
        public Scan {
            attempts = attempts == null ? List.of() : List.copyOf(attempts);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        /** Reflected input count, rather than context-attempt count. */
        public int reflectedCount() {
            return (int) attempts.stream().filter(Attempt::reflected)
                    .map(item -> item.location() + "\n" + item.parameter() + "\n" + item.url())
                    .distinct().count();
        }

        public int testedCount() {
            return (int) attempts.stream().filter(item -> item.runId() != null).count();
        }

        public int executionObservedCount() {
            return (int) attempts.stream().filter(Attempt::executionObserved).count();
        }

        public UUID focusRunId() {
            return attempts.stream().filter(Attempt::executionObserved).map(Attempt::runId)
                    .filter(java.util.Objects::nonNull).findFirst()
                    .orElseGet(() -> attempts.stream().map(Attempt::runId)
                            .filter(java.util.Objects::nonNull).reduce((first, second) -> second).orElse(null));
        }
    }

    private final ProjectService projects;
    private final TestingService testing;
    private final BrowserPageInspector inspector;
    private final JdbcTemplate database;
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    private final XssContextClassifier classifier = new XssContextClassifier();
    private final Object lifecycle = new Object();
    private volatile boolean closing;
    private ScanTask activeTask;

    private static final class ScanTask {
        final Scan initial;
        final URI target;
        final EphemeralBrowserSession session;
        Thread runner;

        ScanTask(Scan initial, URI target, EphemeralBrowserSession session) {
            this.initial = initial;
            this.target = target;
            this.session = session;
        }
    }

    public XssAutoScanService(ProjectService projects, TestingService testing,
                              BrowserPageInspector inspector, JdbcTemplate database) {
        this.projects = projects;
        this.testing = testing;
        this.inspector = inspector;
        this.database = database;
        database.update("update testing_scan set status = 'INTERRUPTED' where status = 'RUNNING'");
    }

    /** Synchronous entry point used by the CLI; session material is never persisted. */
    public Scan scan(UUID projectId, String pageUrl, Map<String,String> ephemeralHeaders) {
        return scan(projectId, pageUrl,
                EphemeralBrowserSession.fromHeaders(TestingService.sessionHeaders(ephemeralHeaders)));
    }

    public Scan scan(UUID projectId, String pageUrl, EphemeralBrowserSession ephemeralSession) {
        ScanTask task = reserve(projectId, pageUrl, ephemeralSession);
        synchronized (lifecycle) {
            if (closing) throw AppException.unavailable("The application is stopping; start a new scan after restarting it.");
            task.runner = Thread.currentThread();
        }
        return execute(task);
    }

    /** Start a single bounded background scan and return its saved progress immediately. */
    public Scan start(UUID projectId, String pageUrl, Map<String,String> ephemeralHeaders) {
        return start(projectId, pageUrl,
                EphemeralBrowserSession.fromHeaders(TestingService.sessionHeaders(ephemeralHeaders)));
    }

    public Scan start(UUID projectId, String pageUrl, EphemeralBrowserSession ephemeralSession) {
        ScanTask task = reserve(projectId, pageUrl, ephemeralSession);
        synchronized (lifecycle) {
            if (closing) throw AppException.unavailable("The application is stopping; start a new scan after restarting it.");
            task.runner = Thread.ofPlatform().daemon(true).name("huntassist-xss-scan-" + task.initial.id())
                    .unstarted(() -> {
                        try { execute(task); }
                        catch (RuntimeException ignored) { /* The terminal state is already saved by execute. */ }
                    });
            try { task.runner.start(); }
            catch (RuntimeException failure) {
                save(finish(task.initial, "INCOMPLETE", 0, 0, List.of(),
                        append(task.initial.warnings(), "The scan worker could not start. Retry the scan.")));
                activeTask = null;
                throw AppException.unavailable("The scan worker could not start. Retry the scan.");
            }
        }
        return task.initial;
    }

    private ScanTask reserve(UUID projectId, String pageUrl, EphemeralBrowserSession ephemeralSession) {
        var project = projects.require(projectId);
        // Scope is checked before the active-scan gate, so excluded targets fail promptly.
        URI target = testing.validateTarget(projectId, pageUrl);
        EphemeralBrowserSession session = ephemeralSession == null
                ? EphemeralBrowserSession.empty() : ephemeralSession;
        List<String> warnings = new ArrayList<>();
        warnings.add("This automatic pass follows a bounded exact-origin crawl and inspects query inputs, linked fragments, GET/API-rendered controls, classic search POST forms, and simple stored-content forms.");
        warnings.add("Harmless markers are sent first. Memory-backed XSS witnesses run only for reflected inputs, within a fixed attempt limit.");
        warnings.add("Exact tested URLs and bounded evidence are stored locally. Session credentials are used ephemerally and are not stored.");
        if (!project.restrictions().isBlank()) {
            warnings.add("Program restrictions to check before interpreting the scan: " + project.restrictions());
        }
        Scan scan = new Scan(UUID.randomUUID(), projectId, target.toASCIIString(), "RUNNING",
                Instant.now(), null, 0, 0, List.of(), List.copyOf(warnings));
        synchronized (lifecycle) {
            if (closing) throw AppException.unavailable("The application is stopping; start a new scan after restarting it.");
            if (activeTask != null) throw AppException.conflict(
                    "An automatic scan is already running. Review its saved progress before starting another scan.");
            insert(scan);
            activeTask = new ScanTask(scan, target, session);
            return activeTask;
        }
    }

    private Scan execute(ScanTask task) {
        try {
            if (closing || Thread.currentThread().isInterrupted())
                throw new AppException(AppException.Code.CANCELLED, "Automatic XSS scan interrupted.");
            Scan finished = perform(task.initial, task.target, task.session);
            return closing ? show(task.initial.projectId(), task.initial.id()) : finished;
        } catch (RuntimeException failure) {
            Scan latest = show(task.initial.projectId(), task.initial.id());
            if (latest.status().equals("RUNNING")) {
                boolean interrupted = closing || Thread.currentThread().isInterrupted() || cancelled(failure);
                save(finish(latest, interrupted ? "INTERRUPTED" : "INCOMPLETE",
                        latest.discoveredCount(), latest.omittedCandidates(), latest.attempts(),
                        append(latest.warnings(), interrupted ? "The automatic scan was interrupted."
                                : safeFailure("The automatic scan stopped before completing", failure))));
            }
            throw failure;
        } finally {
            synchronized (lifecycle) { if (activeTask == task) activeTask = null; }
        }
    }

    @PreDestroy
    void stopWorker() {
        Thread runner;
        synchronized (lifecycle) {
            closing = true;
            if (activeTask == null) return;
            Scan latest = show(activeTask.initial.projectId(), activeTask.initial.id());
            if (latest.status().equals("RUNNING")) save(finish(latest, "INTERRUPTED",
                    latest.discoveredCount(), latest.omittedCandidates(), latest.attempts(),
                    append(latest.warnings(), "The application stopped before this scan finished.")));
            runner = activeTask.runner;
            if (runner != null) runner.interrupt();
            activeTask = null;
        }
        // Do not hold the lifecycle lock while the worker saves its interrupted outcome.
        if (runner != null && runner != Thread.currentThread()) {
            try { runner.join(2_000); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }

    private Scan perform(Scan scan, URI target, EphemeralBrowserSession session) {
        UUID projectId = scan.projectId();
        List<Attempt> attempts = new ArrayList<>();
        List<String> warnings = new ArrayList<>(scan.warnings());
        SiteDiscovery site;
        try {
            site = discoverSite(projectId, target, session);
        } catch (RuntimeException failure) {
            if (Thread.currentThread().isInterrupted() || cancelled(failure)) {
                Scan interrupted = finish(scan, "INTERRUPTED", 0, 0, attempts,
                        append(warnings, "The automatic scan was interrupted during page inspection."));
                save(interrupted);
                throw new AppException(AppException.Code.CANCELLED, "Automatic XSS scan interrupted.");
            }
            Scan incomplete = finish(scan, "INCOMPLETE", 0, 0, attempts,
                    append(warnings, safeFailure("The page could not be inspected", failure)));
            save(incomplete);
            return incomplete;
        }

        warnings.addAll(site.warnings());
        warnings.add("Crawled " + site.pagesVisited() + " page(s) from the supplied start page."
                + " The crawl is limited to " + MAX_CRAWL_PAGES + " pages and depth " + MAX_CRAWL_DEPTH + ".");
        if (site.omittedCandidates() > 0) {
            warnings.add(site.omittedCandidates() + " additional candidate inputs were omitted by the discovery limit.");
        }
        if (site.candidates().isEmpty()) {
            warnings.add("No supported query, fragment, GET form, classic search POST form, or simple stored-content form was found in the bounded crawl.");
        }
        if (site.rootStatus() == 0 || site.rootStatus() >= 300) {
            warnings.add(site.rootStatus() == 0
                    ? "The supplied page did not return a complete HTTP response, so no input was actively tested."
                    : "The supplied page returned HTTP " + site.rootStatus()
                    + ", so no discovered input was actively tested.");
            Scan incompletePage = finish(scan, "INCOMPLETE", site.candidates().size(),
                    site.omittedCandidates(), attempts, warnings);
            save(incompletePage);
            return incompletePage;
        }
        scan = progress(scan, site.candidates().size(), site.omittedCandidates(), attempts, warnings);
        save(scan);

        int activeAttempts = 0;
        int postFormsInspected = 0;
        boolean incomplete = site.incomplete();
        for (BrowserPageInspector.Candidate candidate : site.candidates()) {
            if (Thread.currentThread().isInterrupted()) {
                Scan interrupted = finish(scan, "INTERRUPTED", site.candidates().size(),
                        site.omittedCandidates(), attempts,
                        append(warnings, "The automatic scan was interrupted before every candidate was checked."));
                save(interrupted);
                throw new AppException(AppException.Code.CANCELLED, "Automatic XSS scan interrupted.");
            }
            if (candidate.form() != null && postFormsInspected++ >= MAX_POST_FORMS) {
                incomplete = true;
                attempts.add(new Attempt(candidate.url(), candidate.parameter(), candidate.location(),
                        candidate.source(), "", "SKIPPED_POST_LIMIT", false, false, null, null,
                        candidateNotes(candidate, List.of("At most three eligible POST forms are submitted per automatic scan."))));
                continue;
            }
            TestingService.Inspection inspection;
            try {
                inspection = candidate.form() == null
                        ? testing.inspect(projectId, "xss", candidate.url(), candidate.parameter(),
                                candidate.location(), session)
                        : testing.inspectForm(projectId, "xss", form(candidate),
                                candidate.parameter(), session);
            } catch (RuntimeException failure) {
                if (cancelled(failure)) {
                    Scan interrupted = finish(scan, "INTERRUPTED", site.candidates().size(),
                            site.omittedCandidates(), attempts,
                            append(warnings, "The automatic scan was interrupted during harmless marker inspection."));
                    save(interrupted);
                    throw failure;
                }
                incomplete = true;
                attempts.add(new Attempt(candidate.url(), candidate.parameter(), candidate.location(),
                        candidate.source(), "", "INSPECTION_ERROR", false, false,
                        null, null, candidateNotes(candidate,
                        List.of(safeFailure("The harmless marker check failed", failure)))));
                save(progress(scan, site.candidates().size(), site.omittedCandidates(), attempts, warnings));
                continue;
            }

            TestingService.ProbeOutcome marker = inspection.outcome();
            List<String> observationNotes = boundedNotes(marker.diagnostics());
            if (!marker.reflected()) {
                String status = switch (marker.outcome()) {
                    case "BLOCKED" -> "INSPECTION_BLOCKED";
                    case "ERROR" -> "INSPECTION_ERROR";
                    default -> "NOT_REFLECTED";
                };
                if (!status.equals("NOT_REFLECTED")) incomplete = true;
                attempts.add(new Attempt(candidate.url(), candidate.parameter(), candidate.location(),
                        candidate.source(), "", status, false, false, null, null,
                        candidateNotes(candidate, observationNotes)));
                save(progress(scan, site.candidates().size(), site.omittedCandidates(), attempts, warnings));
                continue;
            }

            List<String> contexts = classifier.classify(inspection.marker(), marker.responseExcerpt(),
                    marker.domExcerpt(), !marker.responseExcerpt().isBlank(), !marker.domExcerpt().isBlank(),
                    candidate.location());
            if (contexts.isEmpty()) contexts = List.of("AUTO");
            contexts = new ArrayList<>(new LinkedHashSet<>(contexts));
            int postActiveContexts = 0;
            for (String context : contexts) {
                if (activeAttempts >= MAX_ACTIVE_ATTEMPTS
                        || candidate.form() != null && postActiveContexts >= MAX_POST_ACTIVE_CONTEXTS) {
                    incomplete = true;
                    attempts.add(new Attempt(candidate.url(), candidate.parameter(), candidate.location(),
                            candidate.source(), context, "SKIPPED_LIMIT", true, false,
                            null, null, candidateNotes(candidate, List.of(candidate.form() == null
                            ? "Reflected input found, but the automatic active-test limit was reached."
                            : "Reflected POST input found, but the one-context POST safety limit was reached."))));
                    continue;
                }
                activeAttempts++;
                if (candidate.form() != null) postActiveContexts++;
                UUID planId = null;
                try {
                    TestingService.Plan plan = candidate.form() == null
                            ? testing.plan(projectId, "xss", candidate.url(), candidate.parameter(),
                                    candidate.location(), context, null)
                            : testing.planForm(projectId, "xss", form(candidate),
                                    candidate.parameter(), context);
                    planId = plan.id();
                    if (plan.probes().isEmpty()) {
                        incomplete = true;
                        List<String> unsupported = new ArrayList<>(observationNotes);
                        unsupported.add("Planner: " + plan.plannerStatus() + "; memory revision "
                                + plan.memoryRevision() + "; no executable recipe matched this context.");
                        unsupported.addAll(boundedNotes(plan.warnings()));
                        attempts.add(new Attempt(candidate.url(), candidate.parameter(), candidate.location(),
                                candidate.source(), context, "UNSUPPORTED", true, false, plan.id(), null,
                                candidateNotes(candidate, unsupported)));
                        save(progress(scan, site.candidates().size(), site.omittedCandidates(), attempts, warnings));
                        continue;
                    }
                    TestingService.Run run = testing.run(projectId, plan.id(), session);
                    boolean execution = run.outcomes().stream()
                            .anyMatch(item -> !item.probeId().equals("baseline") && item.executed());
                    String status = execution ? "EXECUTION_OBSERVED"
                            : run.status().equals("COMPLETED") ? "TESTED" : "TEST_INCOMPLETE";
                    if (!run.status().equals("COMPLETED")) incomplete = true;
                    List<String> notes = new ArrayList<>(observationNotes);
                    notes.addAll(boundedNotes(run.warnings()));
                    notes.add("Planner: " + plan.plannerStatus() + "; memory revision " + plan.memoryRevision()
                            + "; cited references: " + plan.references().stream().map(TestingService.KnowledgeRef::title).toList());
                    attempts.add(new Attempt(candidate.url(), candidate.parameter(), candidate.location(),
                            candidate.source(), context, status, true, execution, plan.id(), run.id(),
                            candidateNotes(candidate, notes)));
                    if (execution) {
                        save(progress(scan, site.candidates().size(), site.omittedCandidates(), attempts, warnings));
                        break; // One confirmed witness establishes this input; reserve budget for others.
                    }
                } catch (RuntimeException failure) {
                    if (cancelled(failure)) {
                        Scan interrupted = finish(scan, "INTERRUPTED", site.candidates().size(),
                                site.omittedCandidates(), attempts,
                                append(warnings, "The automatic scan was interrupted during active browser testing."));
                        save(interrupted);
                        throw failure;
                    }
                    incomplete = true;
                    attempts.add(new Attempt(candidate.url(), candidate.parameter(), candidate.location(),
                            candidate.source(), context, "TEST_ERROR", true, false, planId, null,
                            candidateNotes(candidate,
                            List.of(safeFailure("The memory-backed test could not complete", failure)))));
                }
                save(progress(scan, site.candidates().size(), site.omittedCandidates(), attempts, warnings));
            }
        }
        if (attempts.stream().anyMatch(item -> item.status().equals("SKIPPED_LIMIT"))) {
            warnings.add("Some reflected contexts were not actively tested because the bounded active-test limit was reached.");
        }
        if (attempts.stream().anyMatch(item -> item.status().equals("SKIPPED_POST_LIMIT"))) {
            warnings.add("Additional POST forms were discovered but not submitted; automatic scans submit at most three eligible POST forms.");
        }
        Scan finished = finish(scan, incomplete ? "INCOMPLETE" : "COMPLETED",
                site.candidates().size(), site.omittedCandidates(), attempts, warnings);
        save(finished);
        return finished;
    }

    public Scan show(UUID projectId, UUID scanId) {
        projects.require(projectId);
        return database.query("select scan_json, status from testing_scan where project_id = ? and id = ?",
                (rs, index) -> {
                    Scan stored = json.readValue(rs.getString(1), Scan.class);
                    return new Scan(stored.id(), stored.projectId(), stored.pageUrl(), rs.getString(2),
                            stored.startedAt(), stored.finishedAt(), stored.discoveredCount(),
                            stored.omittedCandidates(), stored.attempts(), stored.warnings());
                }, projectId, scanId).stream().findFirst()
                .orElseThrow(() -> AppException.notFound("Automatic XSS scan not found in this workspace."));
    }

    public List<Scan> history(UUID projectId) {
        projects.require(projectId);
        return database.queryForList("select id from testing_scan where project_id = ? order by started_at desc limit 50",
                UUID.class, projectId).stream().map(id -> show(projectId, id)).toList();
    }

    private SiteDiscovery discoverSite(UUID projectId, URI root, EphemeralBrowserSession session) {
        long deadline = System.nanoTime() + MAX_CRAWL_NANOS;
        ArrayDeque<PageToVisit> queue = new ArrayDeque<>();
        Set<String> queued = new LinkedHashSet<>();
        Map<String,BrowserPageInspector.Candidate> candidates = new LinkedHashMap<>();
        Set<String> warnings = new LinkedHashSet<>();
        queue.add(new PageToVisit(root, 0));
        queued.add(crawlKey(root));
        int pagesVisited = 0;
        int pagesAttempted = 0;
        int rootStatus = 0;
        int omitted = 0;
        boolean incomplete = false;

        while (!queue.isEmpty() && pagesAttempted < MAX_CRAWL_PAGES && System.nanoTime() < deadline) {
            PageToVisit next = queue.removeFirst();
            pagesAttempted++;
            BrowserPageInspector.Discovery page;
            try {
                page = inspector.discover(next.uri(), session,
                        uri -> projects.isInScope(projectId, uri.getHost()));
            } catch (RuntimeException failure) {
                if (next.depth() == 0 || cancelled(failure)) throw failure;
                incomplete = true;
                warnings.add(safeFailure("A linked page could not be inspected", failure));
                continue;
            }
            pagesVisited++;
            if (next.depth() == 0) rootStatus = page.httpStatus();
            for (String warning : page.warnings()) {
                if (warnings.size() == 40) break;
                warnings.add(warning);
            }
            if (page.incomplete()) incomplete = true;
            if (page.httpStatus() == 0 || page.httpStatus() >= 300) {
                if (next.depth() > 0) {
                    incomplete = true;
                    warnings.add("A linked page returned HTTP " + page.httpStatus()
                            + " and was not actively tested.");
                }
                continue;
            }
            omitted += page.omittedCandidates();
            for (BrowserPageInspector.Candidate candidate : page.candidates()) {
                String key = candidateKey(candidate);
                if (candidates.containsKey(key)) continue;
                if (candidates.size() == MAX_SITE_CANDIDATES) {
                    omitted++;
                    continue;
                }
                candidates.put(key, candidate);
            }
            if (next.depth() >= MAX_CRAWL_DEPTH) {
                if (page.crawlLinks().stream().map(URI::create).map(XssAutoScanService::crawlKey).anyMatch(key -> !queued.contains(key))) {
                    incomplete = true;
                    warnings.add("Additional exact-origin pages were not crawled beyond depth "
                            + MAX_CRAWL_DEPTH + ".");
                }
                continue;
            }
            List<PageToVisit> nearby = new ArrayList<>();
            for (String value : page.crawlLinks()) {
                URI linked;
                try { linked = URI.create(value); }
                catch (IllegalArgumentException malformed) { continue; }
                if (!sameOrigin(root, linked)) continue;
                String key = crawlKey(linked);
                if (queued.add(key)) {
                    PageToVisit visit = new PageToVisit(linked, next.depth() + 1);
                    if (linked.getPath().startsWith(directory(root))) nearby.add(visit);
                    else queue.addLast(visit);
                }
            }
            // Keep the starting application's pages ahead of shared navigation to neighboring apps.
            List<PageToVisit> pending = new ArrayList<>(queue);
            pending.addAll(nearby);
            pending.sort(java.util.Comparator.comparing((PageToVisit item) -> !item.uri().getPath().startsWith(directory(root)))
                    .thenComparingInt(PageToVisit::depth));
            queue.clear(); queue.addAll(pending);
        }
        if (!queue.isEmpty()) {
            incomplete = true;
            warnings.add(System.nanoTime() >= deadline
                    ? "The site crawl stopped at its ninety-second discovery budget."
                    : "Additional same-origin pages were omitted by the twenty-four-page crawl limit.");
        }
        return new SiteDiscovery(List.copyOf(candidates.values()), omitted, List.copyOf(warnings),
                rootStatus, pagesVisited, incomplete);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedScans() {
        database.update("update testing_scan set status = 'INTERRUPTED' where status = 'RUNNING'");
    }

    private void insert(Scan scan) {
        database.update("insert into testing_scan(id, project_id, started_at, status, scan_json) values (?, ?, ?, ?, ?)",
                scan.id(), scan.projectId(), scan.startedAt().toString(), scan.status(), json.writeValueAsString(scan));
    }

    private void save(Scan scan) {
        synchronized (lifecycle) {
            // The closing check and write are atomic with stopWorker's final status write.
            if (closing && !scan.status().equals("INTERRUPTED")) {
                scan = finish(scan, "INTERRUPTED", scan.discoveredCount(), scan.omittedCandidates(),
                        scan.attempts(), append(scan.warnings(), "The application stopped before this scan finished."));
            }
            database.update("update testing_scan set status = ?, scan_json = ? where id = ? and project_id = ?",
                    scan.status(), json.writeValueAsString(scan), scan.id(), scan.projectId());
        }
    }

    private static Scan progress(Scan base, int discovered, int omitted, List<Attempt> attempts,
                                 List<String> warnings) {
        return new Scan(base.id(), base.projectId(), base.pageUrl(), "RUNNING", base.startedAt(), null,
                discovered, omitted, List.copyOf(attempts), List.copyOf(warnings));
    }

    private static Scan finish(Scan base, String status, int discovered, int omitted,
                               List<Attempt> attempts, List<String> warnings) {
        return new Scan(base.id(), base.projectId(), base.pageUrl(), status, base.startedAt(), Instant.now(),
                discovered, omitted, List.copyOf(attempts), List.copyOf(warnings));
    }

    private static boolean cancelled(Throwable failure) {
        return failure instanceof AppException app && app.code() == AppException.Code.CANCELLED;
    }

    private static String safeFailure(String prefix, Throwable failure) {
        return failure instanceof AppException app ? prefix + ": " + app.getMessage() + "."
                : prefix + ". Inspect the application log and retry the page.";
    }

    private static List<String> append(List<String> original, String value) {
        List<String> copy = new ArrayList<>(original);
        copy.add(value);
        return List.copyOf(copy);
    }

    private static List<String> boundedNotes(List<String> notes) {
        if (notes == null || notes.isEmpty()) return List.of();
        Set<String> unique = new LinkedHashSet<>();
        for (String note : notes) {
            if (unique.size() == 12) break;
            if (note != null && !note.isBlank()) unique.add(note.substring(0, Math.min(600, note.length())));
        }
        return List.copyOf(unique);
    }

    private static List<String> candidateNotes(BrowserPageInspector.Candidate candidate,
                                               List<String> notes) {
        List<String> combined = new ArrayList<>();
        if (candidate.discoveredOn() != null && !candidate.discoveredOn().isBlank()) {
            combined.add("Discovered on: " + candidate.discoveredOn());
        }
        if (notes != null) combined.addAll(notes);
        return boundedNotes(combined);
    }

    private static boolean sameOrigin(URI first, URI second) {
        return second != null && first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost().equalsIgnoreCase(second.getHost()) && port(first) == port(second)
                && second.getUserInfo() == null;
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort()
                : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String crawlKey(URI uri) {
        String path = uri.getRawPath() == null || uri.getRawPath().isBlank() ? "/" : uri.getRawPath();
        return uri.getScheme().toLowerCase() + "://" + uri.getHost().toLowerCase() + ':' + port(uri)
                + path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
    }

    private record PageToVisit(URI uri, int depth) {}
    private record SiteDiscovery(List<BrowserPageInspector.Candidate> candidates, int omittedCandidates,
                                 List<String> warnings, int rootStatus, int pagesVisited,
                                 boolean incomplete) {}

    private static TestingService.FormSpec form(BrowserPageInspector.Candidate candidate) {
        BrowserPageInspector.FormTarget form = candidate.form();
        if (form == null) throw AppException.invalid("The discovered POST form is missing its safe target descriptor.");
        return new TestingService.FormSpec(form.sourcePageUrl(), form.actionUrl(), form.formIndex(),
                form.fingerprint(), form.stored());
    }

    private static String directory(URI uri) {
        String path = uri.getPath();
        return path == null || path.isEmpty() ? "/" : path.substring(0, path.lastIndexOf('/') + 1);
    }

    private static String candidateKey(BrowserPageInspector.Candidate candidate) {
        URI uri = URI.create(candidate.url());
        // Only the mutated value is irrelevant; preserve all other query values and form identities.
        String canonical = candidate.form() != null ? candidate.form().actionUrl() + '\n' + candidate.form().fingerprint()
                : TestingService.mutate(uri, candidate.parameter(), candidate.location(), "huntassist").toASCIIString();
        return candidate.location() + '\n' + canonical + '\n' + candidate.parameter();
    }
}
