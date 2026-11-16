package ca.yorku.eecs3311.huntassist.testing.browser;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.testing.xss.XssContextClassifier;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.ServiceWorkerPolicy;
import com.microsoft.playwright.options.WaitUntilState;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.Range;
import org.jsoup.parser.Parser;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Executes one prepared bounded browser probe; never evaluates note-supplied scripts directly. */
@Service
public class BrowserProbeExecutor {
    public static final String PROOF_FUNCTION = "__huntassistProof";
    private static final int MAX_REQUESTS = 32;
    private static final int MAX_FORM_REQUESTS = 48;
    private static final int MAX_FORM_BODY_BYTES = 16 * 1024;
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    private static final int EXCERPT_CHARS = 64 * 1024;
    private static final int MAX_REFLECTION_FRAGMENTS = 16;
    private static final String DOM_EVIDENCE = """
            marker => {
              const text = document.documentElement ? document.documentElement.outerHTML : '';
              return {found: text.includes(marker), source: text.length <= 524288 ? text : '',
                      oversized: text.length > 524288};
            }
            """;
    private static final int NAVIGATION_TIMEOUT_MS = 8000;
    private static final int PROBE_TIMEOUT_MS = 9000;
    private static final int OBSERVATION_MS = 650;
    private static final Pattern NONCE = Pattern.compile("[A-Za-z0-9_-]{16,80}");
    private static final Pattern HEADER_NAME = Pattern.compile("[A-Za-z0-9!#$%&'*+.^_`|~-]{1,80}");
    private static final Set<String> FORBIDDEN_HEADERS = Set.of("host", "content-length", "connection",
            "transfer-encoding", "proxy-authorization", "proxy-connection", "origin", "referer",
            "upgrade", "trailer", "te", "keep-alive");
    private static final Set<String> FORM_RENDERING_TYPES = Set.of(
            "script", "stylesheet", "image", "font", "xhr", "fetch");

    public enum Outcome { EXECUTION_OBSERVED, REFLECTION_ONLY, NO_SIGNAL, BLOCKED, ERROR }

    public record ProbeResult(Outcome outcome, int httpStatus, boolean responseReflected, boolean domReflected,
                              boolean executionObserved, String responseExcerpt, String domExcerpt,
                              int requestCount, int blockedRequests, List<String> diagnostics) {
        public ProbeResult { diagnostics = List.copyOf(diagnostics); }
    }

    private final String executable;

    public BrowserProbeExecutor(@Value("${huntassist.browser.path:${HUNTASSIST_BROWSER:}}") String executable) {
        this.executable = executable == null ? "" : executable.strip();
    }

    public ProbeResult probe(URI finalUrl, String nonce, String payload, Map<String, String> headers,
                             Predicate<URI> allowed) {
        return probe(finalUrl, nonce, payload,
                EphemeralBrowserSession.fromHeaders(validatedHeaders(headers)), allowed);
    }

