package ca.yorku.eecs3311.huntassist.presentation.cli;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.testing.TestingService;
import ca.yorku.eecs3311.huntassist.testing.XssAutoScanService;
import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import ca.yorku.eecs3311.huntassist.testing.browser.InteractiveLoginService;
import ca.yorku.eecs3311.huntassist.testing.xss.XssRecipeCompiler;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.net.URI;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** One conversational terminal session. Session choices never escape this process. */
final class ChatSession {
    private static final Pattern SAVED_MARKER = Pattern.compile("[A-Za-z0-9_-]{16,80}");
    private static final int MAX_PAYLOAD_WITNESSES = 20;
    private static final int MAX_PAYLOAD_DISPLAY = 2_000;

    private final BufferedReader input;
    private final PrintWriter out;
    private final ProjectService projects;
    private final XssAutoScanService scans;
    private final TestingService testing;
    private final ChatIntentParser parser;
    private final InteractiveLoginService login;

    private UUID selectedProject;
    private UUID lastScanProject;
    private UUID lastScan;
    private UUID sessionProject;
    private EphemeralBrowserSession session = EphemeralBrowserSession.empty();
    private ChatIntentParser.Scan pendingScopeScan;

    ChatSession(Reader input, PrintWriter out, ProjectService projects,
                XssAutoScanService scans, TestingService testing, ChatIntentParser parser) {
        this(input, out, projects, scans, testing, parser, null);
    }

    ChatSession(Reader input, PrintWriter out, ProjectService projects,
                XssAutoScanService scans, TestingService testing, ChatIntentParser parser,
                InteractiveLoginService login) {
        this.input = input instanceof BufferedReader buffered ? buffered : new BufferedReader(input);
        this.out = out;
        this.projects = projects;
        this.scans = scans;
        this.testing = testing;
        this.parser = parser;
        this.login = login;
    }

    int run() {
        greet();
        while (!Thread.currentThread().isInterrupted()) {
            out.print("huntassist> ");
            out.flush();
            String line = readLine();
            if (line == null) {
                out.println();
                out.println("Goodbye.");
                out.flush();
                return 0;
            }
            if (processOneInput(line)) return 0;
        }
        return 130;
    }

    /** Process one turn while retaining this conversation's workspace and last result. */
    boolean processOneInput(String line) {
        if (line == null || line.isBlank()) return false;
        ChatIntentParser.Intent intent = parser.parse(line);
        try {
            return handle(intent);
        } catch (AppException failure) {
            out.println("I could not do that: " + safe(failure.getMessage()));
            out.flush();
            return false;
        }
    }

    private void greet() {
        out.println("HuntAssist chat");
        out.println("Tell me what you want to do. For example: test https://example.test/search?q=hello for XSS");
        out.println("Type help for more examples, or exit when you are done.");
        List<ProjectService.Project> available = projects.list();
        if (available.size() == 1) {
            selectedProject = available.get(0).id();
            out.println("Using workspace: " + safe(available.get(0).name()));
        } else if (available.isEmpty()) {
            out.println("No workspaces exist yet. Open the browser interface once, create an authorized workspace,"
                    + " then return here and I will select it automatically.");
        } else {
            out.println(available.size() + " workspaces are available. I can choose the unique one that covers a page,"
                    + " or you can say use workspace NAME.");
        }
        out.flush();
    }

    /** @return true when the session should end. */
    private boolean handle(ChatIntentParser.Intent intent) {
        if (intent == ChatIntentParser.Simple.EXIT) {
            out.println("Goodbye.");
            out.flush();
            return true;
        }
        if (intent == ChatIntentParser.Simple.HELP) {
            help();
        } else if (intent == ChatIntentParser.Simple.LIST_WORKSPACES) {
            listWorkspaces();
        } else if (intent == ChatIntentParser.Simple.CURRENT_WORKSPACE) {
            currentWorkspace();
        } else if (intent == ChatIntentParser.Simple.SHOW_LAST_RESULT) {
            showLastResult(false);
        } else if (intent == ChatIntentParser.Simple.SHOW_LAST_RESULT_WITH_LIMITS) {
            showLastResult(true);
        } else if (intent == ChatIntentParser.Simple.REPORT_LAST_RESULT) {
            reportLastResult();
        } else if (intent == ChatIntentParser.Simple.ASSESS_LAST_RESULT) {
            assessLastResult();
        } else if (intent == ChatIntentParser.Simple.SHOW_LAST_PAYLOADS) {
            showLastPayloads();
        } else if (intent == ChatIntentParser.Simple.ADD_PENDING_SCOPE) {
            addPendingScope();
        } else if (intent == ChatIntentParser.Simple.CLEAR_SESSION) {
            session = EphemeralBrowserSession.empty();
            sessionProject = null;
            out.println("The session file values were cleared, along with any captured sign-in from this chat.");
        } else if (intent instanceof ChatIntentParser.SelectWorkspace selection) {
            selectWorkspace(selection.selector());
        } else if (intent instanceof ChatIntentParser.SessionFile session) {
            loadSession(session.path());
        } else if (intent instanceof ChatIntentParser.SignIn signIn) {
            signIn(signIn.url());
        } else if (intent instanceof ChatIntentParser.Scan request) {
            runScan(request);
        } else if (intent instanceof ChatIntentParser.Unknown unknown && !unknown.guidance().isBlank()) {
            out.println(safe(unknown.guidance()));
        }
        out.flush();
        return false;
    }

