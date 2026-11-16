package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.evidence.EvidenceService;
import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class TestingService {
    public record ModuleInfo(String id, String title, String description) {}
    public record KnowledgeRef(String id, String title, String kind, List<String> sourceIds,
                               Map<String,String> sourceHashes) {}
    public record Probe(String id, String title, String context, String payloadTemplate,
                        String rationale, List<String> referenceIds, String origin,
                        String recipeSpec, String recipeFingerprint) {
        public Probe {
            referenceIds = referenceIds == null ? List.of() : List.copyOf(referenceIds);
            origin = origin == null ? "" : origin;
            recipeSpec = recipeSpec == null ? "" : recipeSpec;
            recipeFingerprint = recipeFingerprint == null ? "" : recipeFingerprint;
        }
    }
    public record FormSpec(String sourcePageUrl, String actionUrl, int formIndex,
                           String fingerprint, boolean stored) {
        public FormSpec(String sourcePageUrl, String actionUrl, int formIndex, String fingerprint) {
            this(sourcePageUrl, actionUrl, formIndex, fingerprint, false);
        }
    }
    public record Plan(UUID id, UUID projectId, String bugType, String url, String parameter,
                       String location, String contextHint, UUID endpointId, FormSpec form,
                       Instant createdAt,
                       String plannerStatus, int memoryRevision, List<KnowledgeRef> references,
                       List<Probe> probes, List<String> warnings, int maxRequests) {
        public Plan(UUID id, UUID projectId, String bugType, String url, String parameter,
                    String location, String contextHint, UUID endpointId, Instant createdAt,
                    String plannerStatus, int memoryRevision, List<KnowledgeRef> references,
                    List<Probe> probes, List<String> warnings, int maxRequests) {
            this(id, projectId, bugType, url, parameter, location, contextHint, endpointId, null,
                    createdAt, plannerStatus, memoryRevision, references, probes, warnings, maxRequests);
        }
    }
    public record ProbeOutcome(String probeId, String title, String requestUrl, String outcome,
                               int httpStatus, boolean reflected, boolean executed,
                               String responseExcerpt, String domExcerpt, int blockedRequests,
                               int requestCount, List<String> diagnostics, String marker) {
        public ProbeOutcome(String probeId, String title, String requestUrl, String outcome,
                            int httpStatus, boolean reflected, boolean executed,
                            String responseExcerpt, String domExcerpt, int blockedRequests,
                            int requestCount, List<String> diagnostics) {
            this(probeId, title, requestUrl, outcome, httpStatus, reflected, executed,
                    responseExcerpt, domExcerpt, blockedRequests, requestCount, diagnostics, "");
        }
    }
    public record Run(UUID id, UUID projectId, UUID planId, String status, Instant startedAt,
                      Instant finishedAt, List<ProbeOutcome> outcomes, String lessonId,
                      List<String> warnings) {}
    public record Inspection(ProbeOutcome outcome, String marker) {}

    private final ProjectService projects;
    private final EvidenceService evidence;
    private final MemoryService memory;
    private final Map<String,TestingExecutor> executors = new LinkedHashMap<>();
    private final JdbcTemplate database;
    private final Map<String,TestingModule> modules = new LinkedHashMap<>();
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    public TestingService(ProjectService projects, EvidenceService evidence, MemoryService memory,
                          List<TestingExecutor> engines, JdbcTemplate database, List<TestingModule> installed) {
        this.projects = projects; this.evidence = evidence; this.memory = memory;
        this.database = database;
        for (TestingExecutor executor : engines) {
            if (executors.putIfAbsent(executor.moduleId(),executor)!=null) throw new IllegalStateException("Duplicate testing executor");
        }
        for (TestingModule module : installed) {
            if (modules.putIfAbsent(module.info().id(), module) != null)
                throw new IllegalStateException("Duplicate testing module");
            if (!executors.containsKey(module.info().id())) throw new IllegalStateException("Testing module has no executor");
        }
        // A process interruption must never leave a previous run looking active or complete.
        database.update("update testing_run set status = 'INTERRUPTED', memory_pending = TRUE where status = 'RUNNING'");
    }

    public List<ModuleInfo> modules() { return modules.values().stream().map(TestingModule::info).toList(); }

    /**
     * Sends only the installed module's harmless marker baseline. Automatic discovery uses this to
     * decide whether an input is reflected before asking memory to prepare executable witnesses.
     */
    public Inspection inspect(UUID projectId, String bugType, String url, String parameter,
                              String location, Map<String,String> ephemeralHeaders) {
        return inspect(projectId, bugType, url, parameter, location,
                EphemeralBrowserSession.fromHeaders(sessionHeaders(ephemeralHeaders)));
    }

    public Inspection inspect(UUID projectId, String bugType, String url, String parameter,
                              String location, EphemeralBrowserSession session) {
        projects.require(projectId);
        TestingModule module = modules.get(bugType);
        TestingExecutor executor = executors.get(bugType);
        if (module == null || executor == null) throw AppException.invalid("Choose an installed testing module.");
        URI target = validateTarget(projectId, url);
        String loc = normalized(location, "QUERY");
        String name = parameter == null ? "" : parameter.strip();
        validateInput(target, name, loc);
        Plan inspectionPlan = new Plan(UUID.randomUUID(), projectId, bugType, target.toASCIIString(),
                name, loc, "AUTO", null, Instant.now(), "BASELINE_INSPECTION", 0,
                List.of(), List.of(), List.of(), 32);
        ProbeOutcome outcome = executor.execute(inspectionPlan, module.baseline(),
                session == null ? EphemeralBrowserSession.empty() : session,
                uri -> projects.isInScope(projectId, uri.getHost()));
        String marker = outcome.marker() == null || outcome.marker().isBlank()
                ? inputValue(URI.create(outcome.requestUrl()), name, loc) : outcome.marker();
        return new Inspection(outcome, marker);
    }

    public Inspection inspectForm(UUID projectId, String bugType, FormSpec form, String parameter,
                                  EphemeralBrowserSession session) {
        projects.require(projectId);
        TestingModule module = modules.get(bugType);
        TestingExecutor executor = executors.get(bugType);
        if (module == null || executor == null) throw AppException.invalid("Choose an installed testing module.");
        URI target = validateTarget(projectId, form == null ? "" : form.sourcePageUrl());
        String name = parameter == null ? "" : parameter.strip();
        validateInput(projectId, target, name, "POST_FORM", form);
        Plan inspectionPlan = new Plan(UUID.randomUUID(), projectId, bugType, target.toASCIIString(),
                name, "POST_FORM", "AUTO", null, form, Instant.now(), "BASELINE_INSPECTION", 0,
                List.of(), List.of(), List.of(), 32);
        ProbeOutcome outcome = executor.execute(inspectionPlan, module.baseline(),
                session == null ? EphemeralBrowserSession.empty() : session,
                uri -> projects.isInScope(projectId, uri.getHost()));
        return new Inspection(outcome, outcome.marker());
    }

    /** Pure planning: no target requests are made here. */
    public Plan plan(UUID projectId, String bugType, String url, String parameter, String location,
                     String contextHint, UUID endpointId) {
        return planInternal(projectId, bugType, url, parameter, location, contextHint, endpointId, null);
    }

    public Plan planForm(UUID projectId, String bugType, FormSpec form, String parameter,
                         String contextHint) {
        return planInternal(projectId, bugType, form == null ? "" : form.sourcePageUrl(), parameter,
                "POST_FORM", contextHint, null, form);
    }

    private Plan planInternal(UUID projectId, String bugType, String url, String parameter,
                              String location, String contextHint, UUID endpointId, FormSpec form) {
        var project = projects.require(projectId);
        TestingModule module = modules.get(bugType);
        if (module == null) throw AppException.invalid("Choose an installed testing module.");
        URI target = validateTarget(projectId, url);
        String loc = normalized(location, "QUERY");
        String hint = normalized(contextHint, "AUTO");
        String name = parameter == null ? "" : parameter.strip();
        validateInput(projectId, target, name, loc, form);
        if (!Set.of("AUTO", "HTML", "ATTRIBUTE", "JS_STRING", "TEMPLATE_LITERAL", "DOM",
                "HTML_TEXT", "HTML_ATTRIBUTE_DOUBLE", "HTML_ATTRIBUTE_SINGLE", "HTML_ATTRIBUTE_UNQUOTED",
                "HTML_COMMENT", "SELECT_OPTION", "RCDATA_TEXTAREA", "RCDATA_TITLE", "RAWTEXT_STYLE",
                "SCRIPT_DATA", "JS_STRING_SINGLE", "JS_STRING_DOUBLE", "JS_TEMPLATE",
                "DOM_HTML").contains(hint))
            throw AppException.invalid("Choose a supported input context.");
        if (endpointId != null) {
            if (form != null) throw AppException.invalid("Captured GET endpoints cannot be attached to a POST-form plan.");
            if (!evidence.correspondsToGetEndpoint(projectId, endpointId, target.toASCIIString()))
                throw AppException.invalid("The target URL must match the selected captured GET route.");
        }
        var proposal = module.propose(new TestingModule.Input(target.toASCIIString(), name, loc, hint,
                form != null && form.stored()));
        if (proposal.probes().isEmpty() && !proposal.plannerStatus().equals("MODEL_PARTIAL"))
            throw AppException.invalid("No supported tests match this memory and input context. Add relevant knowledge or choose another context.");
        if (proposal.probes().size() > 12) throw AppException.invalid("A testing module may propose at most twelve tests.");
        List<Probe> selectedProbes = form == null ? List.copyOf(proposal.probes())
                : proposal.probes().stream().limit(2).toList();
        List<String> warnings = new ArrayList<>(proposal.warnings());
        if (form == null) {
            warnings.add("This plan mutates only the selected GET query or fragment input.");
        } else {
            warnings.add(form.stored()
                    ? "This content-form plan creates bounded canary entries and checks a subsequent GET readback for stored execution. Entries may remain until the tester removes them. It does not cover arbitrary multi-step or AJAX workflows."
                    : "This plan resubmits one strictly filtered classic URL-encoded POST form from a fresh page load and checks its immediate response.");
            if (selectedProbes.size() < proposal.probes().size()) {
                warnings.add("The POST plan was capped at two active probes so one run performs at most three writes including its plain-marker baseline.");
            }
        }
        warnings.add("Each probe opens a fresh browser context. Only the target origin can load; third-party dependencies may be blocked.");
        warnings.add("The exact target/action URL and bounded response/DOM excerpts are saved locally. Form bodies and session credentials are not saved.");
        if (!project.restrictions().isBlank()) warnings.add("Program restrictions to check before running: " + project.restrictions());
        Plan plan = new Plan(UUID.randomUUID(), projectId, bugType, target.toASCIIString(), name, loc, hint,
                endpointId, form, Instant.now(), proposal.plannerStatus(), proposal.memoryRevision(),
                List.copyOf(proposal.references()), selectedProbes, List.copyOf(warnings),
                selectedProbes.isEmpty() ? 0 : (selectedProbes.size() + 1) * (form == null ? 32 : 48));
        validatePlan(plan);
        synchronized (memory) {
            var state=memory.read(bugType);
            if (state.revision()!=proposal.memoryRevision()) throw AppException.conflict("Memory changed during planning. Try creating the plan again.");
            database.update("insert into testing_plan(id, project_id, created_at, plan_json, memory_fingerprint) values (?, ?, ?, ?, ?)",
                    plan.id(), projectId, plan.createdAt().toString(), json.writeValueAsString(plan), memoryFingerprint(state));
        }
        return plan;
    }

    public Plan show(UUID projectId, UUID planId) {
        projects.require(projectId);
        return database.query("select plan_json from testing_plan where project_id = ? and id = ?",
                (rs, i) -> json.readValue(rs.getString(1), Plan.class), projectId, planId).stream().findFirst()
                .orElseThrow(() -> AppException.notFound("Testing plan not found in this workspace."));
    }
    public List<Plan> plans(UUID projectId) {
        projects.require(projectId);
        return database.query("select plan_json from testing_plan where project_id = ? order by created_at desc limit 100",
                (rs, i) -> json.readValue(rs.getString(1), Plan.class), projectId);
    }
    public Run result(UUID projectId, UUID runId) {
        projects.require(projectId);
        return database.query("select run_json, status from testing_run where project_id = ? and id = ?", (rs, i) -> {
            Run run = json.readValue(rs.getString(1), Run.class);
            return new Run(run.id(),run.projectId(),run.planId(),rs.getString(2),run.startedAt(),run.finishedAt(),
                    run.outcomes(),run.lessonId(),run.warnings());
        }, projectId, runId).stream().findFirst().orElseThrow(() -> AppException.notFound("Test run not found."));
    }
    public List<Run> history(UUID projectId) {
        projects.require(projectId);
        return database.queryForList("select id from testing_run where project_id = ? order by started_at desc limit 100",
                UUID.class, projectId).stream().map(id -> result(projectId,id)).toList();
    }

    /** Serialized per local application to keep execution and resource budgets explicit. */
    public synchronized Run run(UUID projectId, UUID planId, Map<String,String> ephemeralHeaders) {
        return run(projectId, planId,
                EphemeralBrowserSession.fromHeaders(sessionHeaders(ephemeralHeaders)));
    }

    public synchronized Run run(UUID projectId, UUID planId, EphemeralBrowserSession ephemeralSession) {
        Plan plan = show(projectId, planId);
        if (plan.probes().isEmpty()) throw AppException.invalid("This plan contains only unsupported techniques and cannot be run.");
        validateTarget(projectId, plan.url());
        EphemeralBrowserSession session = ephemeralSession == null
                ? EphemeralBrowserSession.empty() : ephemeralSession;
        verifyMemory(plan);
        validatePlan(plan);
        Run run = new Run(UUID.randomUUID(), projectId, plan.id(), "RUNNING", Instant.now(), null, List.of(), "", List.of());
        database.update("insert into testing_run(id, project_id, plan_id, started_at, status, run_json) values (?, ?, ?, ?, ?, ?)",
                run.id(), projectId, plan.id(), run.startedAt().toString(), run.status(), json.writeValueAsString(run));
        List<ProbeOutcome> outcomes = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        String status = "COMPLETED";
        try {
            List<Probe> probes = new ArrayList<>();
            probes.add(modules.get(plan.bugType()).baseline());
            probes.addAll(plan.probes());
            for (Probe probe : probes) {
                if (Thread.currentThread().isInterrupted()) { status = "INTERRUPTED"; break; }
                var observed=executors.get(plan.bugType()).execute(plan,probe,session,
                        uri -> projects.isInScope(projectId,uri.getHost()));
                outcomes.add(observed);
                save(new Run(run.id(),projectId,planId,"RUNNING",run.startedAt(),null,List.copyOf(outcomes),"",List.copyOf(warnings)));
                if (probe.id().equals("baseline") && observed.executed()) {
                    status = "INCOMPLETE";
                    warnings.add("The plain-marker baseline unexpectedly triggered the execution witness. Stop and inspect the page before interpreting XSS results.");
                    break;
                }
                if ("BLOCKED".equals(observed.outcome()) || observed.httpStatus() >= 400) {
                    status = "INCOMPLETE";
                    if (!warnings.contains("Some tests had blocked requests or HTTP errors; inspect their coverage limits."))
                        warnings.add("Some tests had blocked requests or HTTP errors; inspect their coverage limits.");
                }
                if ("ERROR".equals(observed.outcome())) { status = "INCOMPLETE"; warnings.add("A browser test could not complete; inspect its diagnostics."); break; }
            }
        } catch (RuntimeException failure) {
            status = Thread.currentThread().isInterrupted() ? "INTERRUPTED" : "INCOMPLETE";
            warnings.add(failure instanceof AppException ? failure.getMessage() : "The browser operation stopped before all tests completed.");
        }
        Run finished = new Run(run.id(),projectId,planId,status,run.startedAt(),Instant.now(),List.copyOf(outcomes),"",List.copyOf(warnings));
        save(finished);
        if (outcomes.stream().anyMatch(o -> !o.probeId().equals("baseline"))) {
            try {
                String lesson = memory.teach(plan.bugType(), "Test result: " + URI.create(plan.url()).getHost(),
                        lessonText(plan, finished), "test:" + finished.id()).id();
                finished = new Run(finished.id(),projectId,planId,status,finished.startedAt(),finished.finishedAt(),
                        finished.outcomes(),lesson,finished.warnings());
            } catch (RuntimeException failure) {
                warnings.add("Results saved. The memory lesson is pending and will be retried while HuntAssist runs.");
                finished = new Run(finished.id(),projectId,planId,status,finished.startedAt(),finished.finishedAt(),
                        finished.outcomes(),"",List.copyOf(warnings));
            }
            save(finished);
        }
        return finished;
    }

    /** The persisted result is also the delivery record, so a crash cannot lose its proposed lesson. */
    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(initialDelay=30000,fixedDelay=30000)
    public synchronized void retryLessons() {
        var pending=database.query("select id, project_id from testing_run where memory_pending = TRUE and status <> 'RUNNING' order by memory_attempts, started_at limit 100",
                (rs,i) -> result(rs.getObject("project_id",UUID.class),rs.getObject("id",UUID.class)));
        for (Run run:pending) {
            if (!run.lessonId().isBlank() || run.outcomes().stream().noneMatch(o -> !o.probeId().equals("baseline"))) {
                database.update("update testing_run set memory_pending = FALSE where id = ?",run.id()); continue;
            }
            try {
                Plan plan=show(run.projectId(),run.planId());
                String lesson=memory.teach(plan.bugType(),"Test result: "+URI.create(plan.url()).getHost(),
                        lessonText(plan,run),"test:"+run.id()).id();
                save(new Run(run.id(),run.projectId(),run.planId(),result(run.projectId(),run.id()).status(),run.startedAt(),run.finishedAt(),
                        run.outcomes(),lesson,run.warnings().stream().filter(w -> !w.startsWith("Results saved. The memory lesson is pending")).toList()));
            } catch (RuntimeException ignored) {
                database.update("update testing_run set memory_attempts = memory_attempts + 1 where id = ?",run.id());
            }
        }
    }

    private void save(Run run) {
        boolean pending=!run.status().equals("RUNNING") && run.lessonId().isBlank()
                && run.outcomes().stream().anyMatch(o -> !o.probeId().equals("baseline"));
        database.update("update testing_run set status = ?, run_json = ?, memory_pending = ? where id = ? and project_id = ?",
                run.status(), json.writeValueAsString(run), pending, run.id(), run.projectId());
    }
    private void verifyMemory(Plan plan) {
        var current = memory.read(plan.bugType());
        String expected=database.queryForObject("select memory_fingerprint from testing_plan where project_id = ? and id = ?",
                String.class,plan.projectId(),plan.id());
        if (!memoryFingerprint(current).equals(expected))
            throw AppException.conflict("The memory changed after this plan was created. Create a fresh plan before running.");
        for (KnowledgeRef reference : plan.references()) for (String id : reference.sourceIds()) memory.sourceContent(plan.bugType(), id);
    }
    private void validatePlan(Plan plan) {
        TestingExecutor executor=executors.get(plan.bugType());
        TestingModule module=modules.get(plan.bugType());
        if (executor==null || module==null) throw AppException.invalid("The saved plan's testing module is not installed.");
        executor.validate(plan,module.baseline());
        for (Probe probe:plan.probes()) executor.validate(plan,probe);
    }
    private String memoryFingerprint(MemoryService.State state) {
        var sources=state.sources().stream().sorted(java.util.Comparator.comparing(MemoryService.Source::id))
                .map(s -> List.of(s.id(),s.sha256())).toList();
        var methods=state.methods().stream().sorted(java.util.Comparator.comparing(MemoryService.Method::key))
                .map(m -> List.of(m.key(),m.title(),m.appliesWhen(),m.prerequisites(),m.steps(),m.observations(),m.limitations(),
                        m.sourceIds(),new java.util.TreeMap<>(m.sourceHashes()))).toList();
        var lessons=state.lessons().stream().filter(l -> l.state().equals("APPROVED"))
                .sorted(java.util.Comparator.comparing(MemoryService.Lesson::id))
                .map(l -> List.of(l.id(),l.title(),l.text(),l.sourceResultId())).toList();
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsBytes(List.of(sources,methods,lessons))));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static String lessonText(Plan plan, Run run) {
        StringBuilder text = new StringBuilder("Candidate lesson from an actual browser test, pending review.\n")
                .append("Project: ").append(plan.projectId()).append("\nPlan: ").append(plan.id())
                .append("\nRun: ").append(run.id()).append("\nMemory revision: ").append(plan.memoryRevision())
                .append("\nContext: ").append(plan.contextHint()).append(" / ").append(plan.location())
                .append("\nStatus: ").append(run.status()).append('\n');
        for (ProbeOutcome outcome : run.outcomes()) text.append(outcome.probeId()).append(": ").append(outcome.outcome()).append('\n');
        return text.append("\nAn execution witness applies only to this input and browser context. Reflection alone is not XSS; no signal does not prove the page safe. Review the saved evidence before generalizing this into a technique.").toString();
    }
    URI validateTarget(UUID projectId, String value) {
        try {
            if (value == null || value.length() > 8192 || value.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
            URI uri = URI.create(value.strip());
            if (!Set.of("http","https").contains(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getPort() == 0 || uri.getPort() > 65535) throw new IllegalArgumentException();
            if (!projects.isInScope(projectId, uri.getHost())) throw AppException.refused("The target host is outside this workspace's scope.");
            return uri;
        } catch (IllegalArgumentException failure) { throw AppException.invalid("Enter a complete http(s) URL without embedded credentials."); }
    }
    private static void validateInput(URI target, String name, String location) {
        if (!Set.of("QUERY", "FRAGMENT").contains(location))
            throw AppException.invalid("Choose query or fragment input.");
        if (name.length() > 120 || name.codePoints().anyMatch(Character::isISOControl))
            throw AppException.invalid("Use a parameter name of up to 120 characters.");
        if (location.equals("QUERY")) {
            if (name.isEmpty() || parameterCount(target, name) != 1)
                throw AppException.invalid("The full URL must contain the selected query parameter exactly once.");
        } else if (!name.isEmpty()) {
            throw AppException.invalid("Leave the parameter empty when testing the whole URL fragment.");
        }
    }

    private void validateInput(UUID projectId, URI target, String name, String location,
                               FormSpec form) {
        if (!"POST_FORM".equals(location)) {
            if (form != null) throw AppException.invalid("A form descriptor is valid only for a POST-form input.");
            validateInput(target, name, location);
            return;
        }
        if (form == null || name.isBlank() || name.length() > 120
                || name.codePoints().anyMatch(Character::isISOControl)
                || form.formIndex() < 0 || form.formIndex() > 200
                || form.fingerprint() == null || !form.fingerprint().matches("[0-9a-f]{64}")) {
            throw AppException.invalid("Choose a valid automatically discovered POST form input.");
        }
        URI source = validateTarget(projectId, form.sourcePageUrl());
        URI action = validateTarget(projectId, form.actionUrl());
        if (!source.toASCIIString().equals(target.toASCIIString()) || !sameOrigin(source, action)) {
            throw AppException.refused("The POST form must submit from and to the exact authorized origin.");
        }
        String expected = ca.yorku.eecs3311.huntassist.testing.browser.BrowserPageInspector
                .formFingerprint(source, action, form.formIndex(), name, form.stored());
        if (!java.security.MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                form.fingerprint().getBytes(StandardCharsets.US_ASCII))) {
            throw AppException.conflict("The POST form identity is invalid. Discover the page again.");
        }
    }
    private static String normalized(String value, String fallback) { return value == null || value.isBlank() ? fallback : value.strip().toUpperCase(java.util.Locale.ROOT); }
    private static boolean sameOrigin(URI first, URI second) {
        return first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost().equalsIgnoreCase(second.getHost())
                && port(first) == port(second) && second.getUserInfo() == null;
    }
    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort()
                : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }
    private static int parameterCount(URI uri, String name) {
        int count=0;
        if (uri.getRawQuery() != null) for (String part : uri.getRawQuery().split("&", -1)) {
            if (decode(part.split("=",2)[0]).equals(name)) count++;
        }
        return count;
    }
    static URI mutate(URI uri, String name, String location, String payload) {
        String encoded = URLEncoder.encode(payload, StandardCharsets.UTF_8).replace("+", "%20");
        String base = uri.getScheme()+"://"+uri.getRawAuthority()+(uri.getRawPath().isEmpty()?"/":uri.getRawPath());
        if (location.equals("FRAGMENT")) return URI.create(base+(uri.getRawQuery()==null?"":"?"+uri.getRawQuery())+"#"+encoded);
        List<String> parts = new ArrayList<>();
        for (String part : uri.getRawQuery().split("&",-1)) {
            String key = part.split("=",2)[0]; parts.add(decode(key).equals(name) ? key+"="+encoded : part);
        }
        return URI.create(base+"?"+String.join("&",parts)+(uri.getRawFragment()==null?"":"#"+uri.getRawFragment()));
    }
    private static String decode(String text) {
        try { return URLDecoder.decode(text,StandardCharsets.UTF_8); }
        catch (IllegalArgumentException failure) { throw AppException.invalid("The URL contains invalid percent encoding."); }
    }
    private static String inputValue(URI uri, String name, String location) {
        if (location.equals("FRAGMENT")) return uri.getRawFragment() == null ? "" : decode(uri.getRawFragment());
        if (uri.getRawQuery() == null) return "";
        for (String part : uri.getRawQuery().split("&", -1)) {
            String[] pair = part.split("=", 2);
            if (decode(pair[0]).equals(name)) return pair.length == 2 ? decode(pair[1]) : "";
        }
        return "";
    }
    static Map<String,String> sessionHeaders(Map<String,String> input) {
        if (input == null || input.isEmpty()) return Map.of();
        Map<String,String> result = new LinkedHashMap<>();
        for (var entry : input.entrySet()) {
            String key = entry.getKey(); String value = entry.getValue();
            if (key == null || (!key.equalsIgnoreCase("Cookie") && !key.equalsIgnoreCase("Authorization"))
                    || value == null || value.length()>4096 || value.codePoints().anyMatch(Character::isISOControl))
                throw AppException.invalid("Session headers may contain only Cookie or Authorization without control characters.");
            String canonical = key.equalsIgnoreCase("Cookie") ? "Cookie" : "Authorization";
            if (result.putIfAbsent(canonical,value)!=null) throw AppException.invalid("Use each session header only once.");
        }
        return Map.copyOf(result);
    }
}