    public ProbeResult probe(URI finalUrl, String nonce, String payload,
                             EphemeralBrowserSession ephemeralSession, Predicate<URI> allowed) {
        requireUrl(finalUrl);
        if (allowed == null || !allowed.test(finalUrl)) throw AppException.refused("The test URL is outside the approved scope.");
        if (nonce == null || !NONCE.matcher(nonce).matches() || payload == null || payload.length() > 8192) {
            throw AppException.invalid("The browser probe requires a bounded payload and a unique marker.");
        }
        EphemeralBrowserSession session = ephemeralSession == null
                ? EphemeralBrowserSession.empty() : ephemeralSession;
        EphemeralBrowserSession[] evidenceSession = {session};
        boolean[] omitExcerpts = {false};
        Map<String, String> sessionHeaders = session.headers();
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger blocked = new AtomicInteger();
        AtomicInteger responseStatus = new AtomicInteger();
        AtomicBoolean mainRequested = new AtomicBoolean();
        AtomicBoolean proof = new AtomicBoolean();
        AtomicBoolean scriptError = new AtomicBoolean();
        AtomicBoolean csp = new AtomicBoolean();
        List<String> diagnostics = new ArrayList<>();
        boolean[] reflection = new boolean[2];
        String[] excerpts = {"", ""};
        boolean[] navigationFailed = {false};

        BrowserFailureDiagnostics failureContext = new BrowserFailureDiagnostics();
        try (Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")))) {
            BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions().setHeadless(true)
                    .setTimeout(15000).setArgs(List.of("--no-proxy-server", "--disable-background-networking",
                            "--disable-component-update", "--disable-sync", "--disable-extensions"));
            if (executable.isBlank()) launch.setChannel("chrome");
            else launch.setExecutablePath(Path.of(executable));
            Browser.NewContextOptions options = session.applyTo(new Browser.NewContextOptions()
                    .setAcceptDownloads(false).setServiceWorkers(ServiceWorkerPolicy.BLOCK)
                    .setIgnoreHTTPSErrors(false).setJavaScriptEnabled(true));
            failureContext.at(BrowserFailureDiagnostics.Stage.LAUNCH);
            Browser opened = playwright.chromium().launch(launch);
            failureContext.at(BrowserFailureDiagnostics.Stage.CONTEXT);
            try (Browser browser = opened;
                 BrowserContext context = browser.newContext(options)) {
                context.setDefaultTimeout(NAVIGATION_TIMEOUT_MS);
                context.setDefaultNavigationTimeout(NAVIGATION_TIMEOUT_MS);
                context.clearPermissions();
                context.setExtraHTTPHeaders(sessionHeaders);
                long probeDeadline = System.nanoTime() + PROBE_TIMEOUT_MS * 1_000_000L;
                // WebSockets never connect to a server. Service workers are disabled above.
                context.routeWebSocket("**/*", socket -> { blocked.incrementAndGet(); socket.close(); });
                failureContext.at(BrowserFailureDiagnostics.Stage.PAGE);
                Page page = context.newPage();
                failureContext.at(BrowserFailureDiagnostics.Stage.PROBE);
                context.onPage(popup -> {
                    if (popup != page) {
                        blocked.incrementAndGet();
                        popup.close();
                    }
                });
                page.onDialog(dialog -> dialog.dismiss());
                page.onDownload(download -> { blocked.incrementAndGet(); download.cancel(); });
                page.onPageError(error -> scriptError.set(true));
                context.exposeBinding(PROOF_FUNCTION, (source, arguments) -> {
                    if (source.page() == page && source.frame() == page.mainFrame()
                            && sameOrigin(finalUrl, safeUri(source.frame().url()))
                            && arguments.length == 1 && nonce.equals(arguments[0])) proof.set(true);
                    return null;
                });
                context.route("**/*", route -> {
                    var request = route.request();
                    URI uri = safeUri(request.url());
                    int count = requests.incrementAndGet();
                    boolean permitted = count <= MAX_REQUESTS && remainingMillis(probeDeadline) > 0
                            && uri != null && sameOrigin(finalUrl, uri)
                            && request.method().equals("GET");
                    if (permitted) {
                        try { permitted = allowed.test(uri); } catch (RuntimeException failure) { permitted = false; }
                    }
                    if (permitted && request.isNavigationRequest()) {
                        // No frames, popups, redirect chains or additional top-level navigations.
                        permitted = request.frame() == page.mainFrame() && mainRequested.compareAndSet(false, true)
                                && sameRequest(finalUrl, uri);
                    }
                    if (!permitted) {
                        blocked.incrementAndGet();
                        route.abort();
                    } else {
                        // Browser routing alone may not intercept later hops of a redirect chain.
                        // Fetch exactly this URL with redirects disabled, then give its response to the browser.
                        APIResponse fetched = null;
                        try {
                            fetched = route.fetch(new Route.FetchOptions().setMaxRedirects(0).setMaxRetries(0)
                                    .setTimeout(Math.max(1, Math.min(NAVIGATION_TIMEOUT_MS, remainingMillis(probeDeadline)))));
                            if (request.isNavigationRequest()) {
                                responseStatus.set(fetched.status());
                                csp.set(fetched.headers().containsKey("content-security-policy"));
                            }
                            if (fetched.status() >= 300 && fetched.status() < 400) {
                                blocked.incrementAndGet();
                                route.abort();
                            } else route.fulfill(new Route.FulfillOptions().setResponse(fetched));
                        } catch (PlaywrightException failure) {
                            navigationFailed[0] = true;
                            route.abort();
                        } finally { if (fetched != null) fetched.dispose(); }
                    }
                });
                page.onResponse(response -> {
                    if (response.request().isNavigationRequest() && response.request().frame() == page.mainFrame()) {
                        responseStatus.set(response.status());
                        csp.set(response.headerValue("content-security-policy") != null);
                    }
                });
                Response response = null;
                try {
                    response = page.navigate(finalUrl.toASCIIString(), new Page.NavigateOptions()
                            .setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
                    long deadline = Math.min(probeDeadline, System.nanoTime() + OBSERVATION_MS * 1_000_000L);
                    while (!proof.get() && System.nanoTime() < deadline && !Thread.currentThread().isInterrupted()) {
                        page.waitForTimeout(25);
                    }
                } catch (PlaywrightException failure) {
                    navigationFailed[0] = true;
                    diagnostics.add("The page did not finish its bounded navigation; this result is incomplete.");
                }
                if (Thread.currentThread().isInterrupted()) {
                    throw new AppException(AppException.Code.CANCELLED, "Browser testing was interrupted.");
                }
                try {
                    evidenceSession[0] = evidenceSession[0].withRedactionValues(
                            EphemeralBrowserSession.fromStorageState(context.storageState()).redactionValues());
                } catch (AppException unsafeToRedact) {
                    omitExcerpts[0] = true;
                    diagnostics.add("Evidence excerpts were omitted because live session values could not be redacted safely.");
                }
                if (response != null) {
                    String declared = response.headerValue("content-length");
                    long length = declaredLength(declared);
                    if (length >= 0 && length <= MAX_RESPONSE_BYTES) {
                        try {
                            String text = response.text();
                            reflection[0] = text.contains(nonce);
                            excerpts[0] = excerpt(text, nonce);
                        } catch (PlaywrightException failure) {
                            diagnostics.add("The response body could not be inspected.");
                        }
                    } else diagnostics.add("Response text omitted: its declared size is unknown or exceeds 512 KiB.");
                }
                try {
                    if (navigationFailed[0] || remainingMillis(probeDeadline) <= 0)
                        throw new PlaywrightException("The navigation budget was exhausted.");
                    // Bound the string in the browser before returning it to Java.
                    Object value = page.evaluate(DOM_EVIDENCE, nonce);
                    if (value instanceof Map<?, ?> values) {
                        reflection[1] = Boolean.TRUE.equals(values.get("found"));
                        excerpts[1] = excerpt(String.valueOf(values.getOrDefault("source", null)), nonce);
                        if (Boolean.TRUE.equals(values.get("oversized"))) diagnostics.add("DOM context omitted: rendered source exceeds 512 KiB.");
                    }
                } catch (PlaywrightException failure) {
                    diagnostics.add("The final DOM could not be inspected.");
                }
                failureContext.at(BrowserFailureDiagnostics.Stage.CLOSE);
            }
        } catch (AppException failure) {
            throw failure;
        } catch (PlaywrightException failure) {
            diagnostics.add(failureContext.message(failure));
            return result(Outcome.ERROR, responseStatus.get(), reflection, proof.get(), excerpts,
                    requests.get(), blocked.get(), diagnostics, evidenceSession[0]);
        }
        if (csp.get()) diagnostics.add("Content-Security-Policy was observed and respected; it was not disabled.");
        boolean accessDenied = responseStatus.get() == 401 || responseStatus.get() == 403;
        if (accessDenied) diagnostics.add("The page returned HTTP " + responseStatus.get()
                + ". Access was denied; verify the supplied session and page permissions before interpreting coverage.");
        if (scriptError.get()) diagnostics.add("The page reported a JavaScript error; inspect the context before interpreting a negative result.");
        if (blocked.get() > 0) diagnostics.add("Requests, frames, redirects, downloads or sockets outside the bounded test were blocked.");
        if (!session.isEmpty()) diagnostics.add("Session credentials are not stored. Raw and common HTML/URL-encoded echoes are removed from evidence; arbitrary transformations or partial echoes may not be recognized.");
        diagnostics.add("Observation window: 650 ms after DOM ready. Delayed or interaction-dependent execution may remain unobserved.");
        Outcome outcome = proof.get() ? Outcome.EXECUTION_OBSERVED
                : accessDenied || blocked.get() > 0 ? Outcome.BLOCKED
                : navigationFailed[0] ? Outcome.ERROR
                : reflection[0] || reflection[1] ? Outcome.REFLECTION_ONLY : Outcome.NO_SIGNAL;
        if (omitExcerpts[0]) excerpts = new String[] {"", ""};
        return result(outcome, responseStatus.get(), reflection, proof.get(), excerpts,
                requests.get(), blocked.get(), diagnostics, evidenceSession[0]);
    }

    /**
     * Reloads one previously discovered low-risk form and submits only its selected field. Hidden
     * CSRF values remain inside the live browser and neither they nor the request body are returned.
     */
    public ProbeResult probeForm(URI sourcePage, URI action, int formIndex, String fingerprint,
                                 String parameter, String nonce, String payload,
                                 EphemeralBrowserSession ephemeralSession,
                                 Predicate<URI> allowed) {
        return probeForm(sourcePage, action, formIndex, fingerprint, parameter, nonce, payload,
                false, ephemeralSession, allowed);
    }

    public ProbeResult probeForm(URI sourcePage, URI action, int formIndex, String fingerprint,
                                 String parameter, String nonce, String payload, boolean stored,
                                 EphemeralBrowserSession ephemeralSession,
                                 Predicate<URI> allowed) {
        requireUrl(sourcePage);
        requireUrl(action);
        if (allowed == null || !allowed.test(sourcePage) || !allowed.test(action)
                || !sameOrigin(sourcePage, action)) {
            throw AppException.refused("The POST form is outside the approved exact origin.");
        }
        if (formIndex < 0 || formIndex > 200 || parameter == null || parameter.isBlank()
                || parameter.length() > 120 || fingerprint == null
                || !fingerprint.matches("[0-9a-f]{64}")
                || !fingerprint.equals(BrowserPageInspector.formFingerprint(
                        sourcePage, action, formIndex, parameter, stored))) {
            throw AppException.conflict("The saved POST form identity is invalid. Discover the page again.");
        }
        if (nonce == null || !NONCE.matcher(nonce).matches() || payload == null || payload.length() > 8_192) {
            throw AppException.invalid("The browser probe requires a bounded payload and a unique marker.");
        }
        EphemeralBrowserSession session = ephemeralSession == null
                ? EphemeralBrowserSession.empty() : ephemeralSession;
        EphemeralBrowserSession[] evidenceSession = {session};
        boolean[] omitExcerpts = {false};
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger blocked = new AtomicInteger();
        AtomicInteger responseStatus = new AtomicInteger();
        AtomicBoolean firstNavigation = new AtomicBoolean();
        AtomicBoolean postSent = new AtomicBoolean();
        AtomicBoolean submissionEnabled = new AtomicBoolean();
        AtomicReference<String> expectedPostBody = new AtomicReference<>();
        AtomicBoolean postSucceeded = new AtomicBoolean();
        AtomicBoolean readbackEnabled = new AtomicBoolean();
        AtomicBoolean readbackRequested = new AtomicBoolean();
        AtomicBoolean readbackResponseOk = new AtomicBoolean();
        AtomicReference<URI> readbackUrl = new AtomicReference<>(sourcePage);
        AtomicBoolean proof = new AtomicBoolean();
        AtomicBoolean scriptError = new AtomicBoolean();
        AtomicBoolean csp = new AtomicBoolean();
        List<String> diagnostics = new ArrayList<>();
        boolean[] reflection = new boolean[2];
        String[] excerpts = {"", ""};
        boolean[] navigationFailed = {false};

        BrowserFailureDiagnostics failureContext = new BrowserFailureDiagnostics();
        try (Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")))) {
            BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions().setHeadless(true)
                    .setTimeout(15_000).setArgs(List.of("--no-proxy-server", "--disable-background-networking",
                            "--disable-component-update", "--disable-sync", "--disable-extensions"));
            if (executable.isBlank()) launch.setChannel("chrome");
            else launch.setExecutablePath(Path.of(executable));
            Browser.NewContextOptions options = session.applyTo(new Browser.NewContextOptions()
                    .setAcceptDownloads(false).setServiceWorkers(ServiceWorkerPolicy.BLOCK)
                    .setIgnoreHTTPSErrors(false).setJavaScriptEnabled(true));
            failureContext.at(BrowserFailureDiagnostics.Stage.LAUNCH);
            Browser opened = playwright.chromium().launch(launch);
            failureContext.at(BrowserFailureDiagnostics.Stage.CONTEXT);
            try (Browser browser = opened;
                 BrowserContext context = browser.newContext(options)) {
                context.setDefaultTimeout(NAVIGATION_TIMEOUT_MS);
                context.setDefaultNavigationTimeout(NAVIGATION_TIMEOUT_MS);
                context.clearPermissions();
                context.setExtraHTTPHeaders(session.headers());
                long deadline = System.nanoTime() + PROBE_TIMEOUT_MS * 1_000_000L;
                context.routeWebSocket("**/*", socket -> { blocked.incrementAndGet(); socket.close(); });
                failureContext.at(BrowserFailureDiagnostics.Stage.PAGE);
                Page page = context.newPage();
                failureContext.at(BrowserFailureDiagnostics.Stage.PROBE);
                context.onPage(popup -> {
                    if (popup != page) { blocked.incrementAndGet(); popup.close(); }
                });
                page.onDialog(dialog -> dialog.dismiss());
                page.onDownload(download -> { blocked.incrementAndGet(); download.cancel(); });
                page.onPageError(error -> scriptError.set(true));
                context.exposeBinding(PROOF_FUNCTION, (source, arguments) -> {
                    if (source.page() == page && source.frame() == page.mainFrame()
                            && sameOrigin(sourcePage, safeUri(source.frame().url()))
                            && (!stored || readbackResponseOk.get()
                                && sameRequest(readbackUrl.get(), safeUri(source.frame().url())))
                            && arguments.length == 1 && nonce.equals(arguments[0])) proof.set(true);
                    return null;
                });
                context.route("**/*", route -> {
                    var request = route.request();
                    URI uri = safeUri(request.url());
                    int count = requests.incrementAndGet();
                    boolean permitted = count <= MAX_FORM_REQUESTS && remainingMillis(deadline) > 0
                            && uri != null && sameOrigin(sourcePage, uri);
                    if (permitted) {
                        try { permitted = allowed.test(uri); }
                        catch (RuntimeException failure) { permitted = false; }
                    }
                    if (permitted && request.method().equals("GET")) {
                        if (request.isNavigationRequest()) {
                            permitted = request.frame() == page.mainFrame() && (
                                    sameRequest(sourcePage, uri) && firstNavigation.compareAndSet(false, true)
                                    || stored && readbackEnabled.get() && sameRequest(readbackUrl.get(), uri)
                                    && readbackRequested.compareAndSet(false, true));
                        } else {
                            permitted = FORM_RENDERING_TYPES.contains(request.resourceType())
                                    && !BrowserPageInspector.looksStateChanging(uri);
                        }
                    } else if (permitted && request.method().equals("POST")) {
                        permitted = submissionEnabled.get() && !readbackEnabled.get()
                                && request.isNavigationRequest() && request.frame() == page.mainFrame()
                                && sameRequest(action, uri)
                                && permittedFormPost(request, expectedPostBody.get())
                                && postSent.compareAndSet(false, true);
                    } else permitted = false;
                    if (!permitted) {
                        blocked.incrementAndGet();
                        route.abort();
                        return;
                    }
                    APIResponse fetched = null;
                    try {
                        fetched = route.fetch(new Route.FetchOptions().setMaxRedirects(0).setMaxRetries(0)
                                .setTimeout(Math.max(1, Math.min(NAVIGATION_TIMEOUT_MS, remainingMillis(deadline)))));
                        if (request.isNavigationRequest() && request.method().equals("POST")) {
                            responseStatus.set(fetched.status());
                            csp.set(fetched.headers().containsKey("content-security-policy"));
                        }
                        if (stored && request.isNavigationRequest() && request.method().equals("POST")) {
                            int status = fetched.status();
                            if (status == 302 || status == 303) {
                                URI destination = storedReadbackUrl(sourcePage, action,
                                        fetched.headers().get("location"), nonce, payload, allowed);
                                if (destination == null) {
                                    blocked.incrementAndGet();
                                    diagnostics.add("The POST redirect was refused; readback is restricted to the original source page.");
                                } else readbackUrl.set(destination);
                                postSucceeded.set(true);
                            } else if (status >= 200 && status < 300) postSucceeded.set(true);
                            else {
                                navigationFailed[0] = true;
                                if (status >= 300 && status < 400) blocked.incrementAndGet();
                                diagnostics.add("The stored-form submission returned HTTP " + status
                                        + "; no stored result was verified.");
                            }
                            // Do not execute or interpret the POST response as stored evidence.
                            // Its one validated redirect destination is visited explicitly below.
                            Map<String,String> inertHeaders = new LinkedHashMap<>(fetched.headers());
                            inertHeaders.keySet().removeIf(name -> Set.of("location", "refresh",
                                    "content-length", "content-encoding", "content-security-policy")
                                    .contains(name.toLowerCase(Locale.ROOT)));
                            inertHeaders.put("content-type", "text/html; charset=UTF-8");
                            inertHeaders.put("cache-control", "no-store");
                            route.fulfill(new Route.FulfillOptions().setResponse(fetched).setStatus(200)
                                    .setHeaders(inertHeaders).setBody("<!doctype html><title>Form submitted</title>"));
                            return;
                        }
                        if (stored && request.isNavigationRequest() && request.method().equals("GET")
                                && readbackRequested.get()) {
                            responseStatus.set(fetched.status());
                            readbackResponseOk.set(fetched.status() >= 200 && fetched.status() < 300);
                            csp.set(fetched.headers().containsKey("content-security-policy"));
                        }
                        if (fetched.status() >= 300 && fetched.status() < 400) {
                            blocked.incrementAndGet();
                            route.abort();
                        } else route.fulfill(new Route.FulfillOptions().setResponse(fetched));
                    } catch (PlaywrightException failure) {
                        navigationFailed[0] = true;
                        route.abort();
                    } finally { if (fetched != null) fetched.dispose(); }
                });

                page.navigate(sourcePage.toASCIIString(), new Page.NavigateOptions()
                        .setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
                if (remainingMillis(deadline) > OBSERVATION_MS) page.waitForTimeout(OBSERVATION_MS);
                Response response;
                try {
                    Object preflight = page.evaluate(formActionScript(false),
                            Map.of("index", formIndex, "action", action.toASCIIString(),
                                    "parameter", parameter, "stored", stored, "payload", payload));
                    if (!(preflight instanceof Map<?, ?> values)
                            || !(values.get("hiddenValues") instanceof List<?> hiddenValues)
                            || !(values.get("postBody") instanceof String body)
                            || body.length() > MAX_FORM_BODY_BYTES) {
                        throw new PlaywrightException("The prepared form body is unavailable or too large.");
                    }
                    evidenceSession[0] = evidenceSession[0].withRedactionValues(hiddenValues.stream()
                            .filter(String.class::isInstance).map(String.class::cast).toList());
                    expectedPostBody.set(body);
                    try {
                        evidenceSession[0] = evidenceSession[0].withRedactionValues(
                                EphemeralBrowserSession.fromStorageState(context.storageState()).redactionValues());
                    } catch (AppException unsafeToRedact) {
                        omitExcerpts[0] = true;
                        diagnostics.add("POST excerpts were omitted because live session values could not be redacted safely.");
                    }
                    submissionEnabled.set(true);
                    try {
                        response = page.waitForNavigation(new Page.WaitForNavigationOptions()
                                .setWaitUntil(WaitUntilState.DOMCONTENTLOADED), () -> page.evaluate(formActionScript(true),
                                        Map.of("index", formIndex, "action", action.toASCIIString(),
                                                "parameter", parameter, "stored", stored, "payload", payload)));
                    } finally {
                        submissionEnabled.set(false);
                        expectedPostBody.set(null);
                    }
                    if (stored) {
                        response = null;
                        if (!postSucceeded.get()) {
                            navigationFailed[0] = true;
                            diagnostics.add("Stored-XSS coverage is incomplete because the content submission did not succeed.");
                        } else if (storedReadbackUrl(sourcePage, sourcePage, readbackUrl.get().toASCIIString(),
                                nonce, payload, allowed) == null) {
                            blocked.incrementAndGet();
                            diagnostics.add("Stored-XSS coverage is incomplete because no safe payload-free readback URL was available.");
                        } else {
                            readbackEnabled.set(true);
                            proof.set(false);
                            response = page.navigate(readbackUrl.get().toASCIIString(), new Page.NavigateOptions()
                                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
                            if (!readbackResponseOk.get()) {
                                navigationFailed[0] = true;
                                diagnostics.add("Stored-XSS coverage is incomplete because the later GET did not return a successful page.");
                            }
                            diagnostics.add("Stored readback: GET " + readbackUrl.get().toASCIIString()
                                    + ". The payload was not included in this request; only execution on this later page counts.");
                        }
                    }
                    long proofDeadline = Math.min(deadline,
                            System.nanoTime() + OBSERVATION_MS * 1_000_000L);
                    while (!proof.get() && System.nanoTime() < proofDeadline
                            && !Thread.currentThread().isInterrupted()) page.waitForTimeout(25);
                    try {
                        evidenceSession[0] = evidenceSession[0].withRedactionValues(
                                EphemeralBrowserSession.fromStorageState(context.storageState()).redactionValues());
                    } catch (AppException unsafeToRedact) {
                        omitExcerpts[0] = true;
                        diagnostics.add("POST excerpts were omitted because updated session values could not be redacted safely.");
                    }
                } catch (PlaywrightException failure) {
                    navigationFailed[0] = true;
                    diagnostics.add(readbackEnabled.get()
                            ? "Stored-XSS coverage is incomplete because the later GET could not be inspected."
                            : "The discovered POST form changed or did not complete its one allowed submission.");
                    response = null;
                }
                if (Thread.currentThread().isInterrupted()) {
                    throw new AppException(AppException.Code.CANCELLED, "Browser testing was interrupted.");
                }
                if (response != null) {
                    String declared = response.headerValue("content-length");
                    long length = declaredLength(declared);
                    if (length >= 0 && length <= MAX_RESPONSE_BYTES) {
                        try {
                            String text = response.text();
                            reflection[0] = text.contains(nonce);
                            excerpts[0] = excerpt(text, nonce);
                        } catch (PlaywrightException failure) {
                            diagnostics.add("The POST response body could not be inspected.");
                        }
                    } else diagnostics.add("POST response text omitted: its declared size is unknown or exceeds 512 KiB.");
                }
                try {
                    if (stored && !readbackResponseOk.get()) throw new PlaywrightException("No successful readback");
                    Object value = page.evaluate(DOM_EVIDENCE, nonce);
                    if (value instanceof Map<?, ?> values) {
                        reflection[1] = Boolean.TRUE.equals(values.get("found"));
                        excerpts[1] = excerpt(String.valueOf(values.getOrDefault("source", null)), nonce);
                        if (Boolean.TRUE.equals(values.get("oversized"))) diagnostics.add("POST DOM context omitted: rendered source exceeds 512 KiB.");
                    }
                } catch (PlaywrightException failure) {
                    diagnostics.add("The final POST response DOM could not be inspected.");
                }
                failureContext.at(BrowserFailureDiagnostics.Stage.CLOSE);
            }
        } catch (AppException failure) {
            throw failure;
        } catch (PlaywrightException failure) {
            diagnostics.add(failureContext.message(failure));
            return result(Outcome.ERROR, responseStatus.get(), reflection, proof.get(), excerpts,
                    requests.get(), blocked.get(), diagnostics, evidenceSession[0]);
        }
        if (csp.get()) diagnostics.add("Content-Security-Policy was observed and respected; it was not disabled.");
        if (scriptError.get()) diagnostics.add("The POST response reported a JavaScript error.");
        if (blocked.get() > 0) diagnostics.add("Additional writes, redirects, frames, popups, sockets, or off-bound requests were blocked.");
        diagnostics.add("One URL-encoded POST was allowed. Its body and live hidden token values were not stored.");
        if (stored) diagnostics.add("Stored test: at most one content write and one later GET were allowed. Test content may persist on the target until removed or reset.");
        if (!session.isEmpty()) diagnostics.add("Session credentials were used ephemerally and redacted from saved excerpts where recognized.");
        Outcome outcome = proof.get() ? Outcome.EXECUTION_OBSERVED
                : blocked.get() > 0 ? Outcome.BLOCKED
                : navigationFailed[0] ? Outcome.ERROR
                : reflection[0] || reflection[1] ? Outcome.REFLECTION_ONLY : Outcome.NO_SIGNAL;
        if (omitExcerpts[0]) excerpts = new String[] {"", ""};
        return result(outcome, responseStatus.get(), reflection, proof.get(), excerpts,
                requests.get(), blocked.get(), diagnostics, evidenceSession[0]);
    }

    private static String formActionScript(boolean submit) {
        return "args => { const inspect = " + ClassicFormPolicy.INSPECT + ";"
                + "const form = Array.from(document.forms)[args.index]; if(!form) throw Error('form-missing');"
                + "const checked = inspect(form); if(!checked || checked.action !== args.action"
                + " || checked.parameter !== args.parameter || checked.stored !== args.stored) throw Error('form-changed');"
                + "const control = Array.from(form.elements).find(c=>!c.disabled && c.name===args.parameter);"
                + "if(!control) throw Error('control-missing');"
                + (submit
                    ? "control.value=args.payload; HTMLFormElement.prototype.submit.call(form);"
                    : "const previous=control.value; control.value=args.payload;"
                    + "const postBody=new URLSearchParams(new FormData(form)).toString(); control.value=previous;"
                    + "return {hiddenValues:checked.hiddenValues,postBody};")
                + "return {hiddenValues:checked.hiddenValues}; }";
    }

    static boolean permittedFormPost(Request request, String expectedBody) {
        if (request == null || expectedBody == null) return false;
        try {
            String contentType = request.headerValue("content-type");
            byte[] body = request.postDataBuffer();
            String mediaType = contentType == null ? ""
                    : contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
            return mediaType.equals("application/x-www-form-urlencoded")
                    && body != null && body.length <= MAX_FORM_BODY_BYTES
                    && expectedBody.equals(request.postData());
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static URI storedReadbackUrl(URI source, URI action, String location, String nonce,
                                         String payload, Predicate<URI> allowed) {
        if (location == null || location.isBlank() || location.length() > 8192) return null;
        try {
            URI target = action.resolve(location);
            requireUrl(target);
            if (!sameOrigin(source, target) || !allowed.test(target) || target.getRawFragment() != null
                    || BrowserPageInspector.looksStateChanging(target)) return null;
            // A newly generated redirect URL can carry an arbitrarily encoded payload. Only the
            // source URL known before payload generation establishes an independent stored read.
            if (!sameRequest(source, target)) return null;
            String decoded = target.toASCIIString();
            for (int index=0; index<4; index++) {
                if (decoded.contains(nonce) || decoded.contains(payload)) return null;
                String next = java.net.URLDecoder.decode(decoded, StandardCharsets.UTF_8);
                if (next.equals(decoded)) break;
                decoded = next;
            }
            if (decoded.contains(nonce) || decoded.contains(payload)) return null;
            return target;
        } catch (RuntimeException invalid) { return null; }
    }

    private static ProbeResult result(Outcome outcome, int status, boolean[] reflected, boolean proof,
                                      String[] excerpts, int requests, int blocked, List<String> diagnostics,
                                      EphemeralBrowserSession session) {
        return new ProbeResult(outcome, status, reflected[0], reflected[1], proof,
                redact(excerpts[0], session), redact(excerpts[1], session), requests, blocked, diagnostics);
    }

    /** Best-effort echo filtering, not a guarantee against arbitrary encoding or truncated secrets. */
    private static String redact(String value, EphemeralBrowserSession session) {
        String clean = value == null ? "" : value;
        Set<String> variants = new LinkedHashSet<>();
        for (String secret : session.redactionValues()) {
            variants.add(secret);
            String textHtml = secret.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            for (String html : List.of(textHtml, textHtml.replace("\"", "&quot;"))) {
                variants.add(html);
                variants.add(html.replace("'", "&#39;"));
                variants.add(html.replace("'", "&#x27;"));
                variants.add(html.replace("'", "&apos;"));
            }
            String encoded = URLEncoder.encode(secret, StandardCharsets.UTF_8);
            for (String urlEncoded : List.of(encoded, encoded.replace("+", "%20"))) {
                variants.add(urlEncoded);
                variants.add(Pattern.compile("%[0-9A-Fa-f]{2}").matcher(urlEncoded).replaceAll(m -> m.group().toLowerCase(Locale.ROOT)));
            }
        }
        if (!variants.isEmpty()) {
            // One pass keeps redaction placeholders from being rewritten by another secret.
            String alternatives = variants.stream().sorted(java.util.Comparator.comparingInt(String::length).reversed())
                    .map(Pattern::quote).collect(Collectors.joining("|"));
            clean = Pattern.compile(alternatives).matcher(clean).replaceAll("[session value removed]");
        }
        return clean.substring(0, Math.min(clean.length(), EXCERPT_CHARS));
    }

    private static Map<String, String> validatedHeaders(Map<String, String> headers) {
        if (headers == null) return Map.of();
        if (headers.size() > 16) throw AppException.invalid("Use at most 16 session headers.");
        Map<String, String> result = new LinkedHashMap<>();
        int total = 0;
        for (var entry : headers.entrySet()) {
            String key = entry.getKey(), value = entry.getValue();
            if (key == null || !HEADER_NAME.matcher(key).matches() || FORBIDDEN_HEADERS.contains(key.toLowerCase(Locale.ROOT))
                    || value == null || value.length() > 4096 || value.codePoints().anyMatch(Character::isISOControl)) {
                throw AppException.invalid("Session headers must be valid values without routing or connection overrides.");
            }
            total += key.length() + value.length();
            if (total > 12288) throw AppException.invalid("The session headers are too large.");
            result.put(key, value);
        }
        return Map.copyOf(result);
    }

    private static void requireUrl(URI uri) {
        if (uri == null || uri.toASCIIString().length() > 20000 || uri.getHost() == null || uri.getUserInfo() != null
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw AppException.invalid("Choose an absolute HTTP or HTTPS test URL without embedded credentials.");
        }
    }

    private static URI safeUri(String text) {
        try { return URI.create(text); } catch (IllegalArgumentException failure) { return null; }
    }

    private static boolean sameOrigin(URI first, URI second) {
        return second != null && first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost().equalsIgnoreCase(second.getHost()) && port(first) == port(second)
                && second.getUserInfo() == null;
    }

    private static int port(URI uri) { return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80; }

    private static boolean sameRequest(URI first, URI second) {
        return sameOrigin(first, second) && requestPath(first).equals(requestPath(second))
                && java.util.Objects.equals(first.getRawQuery(), second.getRawQuery());
    }

    private static String requestPath(URI uri) {
        String path = URI.create(uri.toASCIIString()).getRawPath();
        return path == null || path.isEmpty() ? "/" : path;
    }

    private static long declaredLength(String length) {
        try { return length == null ? -1 : Long.parseLong(length); } catch (NumberFormatException failure) { return -1; }
    }

    private static long remainingMillis(long deadline) {
        return Math.max(0, (deadline - System.nanoTime()) / 1_000_000L);
    }

    /** Keep multiple reflection sites, not just the first (often an encoded search input). */
    static String excerpt(String text, String marker) {
        if (text == null || marker == null || marker.isEmpty() || !text.contains(marker)) return "";
        List<int[]> ranges = new ArrayList<>();
        try {
            var document = Parser.htmlParser().setTrackPosition(true).parseInput(text, "");
            document.traverse((node, depth) -> {
                if (node instanceof Element element) {
                    for (var attribute : element.attributes()) {
                        Range value = element.attributes().sourceRange(attribute.getKey()).valueRange();
                        if (hasMarker(text, value, marker)) addRange(ranges, element.sourceRange(), 4);
                    }
                } else if (hasMarker(text, node.sourceRange(), marker)) {
                    Range start = node.sourceRange();
                    if (node.parent() instanceof Element parent && parent.sourceRange().isTracked()
                            && parent.endSourceRange().isTracked()) {
                        ranges.add(new int[] {parent.sourceRange().startPos(), parent.endSourceRange().endPos(), evidencePriority(node)});
                    } else addRange(ranges, start, evidencePriority(node));
                }
            });
        } catch (RuntimeException ignored) {
            // Unparseable evidence is retained with an explicit unknown-context marker below.
        }
        StringBuilder result = new StringBuilder();
        Set<String> retained = new LinkedHashSet<>();
        ranges.sort(java.util.Comparator.comparingInt(range -> range[2]));
        for (int[] range : ranges) {
            if (retained.size() >= MAX_REFLECTION_FRAGMENTS) break;
            if (range[0] < 0 || range[1] > text.length() || range[1] <= range[0]) continue;
            String fragment;
            int length = range[1] - range[0];
            if (length <= 16_384) fragment = text.substring(range[0], range[1]);
            else {
                int at = text.indexOf(marker, range[0]);
                int start = Math.max(range[0], at - 350);
                fragment = XssContextClassifier.TRUNCATED_CONTEXT_PREFIX
                        + text.substring(start, Math.min(range[1], at + marker.length() + 1250));
            }
            if (!retained.add(fragment)) continue;
            int separatorLength = result.isEmpty() ? 0 : XssContextClassifier.EXCERPT_SEPARATOR.length();
            if (result.length() + separatorLength + fragment.length() > EXCERPT_CHARS) break;
            if (!result.isEmpty()) result.append(XssContextClassifier.EXCERPT_SEPARATOR);
            result.append(fragment);
        }
        if (result.isEmpty()) {
            int at = text.indexOf(marker);
            return XssContextClassifier.TRUNCATED_CONTEXT_PREFIX + text.substring(Math.max(0, at - 350),
                    Math.min(text.length(), at + marker.length() + 1250));
        }
        return result.toString();
    }

    private static boolean hasMarker(String source, Range range, String marker) {
        return range.isTracked() && range.startPos() >= 0 && range.endPos() <= source.length()
                && range.endPos() >= range.startPos()
                && source.substring(range.startPos(), range.endPos()).contains(marker);
    }

    private static void addRange(List<int[]> ranges, Range range, int priority) {
        if (range.isTracked()) ranges.add(new int[] {range.startPos(), range.endPos(), priority});
    }

    private static int evidencePriority(Node node) {
        if (node instanceof org.jsoup.nodes.Comment) return 1;
        if (node.parent() instanceof Element parent) {
            return switch (parent.normalName()) {
                case "script" -> 0;
                case "style", "textarea", "title", "option" -> 1;
                default -> 2;
            };
        }
        return 2;
    }
}