    private void help() {
        out.println("You can talk to me like this:");
        out.println("  test https://example.test/search?q=hello for XSS");
        out.println("  add it to the scope   (after I refuse an unscoped page)");
        out.println("  show the last result");
        out.println("  show payloads   (exact canaries that produced execution witnesses)");
        out.println("  list workspaces");
        out.println("  use workspace Local lab");
        out.println("  use session file /private/path/session.json");
        out.println("  sign in at https://example.test/login");
        out.println("  clear session");
        out.println("  which workspace am I using?");
        out.println("  exit");
        out.println("I only perform the supported HuntAssist actions. I do not run shell commands or code.");
    }

    private void loadSession(String value) {
        if (selectedProject == null) {
            throw AppException.invalid("Choose a workspace before loading private session values.");
        }
        try {
            session = session.withHeaders(SessionHeaderFile.read(Path.of(value)));
        } catch (InvalidPathException failure) {
            throw AppException.invalid("Choose a valid private session header file path.");
        }
        sessionProject = selectedProject;
        out.println("A private session file is loaded for future scans in this chat.");
        out.println("Its Cookie/Authorization values will not be printed or stored by HuntAssist.");
    }

    private void signIn(String url) {
        if (login == null) throw AppException.unavailable("Interactive sign-in is not available in this process.");
        UUID project = chooseWorkspaceFor(url);
        out.println("Opening a private sign-in browser. Complete every login or MFA step yourself,");
        out.println("then close every sign-in window. HuntAssist will reuse the captured browser session in this chat.");
        out.flush();
        EphemeralBrowserSession captured = login.capture(project, url);
        session = captured.withHeaders(session.headers());
        sessionProject = project;
        out.println("Signed-in session captured in memory for this workspace. Password and form values were not collected,");
        out.println("and the captured site cookies/storage will not be written to HuntAssist's database.");
    }

    private void listWorkspaces() {
        List<ProjectService.Project> available = projects.list();
        if (available.isEmpty()) {
            out.println("No workspaces exist yet. Create one once in the browser interface, then return here.");
            return;
        }
        for (ProjectService.Project project : available) {
            String marker = project.id().equals(selectedProject) ? "*" : " ";
            out.printf("%s %s  %s%n", marker, safe(project.name()), project.id());
            out.println("    Includes: " + safe(String.join(", ", project.includes())));
        }
        out.println("* marks the workspace currently used by this chat.");
    }

    private void currentWorkspace() {
        if (selectedProject == null) {
            out.println("No workspace is selected yet. Say list workspaces or give me a scoped page to test.");
            return;
        }
        ProjectService.Project project = projects.require(selectedProject);
        out.println("Using workspace: " + safe(project.name()) + " (" + project.id() + ")");
    }

    private void selectWorkspace(String selector) {
        List<ProjectService.Project> matches = new ArrayList<>();
        UUID identifier = canonicalUuid(selector);
        for (ProjectService.Project project : projects.list()) {
            if ((identifier != null && project.id().equals(identifier))
                    || project.name().equalsIgnoreCase(selector.strip())) {
                matches.add(project);
            }
        }
        if (matches.isEmpty()) throw AppException.notFound("No matching workspace was found.");
        if (matches.size() > 1) {
            throw AppException.invalid("More than one workspace has that name. Say use workspace followed by its ID.");
        }
        UUID nextProject = matches.get(0).id();
        clearSessionForWorkspaceChange(nextProject);
        selectedProject = nextProject;
        if (!selectedProject.equals(lastScanProject)) {
            lastScan = null;
            lastScanProject = null;
        }
        out.println("Using workspace: " + safe(matches.get(0).name()));
    }

