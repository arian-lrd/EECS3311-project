package ca.yorku.eecs3311.huntassist.presentation.web;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.evidence.EvidenceService;
import ca.yorku.eecs3311.huntassist.testing.TestingService;
import ca.yorku.eecs3311.huntassist.testing.CapturedRequestService;
import ca.yorku.eecs3311.huntassist.testing.XssAutoScanService;
import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import ca.yorku.eecs3311.huntassist.testing.browser.InteractiveLoginService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.io.IOException;

/** Both interfaces delegate planning, scope checks, execution and persistence to TestingService. */
@Controller
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class TestingController {
    private final ProjectService projects;
    private final EvidenceService evidence;
    private final TestingService testing;
    private final CapturedRequestService captures;
    private final XssAutoScanService scans;
    private final InteractiveLoginService login;
    private final EphemeralSessionRegistry sessions;

    TestingController(ProjectService projects, EvidenceService evidence, TestingService testing,
                      CapturedRequestService captures, XssAutoScanService scans,
                      InteractiveLoginService login, EphemeralSessionRegistry sessions) {
        this.projects = projects;
        this.evidence = evidence;
        this.testing = testing;
        this.captures = captures;
        this.scans = scans;
        this.login = login;
        this.sessions = sessions;
    }

    @ModelAttribute("csrfToken")
    String csrfToken(HttpServletRequest request) {
        return (String) request.getAttribute("csrfToken");
    }

    @GetMapping("/projects/{projectId}/testing")
    String show(@PathVariable UUID projectId,
                @RequestParam(required = false) UUID plan,
                @RequestParam(required = false) UUID run,
                @RequestParam(required = false) UUID endpoint,
                @RequestParam(required = false) UUID scan,
                Model model) {
        model.addAttribute("project", projects.require(projectId));
        model.addAttribute("view", "testing");
        model.addAttribute("testingModules", testing.modules());
        model.addAttribute("testingPlans", testing.plans(projectId));
        model.addAttribute("testingRuns", testing.history(projectId));
        model.addAttribute("testingScans", scans.history(projectId));
        model.addAttribute("testingEndpoints", evidence.inventory(projectId));
        model.addAttribute("testingEndpoint", endpoint);
        model.addAttribute("testingContexts", List.of("AUTO", "HTML_TEXT", "HTML_ATTRIBUTE_DOUBLE",
                "HTML_ATTRIBUTE_SINGLE", "HTML_ATTRIBUTE_UNQUOTED", "HTML_COMMENT", "SELECT_OPTION",
                "RCDATA_TEXTAREA", "RCDATA_TITLE", "RAWTEXT_STYLE", "SCRIPT_DATA", "JS_STRING_SINGLE",
                "JS_STRING_DOUBLE", "JS_TEMPLATE", "DOM_HTML"));
        if (run != null) {
            var result = testing.result(projectId, run);
            model.addAttribute("testingRun", result);
            model.addAttribute("testingPlan", testing.show(projectId, result.planId()));
        } else if (plan != null) {
            model.addAttribute("testingPlan", testing.show(projectId, plan));
        }
        if (scan != null) model.addAttribute("testingScan", scans.show(projectId, scan));
        return "workspace";
    }

    @PostMapping("/projects/{projectId}/testing/scans")
    String scan(@PathVariable UUID projectId,
                @RequestParam String url,
                @RequestParam(defaultValue = "") String cookie,
                @RequestParam(defaultValue = "") String authorization,
                HttpSession httpSession,
                RedirectAttributes redirect) {
        EphemeralBrowserSession session = sessions.get(httpSession.getId(), projectId)
                .withHeaders(sessionHeaders(cookie, authorization));
        var scan = session.hasCapturedBrowserState()
                ? scans.scan(projectId, url, session)
                : scans.scan(projectId, url, session.headers());
        redirect.addFlashAttribute("notice", "Automatic XSS scan finished. Review the discovered inputs and browser evidence below.");
        return "redirect:/projects/" + projectId + "/testing?scan=" + scan.id() + "#scan-result";
    }

    @PostMapping("/projects/{projectId}/testing/session/login")
    String login(@PathVariable UUID projectId, @RequestParam String loginUrl,
                 HttpSession httpSession, RedirectAttributes redirect) {
        EphemeralBrowserSession captured = login.capture(projectId, loginUrl);
        sessions.put(httpSession.getId(), projectId, captured);
        if (captured.isEmpty()) {
            throw AppException.invalid("No reusable in-scope cookie or site storage was captured. Sign in fully and try again.");
        }
        redirect.addFlashAttribute("notice", "Signed-in browser session captured in memory for this workspace.");
        return "redirect:/projects/" + projectId + "/testing";
    }

    @PostMapping("/projects/{projectId}/testing/session/clear")
    String clearLogin(@PathVariable UUID projectId, HttpSession httpSession,
                      RedirectAttributes redirect) {
        projects.require(projectId);
        sessions.clear(httpSession.getId(), projectId);
        redirect.addFlashAttribute("notice", "The captured signed-in session was cleared.");
        return "redirect:/projects/" + projectId + "/testing";
    }

    @PostMapping("/projects/{projectId}/testing/capture")
    String capture(@PathVariable UUID projectId, @RequestParam MultipartFile file, Model model) {
        String view = show(projectId, null, null, null, null, model);
        if (file.isEmpty()) throw AppException.invalid("Choose a Burp XML or HAR capture.");
        try (var input = file.getInputStream()) {
            model.addAttribute("capturedChoices", captures.list(projectId, input));
        } catch (IOException failure) {
            throw AppException.invalid("The capture could not be read.");
        }
        return view;
    }

    @PostMapping("/projects/{projectId}/testing/choose")
    String choose(@PathVariable UUID projectId, @RequestParam String url,
                  @RequestParam(defaultValue = "") String parameter, Model model) {
        if (url.length() > 8192 || parameter.length() > 120) throw AppException.invalid("Choose a shorter URL or parameter name.");
        String view = show(projectId, null, null, null, null, model);
        model.addAttribute("testingUrl", url);
        model.addAttribute("testingParameter", parameter);
        return view;
    }

    @PostMapping("/projects/{projectId}/testing/plans")
    String plan(@PathVariable UUID projectId,
                @RequestParam(defaultValue = "xss") String module,
                @RequestParam String url,
                @RequestParam(defaultValue = "") String parameter,
                @RequestParam(defaultValue = "QUERY") String location,
                @RequestParam(defaultValue = "AUTO") String contextHint,
                @RequestParam(required = false) UUID endpoint,
                RedirectAttributes redirect) {
        var plan = testing.plan(projectId, module, url, parameter, location, contextHint, endpoint);
        redirect.addFlashAttribute("notice", "Test plan saved. Review the selected methods and probes before running it.");
        return "redirect:/projects/" + projectId + "/testing?plan=" + plan.id() + "#test-plan";
    }

    @PostMapping("/projects/{projectId}/testing/plans/{planId}/run")
    String run(@PathVariable UUID projectId, @PathVariable UUID planId,
               @RequestParam(defaultValue = "") String cookie,
               @RequestParam(defaultValue = "") String authorization,
               HttpSession httpSession,
               RedirectAttributes redirect) {
        EphemeralBrowserSession session = sessions.get(httpSession.getId(), projectId)
                .withHeaders(sessionHeaders(cookie, authorization));
        var run = session.hasCapturedBrowserState()
                ? testing.run(projectId, planId, session)
                : testing.run(projectId, planId, session.headers());
        redirect.addFlashAttribute("notice", "Test run recorded. Review the browser evidence and any coverage limits below.");
        return "redirect:/projects/" + projectId + "/testing?run=" + run.id() + "#test-result";
    }

    private static Map<String,String> sessionHeaders(String cookie, String authorization) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (!cookie.isBlank()) headers.put("Cookie", cookie);
        if (!authorization.isBlank()) headers.put("Authorization", authorization);
        return Map.copyOf(headers);
    }

    @ExceptionHandler(AppException.class)
    String error(AppException exception, HttpServletResponse response, Model model) {
        response.setStatus(switch (exception.code()) {
            case INVALID -> 400;
            case NOT_FOUND -> 404;
            case REFUSED -> 403;
            case UNAVAILABLE -> 503;
            case CONFLICT, CANCELLED -> 409;
            case FAILED, INTERNAL -> 500;
        });
        model.addAttribute("problem", exception.getMessage());
        return "problem";
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    String invalidIdentifier(HttpServletResponse response, Model model) {
        response.setStatus(400);
        model.addAttribute("problem", "Choose a valid workspace, scan, plan, run, or endpoint identifier.");
        return "problem";
    }
}
