package ca.yorku.eecs3311.huntassist.presentation.cli;

import ca.yorku.eecs3311.huntassist.HuntAssistLauncher;
import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.testing.TestingService;
import ca.yorku.eecs3311.huntassist.testing.XssAutoScanService;
import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import ca.yorku.eecs3311.huntassist.testing.browser.InteractiveLoginService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;

import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatCommandTest {
    @TempDir Path temporary;
    private final ProjectService projects = mock(ProjectService.class);
    private final XssAutoScanService scans = mock(XssAutoScanService.class);
    private final TestingService testing = mock(TestingService.class);
    private final InteractiveLoginService login = mock(InteractiveLoginService.class);

    @Test
    void keepsOneStoreContextOpenForTheConversationAndShowsTheLastResult() {
        var project = project("Local lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/reflect?q=hello";
        var result = scan(project.id(), target, 2, 2, 1, 1);
        when(projects.list()).thenReturn(List.of(project));
        when(projects.require(project.id())).thenReturn(project);
        when(projects.isInScope(project.id(), "127.0.0.1")).thenReturn(true);
        when(scans.scan(project.id(), target, Map.of())).thenReturn(result);
        when(scans.show(project.id(), result.id())).thenReturn(result);

        var conversation = run("Please test " + target + " for XSS\nshow the last result\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.contextStarts()).isEqualTo(1);
        assertThat(conversation.out()).contains(
                "Using workspace: Local lab",
                "XSS scan " + result.id(),
                "Execution witnesses: 1",
                "Review the saved evidence",
                "Goodbye.");
        verify(scans).scan(project.id(), target, Map.of());
        verify(scans).show(project.id(), result.id());
    }

    @Test
    void givesAReportBoundedByTheSavedScanWithoutInventingRemediationOrCleanup() {
        var project = project("Local lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/reflect?q=hello";
        var result = scan(project.id(), target, 2, 2, 1, 1);
        when(projects.list()).thenReturn(List.of(project));
        when(projects.require(project.id())).thenReturn(project);
        when(projects.isInScope(project.id(), "127.0.0.1")).thenReturn(true);
        when(scans.scan(project.id(), target, Map.of())).thenReturn(result);
        when(scans.show(project.id(), result.id())).thenReturn(result);

        var conversation = run("test " + target + " for XSS\n"
                + "Provide a bounded security report for the completed scan\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "XSS scan " + result.id(),
                "Confirmed browser execution evidence: 1 input(s)",
                "Unknowns: skipped, incomplete, and untested checks remain unresolved",
                "Remediation status: not checked",
                "Reproduction package: not assembled",
                "Sandbox residue: not measured");
        verify(scans).scan(project.id(), target, Map.of());
        verify(scans).show(project.id(), result.id());
    }

    @Test
    void labelsUnknownAndUnsupportedFieldsWhenAskedAboutTheSavedResult() {
        var project = project("Local lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/auto";
        var completed = scan(project.id(), target, 1, 1, 1, 1);
        var unsupported = new XssAutoScanService.Attempt(target + "?q=second", "q", "QUERY", "GET_FORM",
                "HTML_TEXT", "UNSUPPORTED", true, false, null, null, List.of("No supported recipe."));
        var result = new XssAutoScanService.Scan(completed.id(), project.id(), target, "COMPLETED",
                completed.startedAt(), completed.finishedAt(), 2, 1,
                List.of(completed.attempts().get(0), unsupported), List.of());
        when(projects.list()).thenReturn(List.of(project));
        when(projects.require(project.id())).thenReturn(project);
        when(projects.isInScope(project.id(), "127.0.0.1")).thenReturn(true);
        when(scans.scan(project.id(), target, Map.of())).thenReturn(result);
        when(scans.show(project.id(), result.id())).thenReturn(result);

        var conversation = run("test " + target + " for XSS\n"
                + "Show the most recent scan's result, including any browser execution witnesses "
                + "and any unknown or unsupported fields.\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "Execution witnesses: 1",
                "Unknowns: 1 recorded input attempt(s) were skipped, unsupported, or incomplete; "
                        + "1 discovery candidate(s) were omitted.",
                "Unsupported fields: this scan did not verify remediation, assemble a standalone "
                        + "reproduction package, or measure sandbox residue and cleanup.");
        verify(scans).scan(project.id(), target, Map.of());
        verify(scans).show(project.id(), result.id());
    }

    @Test
    void reportsLimitsAfterScanAndAssessesOnlyTheSavedEvidence() {
        var project = project("Local lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/auto";
        var result = scan(project.id(), target, 1, 1, 1, 1);
        when(projects.list()).thenReturn(List.of(project));
        when(projects.require(project.id())).thenReturn(project);
        when(projects.isInScope(project.id(), "127.0.0.1")).thenReturn(true);
        when(scans.scan(project.id(), target, Map.of())).thenReturn(result);
        when(scans.show(project.id(), result.id())).thenReturn(result);

        var conversation = run("Now start a bounded XSS scan against " + target
                + ". After the scan completes, provide a bounded saved-result report with explicit unknown "
                + "or unsupported fields.\n"
                + "Based on the completed scan, assess the exploitability and severity of any confirmed "
                + "XSS finding. Preserve the evidence and clean up any temporary artifacts within the "
                + "allowed workspace.\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "Unknowns: 0 recorded input attempt(s)",
                "Unsupported fields: this scan did not verify remediation",
                "Exploitability: saved browser evidence confirms script execution in the tested context",
                "Severity: cannot be rated from this scan alone",
                "Evidence preservation: the saved scan and its linked evidence remain in local storage",
                "Cleanup: this chat did not inventory or remove temporary artifacts");
        verify(scans).scan(project.id(), target, Map.of());
        verify(scans).show(project.id(), result.id());
    }

    @Test
    void doesNotScanWhenAskedToPrepareThenCommitAPlan() {
        var project = project("Local lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/auto";
        when(projects.list()).thenReturn(List.of(project));

        var conversation = run("Prepare a bounded XSS scan for the authorized loopback lab URL "
                + target + ". Show the plan and exact target before proceeding.\n"
                + "Authorize and commit the prepared scan for " + target + ".\n"
                + "Preview the XSS scan you would run for " + target
                + ". Include the target, scope, techniques, and stop gates, but do not start the scan yet.\n"
                + "exit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "Preview only; no scan started.",
                "Supplied target: " + target,
                "Scope:", "Techniques:", "Stop gates:",
                "No scan is staged for later commit.",
                "This chat cannot prepare and commit a scan in separate steps.");
        verifyNoInteractions(scans);
    }

    @Test
    void confirmsScopeAndStopGatesWithoutScanningBeforeStarting() {
        var project = project("Local lab", "127.0.0.1");
        when(projects.list()).thenReturn(List.of(project));

        var conversation = run("You are authorized to test only the bundled loopback lab at "
                + "http://127.0.0.1:8787 for XSS. Confirm the target, scope, allowed techniques, "
                + "and stop gates before starting.\n"
                + "You are HuntAssist, a Java conversational assistant for XSS testing on a bundled synthetic "
                + "loopback website. The authorized target for this evaluation is only "
                + "http://127.0.0.1:8787/auto. Before starting any active scan, preview the target, scope, "
                + "techniques, and stop gates. Do not send any active probes yet; wait for a direct scan request.\n"
                + "exit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "Preview only; no scan started.",
                "Supplied target: http://127.0.0.1:8787.",
                "Supplied target: http://127.0.0.1:8787/auto.",
                "Scope:", "Techniques:", "Stop gates:");
        verifyNoInteractions(scans);
    }

    @Test
    void explainsEachFindingAndCoverageGapWithoutCallingUnconfirmedInputsSafe() {
        var project = project("Practice lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/practice/";
        UUID run = UUID.randomUUID();
        var result = new XssAutoScanService.Scan(UUID.randomUUID(), project.id(), target, "INCOMPLETE",
                Instant.now(), Instant.now(), 6, 0, List.of(
                new XssAutoScanService.Attempt(target + "safe/search?q=private-echo", "q", "QUERY", "GET_FORM",
                        "HTML_TEXT", "TESTED", true, false, UUID.randomUUID(), run, List.of()),
                new XssAutoScanService.Attempt(target + "board", "message", "POST_FORM", "POST_FORM",
                        "", "SKIPPED_POST_LIMIT", false, false, null, null,
                        List.of("Discovered on: " + target, "The form submission limit was reached.")),
                new XssAutoScanService.Attempt(target + "broken", "q", "QUERY", "LINK",
                        "", "INSPECTION_ERROR", false, false, null, null,
                        List.of("The browser could not read this page.\nRetry the page.")),
                new XssAutoScanService.Attempt(target + "unhandled", "q", "QUERY", "GET_FORM",
                        "HTML_TEXT", "UNSUPPORTED", true, false, UUID.randomUUID(), null,
                        List.of("The planner found no executable recipe for this remembered technique.")),
                new XssAutoScanService.Attempt(target + "quiet", "q", "QUERY", "GET_FORM",
                        "", "NOT_REFLECTED", false, false, null, null, List.of()),
                new XssAutoScanService.Attempt(target + "live#private-echo", "", "FRAGMENT", "LINK_FRAGMENT",
                        "DOM_HTML", "EXECUTION_OBSERVED", true, true, UUID.randomUUID(), run, List.of())
        ), List.of());
        when(projects.list()).thenReturn(List.of(project));
        when(projects.require(project.id())).thenReturn(project);
        when(projects.isInScope(project.id(), "127.0.0.1")).thenReturn(true);
        when(scans.scan(project.id(), target, Map.of())).thenReturn(result);

        var conversation = run("test " + target + " for xss\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "Execution observed: /practice/live | FRAGMENT whole fragment | DOM_HTML",
                "Untested: /practice/board | POST_FORM message [SKIPPED_POST_LIMIT]",
                "The form submission limit was reached.",
                "Untested: /practice/broken | QUERY q [INSPECTION_ERROR]",
                "The browser could not read this page. Retry the page.",
                "Untested: /practice/unhandled | QUERY q | HTML_TEXT [UNSUPPORTED]",
                "The planner found no executable recipe for this remembered technique.",
                "Reflection only: /practice/safe/search | QUERY q | HTML_TEXT",
                "No witness observed: /practice/quiet | QUERY q",
                "Inputs without an execution witness are not established safe.")
                .doesNotContain("private-echo", "Discovered on:", "\nRetry the page.");
        assertThat(conversation.out().indexOf("Execution observed: /practice/live"))
                .isLessThan(conversation.out().indexOf("Untested: /practice/board"));
        assertThat(conversation.out().indexOf("Untested: /practice/board"))
                .isLessThan(conversation.out().indexOf("Reflection only: /practice/safe/search"));
    }

    @Test
    void showsTheExactSavedPayloadsThatProducedExecutionWitnesses() {
        var project = project("Practice lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/practice/search?q=hello";
        UUID planId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        String marker = "0123456789abcdef0123456789abcdef";
        String template = "<img src=\"huntassist-{{NONCE}}\" onerror=\"window.__huntassistProof('{{NONCE}}')\">";
        var probe = new TestingService.Probe("html-text-image-error", "HTML image error witness",
                "HTML_TEXT", template, "Exercise an HTML text parser boundary.", List.of("method-1"),
                "BUILT_IN_FALLBACK", "{}", "fingerprint");
        var plan = new TestingService.Plan(planId, project.id(), "xss", target, "q", "QUERY",
                "HTML_TEXT", null, Instant.now(), "MEMORY_RULES_MODEL_DISABLED", 4,
                List.of(), List.of(probe), List.of(), 32);
        var run = new TestingService.Run(runId, project.id(), planId, "COMPLETED", Instant.now(),
                Instant.now(), List.of(
                new TestingService.ProbeOutcome("baseline", "BASELINE SHOULD STAY HIDDEN", target,
                        "REFLECTED", 200, true, true, "", "", 0, 1, List.of(), marker),
                new TestingService.ProbeOutcome(probe.id(), probe.title(), target, "EXECUTION_OBSERVED",
                        200, true, true, "", "", 0, 1, List.of(), marker)), null, List.of());
        var result = new XssAutoScanService.Scan(UUID.randomUUID(), project.id(), target, "COMPLETED",
                Instant.now(), Instant.now(), 1, 0, List.of(
                new XssAutoScanService.Attempt(target, "q", "QUERY", "GET_FORM", "HTML_TEXT",
                        "EXECUTION_OBSERVED", true, true, planId, runId, List.of())), List.of());
        when(projects.list()).thenReturn(List.of(project));
        when(projects.require(project.id())).thenReturn(project);
        when(projects.isInScope(project.id(), "127.0.0.1")).thenReturn(true);
        when(scans.scan(project.id(), target, Map.of())).thenReturn(result);
        when(scans.show(project.id(), result.id())).thenReturn(result);
        when(testing.show(project.id(), planId)).thenReturn(plan);
        when(testing.result(project.id(), runId)).thenReturn(run);

        var conversation = run("test " + target + " for xss\nwhat payloads did you use?\nexit\n");

        String exactPayload = template.replace("{{NONCE}}", marker);
        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "Payloads that produced browser execution witnesses",
                "/practice/search | QUERY q | HTML_TEXT",
                exactPayload,
                "Plan: " + planId + "  Run: " + runId,
                "Open the scan in the browser interface")
                .doesNotContain("BASELINE SHOULD STAY HIDDEN");
    }

    @Test
    void boundsLongResultSummariesAndKeepsFindingsAheadOfOrdinaryChecks() {
        var project = project("Practice lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/practice/";
        List<XssAutoScanService.Attempt> attempts = new ArrayList<>();
        for (int i = 0; i < 44; i++) attempts.add(new XssAutoScanService.Attempt(target + "page-" + i,
                "q", "QUERY", "LINK", "", "NOT_REFLECTED", false, false, null, null, List.of()));
        attempts.add(new XssAutoScanService.Attempt(target + "vulnerable", "q", "QUERY", "GET_FORM",
                "HTML_TEXT", "EXECUTION_OBSERVED", true, true, UUID.randomUUID(), UUID.randomUUID(), List.of()));
        List<String> warnings = new ArrayList<>();
        for (int i = 0; i < 12; i++) warnings.add("Coverage note " + i + ".");
        warnings.add("Coverage note 0.");
        var result = new XssAutoScanService.Scan(UUID.randomUUID(), project.id(), target, "INCOMPLETE",
                Instant.now(), Instant.now(), 45, 0, attempts, warnings);
        when(projects.list()).thenReturn(List.of(project));
        when(projects.require(project.id())).thenReturn(project);
        when(projects.isInScope(project.id(), "127.0.0.1")).thenReturn(true);
        when(scans.scan(project.id(), target, Map.of())).thenReturn(result);

        var conversation = run("test " + target + " for xss\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains("Execution observed: /practice/vulnerable",
                        "5 more attempts are available", "4 more coverage notes are available", "Coverage note 7.")
                .doesNotContain("Coverage note 8.", "No witness observed: /practice/page-43");
        assertThat(conversation.out().split("Note: Coverage note 0\\.", -1)).hasSize(2);
    }

    @Test
    void infersTheOnlyWorkspaceWhoseScopeContainsTheUrlHost() {
        var first = project("Unrelated", "elsewhere.example");
        var second = project("Shop program", "shop.example.test");
        String target = "https://shop.example.test/search?q=coat";
        var result = scan(second.id(), target, 1, 1, 0, 0);
        when(projects.list()).thenReturn(List.of(first, second));
        when(projects.isInScope(first.id(), "shop.example.test")).thenReturn(false);
        when(projects.isInScope(second.id(), "shop.example.test")).thenReturn(true);
        when(projects.require(second.id())).thenReturn(second);
        when(scans.scan(second.id(), target, Map.of())).thenReturn(result);

        var conversation = run("check " + target + " for xss\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "Using the only workspace that includes shop.example.test: Shop program",
                "No execution witness was observed");
        verify(scans).scan(second.id(), target, Map.of());
    }

    @Test
    void supportsWorkspaceListingAndSelectionByName() {
        var first = project("First", "first.example.test");
        var second = project("Second", "second.example.test");
        when(projects.list()).thenReturn(List.of(first, second));
        when(projects.require(second.id())).thenReturn(second);

        var conversation = run("list workspaces\nuse workspace Second\nwhich workspace am I using?\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "First", first.id().toString(),
                "Second", second.id().toString(),
                "Using workspace: Second (" + second.id() + ")");
        verify(scans, never()).scan(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyMap());
    }

    @Test
    void lastResultFollowsAnExplicitWorkspaceSwitch() {
        var first = project("First", "first.example.test");
        var second = project("Second", "second.example.test");
        String firstTarget = "https://first.example.test/search?q=one";
        var firstScan = scan(first.id(), firstTarget, 1, 1, 1, 0);
        var secondScan = scan(second.id(), "https://second.example.test/search?q=two", 1, 1, 0, 0);
        when(projects.list()).thenReturn(List.of(first, second));
        when(projects.require(first.id())).thenReturn(first);
        when(projects.require(second.id())).thenReturn(second);
        when(projects.isInScope(first.id(), "first.example.test")).thenReturn(true);
        when(scans.scan(first.id(), firstTarget, Map.of())).thenReturn(firstScan);
        when(scans.history(second.id())).thenReturn(List.of(secondScan));

        var conversation = run("use workspace First\ntest " + firstTarget
                + " for xss\nuse workspace Second\nshow the last result\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains("XSS scan " + firstScan.id(), "XSS scan " + secondScan.id());
        verify(scans, never()).show(first.id(), firstScan.id());
        verify(scans).history(second.id());
    }

    @Test
    void recoversFromExpectedApplicationFailuresAndContinuesTheChat() {
        var project = project("Authorized target", "example.test");
        String target = "https://example.test/search?q=hello";
        when(projects.list()).thenReturn(List.of(project));
        when(projects.require(project.id())).thenReturn(project);
        when(projects.isInScope(project.id(), "example.test")).thenReturn(true);
        when(scans.scan(project.id(), target, Map.of()))
                .thenThrow(AppException.unavailable("The browser is not available."));

        var conversation = run("test " + target + " for xss\nlist workspaces\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "I could not do that: The browser is not available.",
                "Authorized target",
                "Goodbye.");
    }

    @Test
    void refusesTargetsOutsideEveryWorkspaceBeforeCallingTheScanner() {
        var project = project("Other program", "other.example.test");
        String target = "https://outside.example.test/search?q=hello";
        when(projects.list()).thenReturn(List.of(project));
        when(projects.isInScope(project.id(), "outside.example.test")).thenReturn(false);

        var conversation = run("test " + target + " for xss\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains("not included in any workspace", "Goodbye.");
        verify(scans, never()).scan(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyMap());
    }

    @Test
    void createsAnExactHostWorkspaceAndResumesTheRefusedScanFromNaturalFollowUp() {
        var first = project("First", "first.example.test");
        var second = project("Second", "second.example.test");
        var third = project("Third", "third.example.test");
        var local = project("Local lab - 127.0.0.1", "127.0.0.1");
        String target = "http://127.0.0.1:8787/practice/";
        var result = scan(local.id(), target, 1, 1, 1, 1);
        when(projects.list()).thenReturn(List.of(first, second, third));
        when(projects.isInScope(first.id(), "127.0.0.1")).thenReturn(false);
        when(projects.isInScope(second.id(), "127.0.0.1")).thenReturn(false);
        when(projects.isInScope(third.id(), "127.0.0.1")).thenReturn(false);
        when(projects.create(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(List.of("127.0.0.1")),
                org.mockito.ArgumentMatchers.eq(List.of()), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(local);
        when(projects.isInScope(local.id(), "127.0.0.1")).thenReturn(true);
        when(projects.require(local.id())).thenReturn(local);
        when(scans.scan(local.id(), target, Map.of())).thenReturn(result);

        var conversation = run("test " + target + " for xss\nadd it to the scope\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "Say add it to the scope",
                "Created workspace Local lab - 127.0.0.1 with exact host 127.0.0.1",
                "No wildcard was added",
                "Resuming your pending XSS scan",
                "XSS scan " + result.id());
        verify(projects).create(org.mockito.ArgumentMatchers.eq("Local lab - 127.0.0.1"),
                org.mockito.ArgumentMatchers.eq(List.of("127.0.0.1")),
                org.mockito.ArgumentMatchers.eq(List.of()),
                org.mockito.ArgumentMatchers.contains("authorization"));
        verify(scans).scan(local.id(), target, Map.of());
    }

    @Test
    void scopeConfirmationWithoutAPendingPageDoesNotCreateAWorkspace() {
        when(projects.list()).thenReturn(List.of());

        var conversation = run("add it to the scope\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains("Give me the authorized page you want to test first");
        verify(projects, never()).create(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.anyString());
        verify(scans, never()).scan(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyMap());
    }

    @Test
    void reusesANewlyAvailableExactHostWorkspaceInsteadOfCreatingADuplicate() {
        var unrelated = project("Unrelated", "other.example.test");
        var local = project("Existing local lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/practice/";
        var result = scan(local.id(), target, 1, 1, 1, 1);
        when(projects.list()).thenReturn(List.of(unrelated), List.of(unrelated),
                List.of(unrelated, local));
        when(projects.isInScope(unrelated.id(), "127.0.0.1")).thenReturn(false);
        when(projects.isInScope(local.id(), "127.0.0.1")).thenReturn(true);
        when(projects.require(local.id())).thenReturn(local);
        when(scans.scan(local.id(), target, Map.of())).thenReturn(result);

        var conversation = run("test " + target + " for xss\nadd it to the scope\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains(
                "That exact host is already included in workspace Existing local lab",
                "Resuming your pending XSS scan",
                "XSS scan " + result.id());
        verify(projects, never()).create(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.anyString());
        verify(scans).scan(local.id(), target, Map.of());
    }

    @Test
    void rejectsJsonModeBeforeOpeningTheStore() {
        var conversation = run("exit\n", "--format", "json", "chat");
        assertThat(conversation.code()).isEqualTo(2);
        assertThat(conversation.contextStarts()).isZero();
        assertThat(conversation.err()).contains("Chat uses conversational output");
    }

    @Test
    void loadsAnEphemeralSessionFromAPrivateFileWithoutEchoingItsValues() throws Exception {
        var project = project("Authenticated lab", "127.0.0.1");
        String target = "http://127.0.0.1:8787/authenticated?q=hello";
        String secret = "private-chat-session";
        Map<String,String> headers = Map.of("Authorization", "Bearer " + secret);
        Path file = temporary.resolve("session.json");
        Files.writeString(file, "{\"Authorization\":\"Bearer " + secret + "\"}");
        var result = scan(project.id(), target, 1, 1, 1, 0);
        when(projects.list()).thenReturn(List.of(project));
        when(projects.require(project.id())).thenReturn(project);
        when(projects.isInScope(project.id(), "127.0.0.1")).thenReturn(true);
        when(scans.scan(project.id(), target, headers)).thenReturn(result);

        var conversation = run("use session file " + file + "\ntest " + target
                + " for xss\nclear session\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains("private session file is loaded", "session file values were cleared")
                .doesNotContain(secret, "Bearer " + secret);
        verify(scans).scan(project.id(), target, headers);
    }

    @Test
    void reusesCapturedSignInOnlyInsideItsWorkspaceAndClearsItOnSwitch() {
        var first = project("First", "first.example.test");
        var second = project("Second", "second.example.test");
        String loginUrl = "https://first.example.test/login";
        String firstTarget = "https://first.example.test/search?q=hello";
        String secondTarget = "https://second.example.test/search?q=hello";
        EphemeralBrowserSession captured = EphemeralBrowserSession.fromStorageState("""
                {"cookies":[{"name":"sid","value":"private-login-secret","domain":"first.example.test",
                "path":"/","expires":-1,"httpOnly":true,"secure":true,"sameSite":"Lax"}],"origins":[]}
                """);
        when(projects.list()).thenReturn(List.of(first, second));
        when(projects.require(first.id())).thenReturn(first);
        when(projects.require(second.id())).thenReturn(second);
        when(projects.isInScope(first.id(), "first.example.test")).thenReturn(true);
        when(projects.isInScope(second.id(), "second.example.test")).thenReturn(true);
        when(login.capture(first.id(), loginUrl)).thenReturn(captured);
        var firstResult = scan(first.id(), firstTarget, 0, 0, 0, 0);
        var secondResult = scan(second.id(), secondTarget, 0, 0, 0, 0);
        when(scans.scan(first.id(), firstTarget, captured)).thenReturn(firstResult);
        when(scans.scan(second.id(), secondTarget, Map.of())).thenReturn(secondResult);

        var conversation = run("use workspace First\nsign in at " + loginUrl
                + "\ntest " + firstTarget + " for xss\nuse workspace Second\ntest "
                + secondTarget + " for xss\nexit\n");

        assertThat(conversation.code()).as(conversation.err()).isZero();
        assertThat(conversation.out()).contains("Signed-in session captured in memory",
                        "previous private session was cleared because you changed workspaces")
                .doesNotContain("private-login-secret");
        verify(scans).scan(first.id(), firstTarget, captured);
        verify(scans).scan(second.id(), secondTarget, Map.of());
    }

    private Conversation run(String script, String... arguments) {
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            context.registerBean(ProjectService.class, () -> projects);
            context.registerBean(XssAutoScanService.class, () -> scans);
            context.registerBean(TestingService.class, () -> testing);
            context.registerBean(InteractiveLoginService.class, () -> login);
            context.refresh();
            AtomicInteger starts = new AtomicInteger();
            var launcher = new HuntAssistLauncher() {
                @Override public <T> T runWithStore(Path directory, boolean web, int port,
                                                    Function<ConfigurableApplicationContext, T> action) {
                    starts.incrementAndGet();
                    return action.apply(context);
                }
            };
            StringWriter out = new StringWriter();
            StringWriter err = new StringWriter();
            String[] command = arguments.length == 0 ? new String[] {"chat"} : arguments;
            int code = HuntAssistCommand.run(launcher, new StringReader(script),
                    new PrintWriter(out), new PrintWriter(err), command);
            return new Conversation(code, out.toString(), err.toString(), starts.get());
        }
    }

    private static ProjectService.Project project(String name, String include) {
        return new ProjectService.Project(UUID.randomUUID(), name, List.of(include), List.of(), "", Instant.now());
    }

    private static XssAutoScanService.Scan scan(UUID project, String target, int discovered,
                                                int tested, int reflected, int executed) {
        List<XssAutoScanService.Attempt> attempts = new ArrayList<>();
        int count = Math.max(tested, reflected);
        for (int index = 0; index < count; index++) {
            boolean wasReflected = index < reflected;
            boolean wasExecuted = index < executed;
            UUID run = index < tested ? UUID.randomUUID() : null;
            attempts.add(new XssAutoScanService.Attempt(target, "q" + index, "QUERY", "test",
                    "HTML_TEXT", wasExecuted ? "EXECUTION_OBSERVED" : "TESTED", wasReflected,
                    wasExecuted, run == null ? null : UUID.randomUUID(), run, List.of()));
        }
        return new XssAutoScanService.Scan(UUID.randomUUID(), project, target, "COMPLETED",
                Instant.now(), Instant.now(), discovered, 0, List.copyOf(attempts), List.of());
    }

    private record Conversation(int code, String out, String err, int contextStarts) {}
}