    private void runScan(ChatIntentParser.Scan request) {
        if (!request.bugType().equals("xss")) {
            throw AppException.invalid("Only the XSS testing workflow is installed right now.");
        }
        UUID project;
        try {
            project = chooseWorkspaceFor(request.url());
            pendingScopeScan = null;
        } catch (AppException failure) {
            pendingScopeScan = failure.code() == AppException.Code.REFUSED ? request : null;
            throw failure;
        }
        if (!session.isEmpty() && !project.equals(sessionProject)) {
            session = EphemeralBrowserSession.empty();
            sessionProject = null;
            out.println("The previous private session was cleared because this scan uses a different workspace.");
        }
        ProjectService.Project workspace = projects.require(project);
        out.println("Testing the site for XSS from the supplied page with workspace " + safe(workspace.name()) + ".");
        out.println("I will crawl a bounded set of same-origin pages, discover eligible inputs, use the XSS memory,");
        out.println("and save bounded browser evidence.");
        out.flush();
        XssAutoScanService.Scan result = session.hasCapturedBrowserState()
                ? scans.scan(project, request.url(), session)
                : scans.scan(project, request.url(), session.headers());
        lastScan = result.id();
        lastScanProject = result.projectId();
        printScan(result);
        if (request.includeLimits()) printResultLimits(result);
    }

    private void addPendingScope() {
        if (pendingScopeScan == null) {
            out.println("Give me the authorized page you want to test first. If it is outside every workspace,");
            out.println("I can then add only its exact host and resume that scan.");
            return;
        }
        ChatIntentParser.Scan pending = pendingScopeScan;
        String host = URI.create(pending.url()).getHost();
        List<ProjectService.Project> matches = projects.list().stream()
                .filter(project -> projects.isInScope(project.id(), host)).toList();
        ProjectService.Project workspace;
        if (matches.size() == 1) {
            workspace = matches.get(0);
            out.println("That exact host is already included in workspace " + safe(workspace.name()) + ".");
        } else if (matches.size() > 1) {
            out.println("More than one workspace now includes " + safe(host) + ":");
            for (ProjectService.Project match : matches) {
                out.println("  " + safe(match.name()) + "  " + match.id());
            }
            throw AppException.invalid("Choose one with: use workspace NAME, then repeat the scan.");
        } else {
            workspace = projects.create(scopeWorkspaceName(host), List.of(host), List.of(),
                    "Exact host added from HuntAssist chat at the user's request. Follow the target program's authorization and restrictions.");
            out.println("Created workspace " + safe(workspace.name()) + " with exact host " + safe(host) + ".");
            out.println("No wildcard was added. Confirm that the target program authorizes this host before testing.");
        }
        clearSessionForWorkspaceChange(workspace.id());
        selectedProject = workspace.id();
        if (!selectedProject.equals(lastScanProject)) {
            lastScan = null;
            lastScanProject = null;
        }
        pendingScopeScan = null;
        out.println("Resuming your pending XSS scan.");
        runScan(pending);
    }

    private UUID chooseWorkspaceFor(String url) {
        final String host;
        try {
            host = URI.create(url).getHost();
        } catch (IllegalArgumentException failure) {
            throw AppException.invalid("Enter a complete http(s) page URL without embedded credentials.");
        }
        if (host == null) throw AppException.invalid("Enter a complete http(s) page URL without embedded credentials.");
        if (selectedProject != null && projects.isInScope(selectedProject, host)) return selectedProject;

        List<ProjectService.Project> matches = projects.list().stream()
                .filter(project -> projects.isInScope(project.id(), host)).toList();
        if (matches.size() == 1) {
            UUID nextProject = matches.get(0).id();
            clearSessionForWorkspaceChange(nextProject);
            selectedProject = nextProject;
            if (!selectedProject.equals(lastScanProject)) {
                lastScan = null;
                lastScanProject = null;
            }
            out.println("Using the only workspace that includes " + safe(host) + ": " + safe(matches.get(0).name()));
            return selectedProject;
        }
        if (matches.isEmpty()) {
            throw AppException.refused("That host is not included in any workspace. "
                    + "Say add it to the scope to create an exact-host workspace and resume this scan.");
        }
        out.println("More than one workspace includes that host:");
        for (ProjectService.Project match : matches) out.println("  " + safe(match.name()) + "  " + match.id());
        throw AppException.invalid("Choose one with: use workspace NAME");
    }

    private void showLastResult(boolean includeLimits) {
        XssAutoScanService.Scan result = latestScan();
        if (result == null) {
            out.println("This workspace has no automatic XSS scan results yet.");
            return;
        }
        printScan(result);
        if (includeLimits) printResultLimits(result);
    }

    private void printResultLimits(XssAutoScanService.Scan result) {
        long gaps = result.attempts().stream().filter(ChatSession::isCoverageGap).count();
        out.println("Unknowns: " + gaps + " recorded input attempt(s) were skipped, unsupported, or incomplete; "
                + result.omittedCandidates() + " discovery candidate(s) were omitted. Inputs beyond this bounded "
                + "crawl were not assessed, and lack of a witness does not establish safety.");
        if (!result.status().equals("COMPLETED")) {
            out.println("Unknowns: the saved scan status is " + safe(result.status())
                    + "; remaining browser checks may be incomplete.");
        }
        out.println("Unsupported fields: this scan did not verify remediation, assemble a standalone "
                + "reproduction package, or measure sandbox residue and cleanup.");
    }

    private void reportLastResult() {
        XssAutoScanService.Scan result = latestScan();
        if (result == null) {
            out.println("This workspace has no completed XSS scan to report yet.");
            return;
        }
        printScan(result);
        out.println("Bounded report for this saved scan:");
        out.println("Confirmed browser execution evidence: " + result.executionObservedCount()
                + " input(s), as identified above. These observations do not establish that other inputs are safe.");
        out.println("Unknowns: skipped, incomplete, and untested checks remain unresolved; review the saved evidence.");
        out.println("Remediation status: not checked by this scan.");
        out.println("Reproduction package: not assembled by this chat; review the saved plan, run, and browser evidence before sharing one.");
        out.println("Sandbox residue: not measured by this scan, so cleanup cannot be asserted.");
    }

    private void assessLastResult() {
        XssAutoScanService.Scan result = latestScan();
        if (result == null) {
            out.println("This workspace has no completed XSS scan to assess yet.");
            return;
        }
        printScan(result);
        if (result.executionObservedCount() > 0) {
            out.println("Exploitability: saved browser evidence confirms script execution in the tested context; "
                    + "effect on other pages, users, or privileges was not established.");
            out.println("Severity: cannot be rated from this scan alone; reach, privilege, and impact were not measured.");
        } else {
            out.println("Exploitability: no XSS execution finding is confirmed by the saved browser evidence. "
                    + "That does not establish that the site is safe.");
            out.println("Severity: there is no confirmed XSS finding to rate from this scan.");
        }
        printResultLimits(result);
        out.println("Evidence preservation: the saved scan and its linked evidence remain in local storage; "
                + "this chat has not exported or sealed a separate evidence package.");
        out.println("Cleanup: this chat did not inventory or remove temporary artifacts; sandbox residue is unknown.");
    }

    private XssAutoScanService.Scan latestScan() {
        if (lastScan != null && lastScanProject != null && lastScanProject.equals(selectedProject)) {
            return scans.show(lastScanProject, lastScan);
        }
        if (selectedProject == null) {
            throw AppException.invalid("Choose a workspace before asking about its last scan.");
        }
        List<XssAutoScanService.Scan> history = scans.history(selectedProject);
        if (history.isEmpty()) return null;
        XssAutoScanService.Scan result = history.get(0);
        lastScan = result.id();
        lastScanProject = result.projectId();
        return result;
    }

    private void showLastPayloads() {
        XssAutoScanService.Scan result = latestScan();
        if (result == null) {
            out.println("This workspace has no automatic XSS scan results yet.");
            return;
        }
        List<XssAutoScanService.Attempt> witnesses = result.attempts().stream()
                .filter(XssAutoScanService.Attempt::executionObserved)
                .filter(attempt -> attempt.planId() != null && attempt.runId() != null)
                .toList();
        if (witnesses.isEmpty()) {
            out.println("No payload in the last scan produced a saved browser execution witness.");
            out.println("Reflection-only and incomplete attempts remain available with: show the last result");
            return;
        }

        out.println();
        out.println("Payloads that produced browser execution witnesses in XSS scan " + result.id() + ":");
        int shown = 0;
        boolean postShown = false;
        for (XssAutoScanService.Attempt attempt : witnesses) {
            if (shown == MAX_PAYLOAD_WITNESSES) break;
            TestingService.Plan plan;
            TestingService.Run run;
            try {
                plan = testing.show(result.projectId(), attempt.planId());
                run = testing.result(result.projectId(), attempt.runId());
            } catch (AppException missing) {
                out.println("  " + attemptLabel(attempt));
                out.println("    Its linked plan or run could not be loaded: " + compact(missing.getMessage(), 300));
                shown++;
                continue;
            }
            List<TestingService.ProbeOutcome> executed = run.outcomes().stream()
                    .filter(TestingService.ProbeOutcome::executed)
                    .filter(outcome -> !outcome.probeId().equals("baseline"))
                    .limit(2)
                    .toList();
            if (executed.isEmpty()) {
                out.println("  " + attemptLabel(attempt));
                out.println("    The run records an execution witness, but no active probe value can be reconstructed.");
                shown++;
                continue;
            }

            out.println("  " + attemptLabel(attempt));
            for (TestingService.ProbeOutcome outcome : executed) {
                TestingService.Probe probe = plan.probes().stream()
                        .filter(candidate -> candidate.id().equals(outcome.probeId()))
                        .findFirst().orElse(null);
                if (probe == null || outcome.marker() == null || !SAVED_MARKER.matcher(outcome.marker()).matches()
                        || !probe.payloadTemplate().contains(XssRecipeCompiler.NONCE)) {
                    out.println("    " + compact(outcome.title(), 200));
                    out.println("      Exact run value unavailable; the saved evidence is incomplete or from an older format.");
                    continue;
                }
                String payload = probe.payloadTemplate().replace(XssRecipeCompiler.NONCE, outcome.marker());
                out.println("    " + compact(outcome.title(), 200));
                out.println("      Payload sent (terminal-safe display):");
                out.println("      " + payloadForTerminal(payload));
                out.println("      Plan: " + plan.id() + "  Run: " + run.id());
            }
            postShown |= attempt.location().equals("POST_FORM");
            shown++;
        }
        if (witnesses.size() > shown) {
            out.println("  " + (witnesses.size() - shown)
                    + " more execution-witness inputs remain in the saved scan evidence.");
        }
        if (postShown) {
            out.println("For POST forms, this is the exact tested field value. Full form bodies, hidden live tokens,");
            out.println("and ephemeral session values are intentionally not retained.");
        }
        out.println("Open the scan in the browser interface for its encoded request, response, and DOM evidence.");
        out.println();
    }

    private static String attemptLabel(XssAutoScanService.Attempt attempt) {
        String input = attempt.parameter().isBlank() ? "whole fragment" : attempt.parameter();
        return route(attempt.url()) + " | " + safe(attempt.location()) + " " + safe(input)
                + (attempt.context().isBlank() ? "" : " | " + safe(attempt.context()));
    }

    private static String payloadForTerminal(String value) {
        StringBuilder escaped = new StringBuilder(Math.min(value.length(), MAX_PAYLOAD_DISPLAY));
        value.codePoints().forEach(codePoint -> {
            int type = Character.getType(codePoint);
            if (Character.isISOControl(codePoint) || type == Character.FORMAT
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR) {
                escaped.append("\\u{").append(Integer.toHexString(codePoint).toUpperCase()).append('}');
            } else {
                escaped.appendCodePoint(codePoint);
            }
        });
        if (escaped.length() <= MAX_PAYLOAD_DISPLAY) return escaped.toString();
        return escaped.substring(0, MAX_PAYLOAD_DISPLAY - 1)
                + "… [truncated here; full value remains in saved evidence]";
    }

    private void printScan(XssAutoScanService.Scan result) {
        out.println();
        out.println("XSS scan " + result.id() + " [" + safe(result.status()) + "]");
        out.println("Page: " + safe(result.pageUrl()));
        out.println("Inputs discovered: " + result.discoveredCount()
                + "  Tested: " + result.testedCount()
                + "  Omitted: " + result.omittedCandidates());
        int attemptCount = result.attempts() == null ? 0 : result.attempts().size();
        out.println("Candidate attempts: " + attemptCount
                + "  Reflections: " + result.reflectedCount()
                + "  Execution witnesses: " + result.executionObservedCount());
        if (result.executionObservedCount() > 0) {
            out.println("Lead: browser execution was observed for at least one bounded canary. Review the saved evidence before reporting a finding.");
        } else if (result.reflectedCount() > 0) {
            out.println("Lead: reflection was observed, but reflection alone is not proof of XSS.");
        } else {
            out.println("No execution witness was observed. That does not establish that the page is safe.");
        }
        if (attemptCount > 0) {
            out.println();
            out.println("Results by input:");
            // Show findings first, then coverage gaps, so a long crawl cannot bury either.
            List<XssAutoScanService.Attempt> ordered = result.attempts().stream()
                    .sorted(java.util.Comparator.comparingInt(ChatSession::attemptPriority)).toList();
            int shown = 0;
            for (XssAutoScanService.Attempt attempt : ordered) {
                if (shown++ == 40) break;
                printAttempt(attempt);
            }
            if (ordered.size() > 40) out.println("  " + (ordered.size() - 40)
                    + " more attempts are available in the saved scan evidence.");
            out.println("Inputs without an execution witness are not established safe.");
        }
        if (result.focusRunId() != null) out.println("Focused run: " + result.focusRunId());
        if (result.warnings() != null) {
            List<String> warnings = result.warnings().stream().filter(note -> note != null && !note.isBlank())
                    .distinct().toList();
            for (String warning : warnings.stream().limit(8).toList()) out.println("Note: " + safe(warning));
            if (warnings.size() > 8) out.println("Note: " + (warnings.size() - 8)
                    + " more coverage notes are available in the saved scan evidence.");
        }
        out.println();
    }

    private void printAttempt(XssAutoScanService.Attempt attempt) {
        String status = attempt.status();
        boolean gap = isCoverageGap(attempt);
        String label = attempt.executionObserved() ? "Execution observed"
                : gap ? (attempt.runId() == null ? "Untested" : "Incomplete")
                : attempt.reflected() ? "Reflection only" : "No witness observed";
        String input = attempt.parameter().isBlank() ? "whole fragment" : attempt.parameter();
        out.println("  " + label + ": " + route(attempt.url()) + " | " + safe(attempt.location())
                + " " + safe(input)
                + (attempt.context().isBlank() ? "" : " | " + safe(attempt.context()))
                + (gap ? " [" + safe(status) + "]" : ""));
        if (gap) {
            List<String> reasons = attempt.notes().stream()
                    .filter(note -> note != null && !note.isBlank() && !note.startsWith("Discovered on:"))
                    .distinct().limit(2).toList();
            for (String reason : reasons) out.println("    " + compact(reason, 360));
            if (reasons.isEmpty()) out.println("    This input did not complete its active checks; inspect its saved evidence.");
        }
    }

    private static int attemptPriority(XssAutoScanService.Attempt attempt) {
        return attempt.executionObserved() ? 0 : isCoverageGap(attempt) ? 1 : 2;
    }

    private static boolean isCoverageGap(XssAutoScanService.Attempt attempt) {
        return attempt.status().equals("UNSUPPORTED")
                || attempt.status().startsWith("SKIPPED") || attempt.status().contains("ERROR")
                || attempt.status().contains("BLOCKED") || attempt.status().contains("INCOMPLETE")
                || attempt.status().contains("INTERRUPTED");
    }

    private static String route(String value) {
        try {
            String path = URI.create(value).getRawPath();
            return compact(path == null || path.isBlank() ? "/" : path, 240);
        } catch (IllegalArgumentException malformed) {
            return compact(value, 240);
        }
    }

    private static String compact(String value, int max) {
        String printable = safe(value);
        return printable.length() <= max ? printable : printable.substring(0, max - 1) + "…";
    }

    private String readLine() {
        try {
            return input.readLine();
        } catch (IOException failure) {
            throw new AppException(AppException.Code.FAILED, "Conversation input could not be read.");
        }
    }

    private static UUID canonicalUuid(String value) {
        try {
            UUID id = UUID.fromString(value.strip());
            return id.toString().equalsIgnoreCase(value.strip()) ? id : null;
        } catch (IllegalArgumentException failure) {
            return null;
        }
    }

    private static String scopeWorkspaceName(String host) {
        String prefix = host.equals("127.0.0.1") || host.equalsIgnoreCase("localhost")
                ? "Local lab - " : "Scope - ";
        String name = prefix + host;
        return name.substring(0, Math.min(120, name.length()));
    }

    private void clearSessionForWorkspaceChange(UUID nextProject) {
        if (sessionProject != null && !sessionProject.equals(nextProject)) {
            session = EphemeralBrowserSession.empty();
            sessionProject = null;
            out.println("The previous private session was cleared because you changed workspaces.");
        }
    }

    private static String safe(String value) {
        if (value == null) return "";
        String printable = value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", " ");
        return printable.length() <= 4_000 ? printable : printable.substring(0, 3_999) + "…";
    }
}
