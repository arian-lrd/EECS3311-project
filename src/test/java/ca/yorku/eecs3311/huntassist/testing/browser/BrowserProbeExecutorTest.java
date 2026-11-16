package ca.yorku.eecs3311.huntassist.testing.browser;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.testing.lab.XssLab;
import ca.yorku.eecs3311.huntassist.testing.xss.XssRecipeCompiler;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe;
import ca.yorku.eecs3311.huntassist.testing.xss.XssContextClassifier;
import com.microsoft.playwright.Request;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BrowserProbeExecutorTest {
    private final BrowserProbeExecutor browser = new BrowserProbeExecutor(System.getenv("HUNTASSIST_BROWSER"));

    @Test
    void evidenceRetainsDistantReflectionSitesWithTheirFullParserContext() {
        String marker = nonce();
        String text = "<input value='" + marker + "'><div>" + "ordinary-content ".repeat(700)
                + "</div><script>/*" + "p".repeat(3000) + "*/const text='" + marker + "';</script>"
                + "<textarea>" + marker + "</textarea>";
        String evidence = BrowserProbeExecutor.excerpt(text, marker);
        assertThat(evidence).contains("<input value='" + marker, "<script>", "const text='" + marker,
                "<textarea>" + marker);
        assertThat(evidence).hasSizeLessThan(64 * 1024 + 1);
        assertThat(new XssContextClassifier().classify(marker, evidence, "", true, false))
                .containsExactly("JS_STRING_SINGLE", "RCDATA_TEXTAREA", "HTML_ATTRIBUTE_SINGLE");
    }

    @Test
    void evidenceBudgetPrioritizesALaterSpecificSinkOverManyRepeatedGenericInputs() {
        String marker = nonce();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 100; i++) text.append("<input data-index='").append(i).append("' value='")
                .append(marker).append("'>");
        text.append("<script>let message='").append(marker).append("';</script>");
        String evidence = BrowserProbeExecutor.excerpt(text.toString(), marker);
        assertThat(evidence).contains("<script>let message='" + marker);
        assertThat(evidence).hasSizeLessThan(64 * 1024 + 1);
        assertThat(new XssContextClassifier().classify(marker, evidence, "", true, false))
                .contains("JS_STRING_SINGLE");
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void responseAndRenderedDomBothRetainTheLaterScriptReflection() throws Exception {
        String marker = nonce();
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/test", exchange -> html(exchange,
                "<input value='" + marker + "'><p>" + "padding ".repeat(700)
                        + "</p><script>const text='" + marker + "';</script>"));
        target.start();
        try {
            var result = browser.probe(URI.create("http://127.0.0.1:" + target.getAddress().getPort() + "/test"),
                    marker, marker, Map.of(), uri -> true);
            assertThat(result.responseExcerpt()).contains("<script>const text='" + marker);
            assertThat(result.domExcerpt()).contains("<script>const text='" + marker);
            assertThat(new XssContextClassifier().classify(marker, result.responseExcerpt(), result.domExcerpt(),
                    result.responseReflected(), result.domReflected()))
                    .startsWith("JS_STRING_SINGLE");
        } finally { target.stop(0); }
    }

    @Test
    void rejectsUnsafeInputsBeforeLaunchingABrowser() {
        assertThatThrownBy(() -> browser.probe(URI.create("file:///tmp/source"), nonce(), "x", Map.of(), uri -> true))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> browser.probe(URI.create("http://127.0.0.1:9999/"), nonce(), "x", Map.of(), uri -> false))
                .isInstanceOf(AppException.class).hasMessageContaining("scope");
        assertThatThrownBy(() -> browser.probe(URI.create("http://127.0.0.1:9999/"), nonce(), "x",
                Map.of("Host", "different.test"), uri -> true)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> browser.probe(URI.create("http://127.0.0.1:9999/"), nonce(), "x",
                Map.of("Cookie", "session=a\r\nInjected: yes"), uri -> true)).isInstanceOf(AppException.class);
    }

    @Test
    void permitsOnlyThePreparedUrlEncodedFormBody() {
        Request request = mock(Request.class);
        when(request.headerValue("content-type"))
                .thenReturn("application/x-www-form-urlencoded; charset=UTF-8");
        when(request.postData()).thenReturn("csrf=fresh-token&message=expected-canary");
        when(request.postDataBuffer()).thenReturn(
                "csrf=fresh-token&message=expected-canary".getBytes(StandardCharsets.UTF_8));

        assertThat(BrowserProbeExecutor.permittedFormPost(request,
                "csrf=fresh-token&message=expected-canary")).isTrue();
        assertThat(BrowserProbeExecutor.permittedFormPost(request,
                "csrf=fresh-token&message=different-canary")).isFalse();

        when(request.headerValue("content-type")).thenReturn("application/json");
        assertThat(BrowserProbeExecutor.permittedFormPost(request,
                "csrf=fresh-token&message=expected-canary")).isFalse();
        when(request.headerValue("content-type")).thenReturn("application/x-www-form-urlencoded-evil");
        assertThat(BrowserProbeExecutor.permittedFormPost(request,
                "csrf=fresh-token&message=expected-canary")).isFalse();
        when(request.headerValue("content-type")).thenReturn("application/x-www-form-urlencoded");
        when(request.postDataBuffer()).thenReturn(new byte[16 * 1024 + 1]);
        assertThat(BrowserProbeExecutor.permittedFormPost(request,
                "csrf=fresh-token&message=expected-canary")).isFalse();
        assertThat(BrowserProbeExecutor.permittedFormPost(request, null)).isFalse();
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void distinguishesRealExecutionFromEscapedAndCspProtectedReflections() throws Exception {
        try (XssLab lab = new XssLab(0)) {
            String marker = nonce(), payload = svg(marker);
            var vulnerable = probe(lab, "/reflect", marker, payload);
            assertThat(vulnerable.outcome()).describedAs(vulnerable.diagnostics().toString())
                    .isEqualTo(BrowserProbeExecutor.Outcome.EXECUTION_OBSERVED);
            assertThat(vulnerable.executionObserved()).isTrue();
            assertThat(vulnerable.responseReflected()).isTrue();
            assertThat(vulnerable.responseExcerpt()).contains(marker);
            var escaped = probe(lab, "/escaped", marker, payload);
            assertThat(escaped.outcome()).isEqualTo(BrowserProbeExecutor.Outcome.REFLECTION_ONLY);
            assertThat(escaped.executionObserved()).isFalse();
            var csp = probe(lab, "/csp", marker, payload);
            assertThat(csp.outcome()).isEqualTo(BrowserProbeExecutor.Outcome.REFLECTION_ONLY);
            assertThat(csp.executionObserved()).isFalse();
            assertThat(csp.diagnostics()).anyMatch(value -> value.contains("Content-Security-Policy"));
            var absent = probe(lab, "/no-reflection", marker, payload);
            assertThat(absent.outcome()).isEqualTo(BrowserProbeExecutor.Outcome.NO_SIGNAL);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void confirmsDomFragmentAndAttributeAndScriptContexts() throws Exception {
        try (XssLab lab = new XssLab(0)) {
            String marker = nonce();
            URI dom = URI.create(lab.baseUri() + "/dom#" + encoded(svg(marker)));
            var result = browser.probe(dom, marker, svg(marker), Map.of(), uri -> true);
            assertThat(result.outcome()).describedAs(result.diagnostics().toString())
                    .isEqualTo(BrowserProbeExecutor.Outcome.EXECUTION_OBSERVED);
            assertThat(result.responseReflected()).isFalse();
            assertThat(result.domReflected()).isTrue();
            assertThat(probe(lab, "/attribute", marker, "\">" + svg(marker)).executionObserved()).isTrue();
            assertThat(probe(lab, "/script", marker, "';window.__huntassistProof('" + marker + "');//").executionObserved()).isTrue();
            assertThat(probe(lab, "/template", marker, "${window.__huntassistProof('" + marker + "')}").executionObserved()).isTrue();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void confirmsRecipeDrivenParserBoundaryContextsBeyondTheOriginalCatalogue() throws Exception {
        try (XssLab lab = new XssLab(0)) {
            String marker = nonce();
            String witness = svg(marker);
            var selectRecipe = new XssTechniqueRecipe("select-svg", "Select SVG", XssTechniqueRecipe.TargetContext.SELECT_OPTION,
                    XssTechniqueRecipe.Boundary.CLOSE_SELECT, XssTechniqueRecipe.Carrier.SVG_ONLOAD,
                    XssTechniqueRecipe.Syntax.SLASH, XssTechniqueRecipe.Encoding.STANDARD,
                    XssTechniqueRecipe.InputLocation.QUERY, List.of("payload-note"), "Cited select boundary.");
            String selectPayload = new XssRecipeCompiler().compile(selectRecipe, "SELECT_OPTION", "QUERY", Set.of("payload-note"))
                    .payloadTemplate().replace(XssRecipeCompiler.NONCE, marker);
            assertExecution("model recipe select/option close", probe(lab, "/select", marker, selectPayload));
            assertExecution("textarea close", probe(lab, "/textarea", marker,
                    "</textarea>" + witness));
            assertExecution("HTML comment close", probe(lab, "/comment", marker,
                    "-->" + witness + "<!--"));
            assertExecution("style close", probe(lab, "/style", marker,
                    "</style>" + witness));
            assertExecution("script-data close", probe(lab, "/script-data", marker,
                    "</script>" + witness));
            assertExecution("double-quoted JavaScript string", probe(lab, "/script-double", marker,
                    "\";window.__huntassistProof('" + marker + "');//"));

            // The same boundary strings remain text when output encoding is applied, and CSP still
            // blocks a direct HTML carrier. These controls protect against reflection-only false positives.
            var encodedControl = probe(lab, "/escaped", marker, "</textarea>" + witness);
            assertThat(encodedControl.executionObserved()).isFalse();
            assertThat(encodedControl.outcome()).isEqualTo(BrowserProbeExecutor.Outcome.REFLECTION_ONLY);
            var cspControl = probe(lab, "/csp", marker, witness);
            assertThat(cspControl.executionObserved()).isFalse();
            assertThat(cspControl.outcome()).isEqualTo(BrowserProbeExecutor.Outcome.REFLECTION_ONLY);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void blocksRedirectsAndCrossOriginResourcesBeforeTheyReachAnotherServer() throws Exception {
        AtomicInteger unexpected = new AtomicInteger();
        HttpServer outside = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        outside.createContext("/", exchange -> { unexpected.incrementAndGet(); exchange.sendResponseHeaders(204, -1); exchange.close(); });
        outside.start();
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String foreign = "http://127.0.0.1:" + outside.getAddress().getPort() + "/private";
        target.createContext("/redirect", exchange -> { exchange.getResponseHeaders().set("Location", foreign); exchange.sendResponseHeaders(302, -1); exchange.close(); });
        target.createContext("/resources", exchange -> html(exchange, "<img src=\"" + foreign + "\">"));
        target.start();
        try {
            String base = "http://127.0.0.1:" + target.getAddress().getPort();
            var redirect = browser.probe(URI.create(base + "/redirect"), nonce(), "marker", Map.of(), uri -> true);
            assertThat(redirect.outcome()).describedAs("%s; outside receiver saw %d requests", redirect.diagnostics(), unexpected.get())
                    .isEqualTo(BrowserProbeExecutor.Outcome.BLOCKED);
            var resource = browser.probe(URI.create(base + "/resources"), nonce(), "marker", Map.of("Authorization", "Bearer private-test-value"), uri -> true);
            assertThat(resource.blockedRequests()).isPositive();
            assertThat(unexpected).hasValue(0);
        } finally { target.stop(0); outside.stop(0); }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void blocksPagePostAndWebsocketAndFrameRequestsAndDoesNotTreatConsoleTextAsProof() throws Exception {
        AtomicInteger changed = new AtomicInteger();
        String marker = nonce();
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/change", exchange -> { changed.incrementAndGet(); exchange.sendResponseHeaders(204, -1); exchange.close(); });
        target.createContext("/ws", exchange -> { changed.incrementAndGet(); exchange.sendResponseHeaders(400, -1); exchange.close(); });
        target.createContext("/test", exchange -> html(exchange, """
                <iframe src="/change"></iframe><script>
                fetch('/change',{method:'POST',body:'synthetic'});
                new WebSocket('ws://'+location.host+'/ws');
                console.log('HUNTASSIST_XSS:%s');
                </script>
                """.formatted(marker)));
        target.start();
        try {
            var result = browser.probe(URI.create("http://127.0.0.1:" + target.getAddress().getPort() + "/test"), marker,
                    "marker", Map.of(), uri -> true);
            assertThat(result.executionObserved()).isFalse();
            assertThat(result.blockedRequests()).isGreaterThanOrEqualTo(3);
            assertThat(changed).hasValue(0);
        } finally { target.stop(0); }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void reportsMissingAuthenticationAsBlockedAndTestsWithAnEphemeralSession() throws Exception {
        try (XssLab lab = new XssLab(0)) {
            String marker = nonce(), payload = svg(marker);
            URI target = URI.create(lab.baseUri() + "/authenticated?q=" + encoded(payload));
            var unauthenticated = browser.probe(target, marker, payload, Map.of(), uri -> true);
            assertThat(unauthenticated.httpStatus()).isEqualTo(401);
            assertThat(unauthenticated.outcome()).isEqualTo(BrowserProbeExecutor.Outcome.BLOCKED);
            assertThat(unauthenticated.executionObserved()).isFalse();
            assertThat(unauthenticated.diagnostics()).anyMatch(message -> message.contains("Access was denied"));

            var authenticated = browser.probe(target, marker, payload,
                    Map.of("Authorization", "Bearer synthetic-lab-session"), uri -> true);
            assertThat(authenticated.httpStatus()).isEqualTo(200);
            assertThat(authenticated.outcome()).describedAs(authenticated.diagnostics().toString())
                    .isEqualTo(BrowserProbeExecutor.Outcome.EXECUTION_OBSERVED);
            assertThat(authenticated.executionObserved()).isTrue();
            assertThat(authenticated.responseExcerpt() + authenticated.domExcerpt()).doesNotContain("synthetic-lab-session");
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void keepsSessionHeadersEphemeralAndRedactsEchoedSecretsFromEvidence() throws Exception {
        String marker = nonce();
        String secret = "private-synthetic&a<b>c\"d'e", htmlSecret = "private-synthetic&amp;a&lt;b&gt;c&quot;d&#39;e";
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/test", exchange -> html(exchange, marker + " "
                + exchange.getRequestHeaders().getFirst("Authorization") + " <pre>" + htmlSecret + "</pre><pre>"
                + encoded(secret) + "</pre><pre>" + encoded(secret).replace("%3C", "%3c").replace("%3E", "%3e") + "</pre>"));
        target.start();
        try {
            URI uri = URI.create("http://127.0.0.1:" + target.getAddress().getPort() + "/test");
            var result = browser.probe(uri, marker, "marker", Map.of("Authorization", "Bearer private-synthetic-value", "Cookie", "sid=" + secret), address -> true);
            assertThat(result.responseExcerpt()).contains("[session value removed]")
                    .doesNotContain("private-synthetic-value", secret, htmlSecret, encoded(secret), "private-synthetic");
            assertThat(result.domExcerpt()).contains("[session value removed]")
                    .doesNotContain("private-synthetic-value", secret, htmlSecret, encoded(secret), "private-synthetic");
            assertThat(result.diagnostics().toString()).doesNotContain("private-synthetic-value", secret);
        } finally { target.stop(0); }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void redactsSessionCookiesCreatedWhileThePageLoads() throws Exception {
        String marker = nonce();
        String secret = "live-cookie-secret";
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/test", exchange -> {
            exchange.getResponseHeaders().add("Set-Cookie", "live=" + secret + "; Path=/; HttpOnly; SameSite=Lax");
            html(exchange, "<div id='result'>" + marker + "</div><script>fetch('/echo').then(r=>r.text())"
                    + ".then(v=>document.getElementById('result').textContent+=' '+v)</script>");
        });
        target.createContext("/echo", exchange -> html(exchange,
                String.valueOf(exchange.getRequestHeaders().getFirst("Cookie"))));
        target.start();
        try {
            URI uri = URI.create("http://127.0.0.1:" + target.getAddress().getPort() + "/test");
            var result = browser.probe(uri, marker, "marker", Map.of(), address -> true);

            assertThat(result.domReflected()).isTrue();
            assertThat(result.responseExcerpt() + result.domExcerpt())
                    .doesNotContain(secret).contains("[session value removed]");
        } finally {
            target.stop(0);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void submitsOnlyAnExactlyRediscoveredLowRiskPostForm() throws Exception {
        try (XssLab lab = new XssLab(0)) {
            URI page = URI.create(lab.baseUri() + "/post-search");
            var discovery = new BrowserPageInspector(System.getenv("HUNTASSIST_BROWSER"))
                    .discover(page, Map.of(), uri -> true);
            var postCandidate = discovery.candidates().stream()
                    .filter(item -> item.location().equals("POST_FORM")).findFirst();
            assertThat(postCandidate).as(discovery.toString()).isPresent();
            BrowserPageInspector.Candidate candidate = postCandidate.orElseThrow();
            assertThat(candidate.parameter()).isEqualTo("searchQuery");
            assertThat(candidate.form()).isNotNull();
            assertThat(candidate.toString()).doesNotContain("synthetic-csrf");

            String marker = nonce();
            BrowserPageInspector.FormTarget form = candidate.form();
            var result = browser.probeForm(URI.create(form.sourcePageUrl()), URI.create(form.actionUrl()),
                    form.formIndex(), form.fingerprint(), candidate.parameter(), marker, svg(marker),
                    EphemeralBrowserSession.empty(), uri -> true);

            assertThat(result.outcome()).describedAs(result.diagnostics().toString())
                    .isEqualTo(BrowserProbeExecutor.Outcome.EXECUTION_OBSERVED);
            assertThat(result.executionObserved()).isTrue();
            assertThat(result.diagnostics()).anyMatch(note -> note.contains("One URL-encoded POST"));
            assertThat(result.responseExcerpt() + result.domExcerpt()).doesNotContain("synthetic-csrf");

            var risky = new BrowserPageInspector(System.getenv("HUNTASSIST_BROWSER"))
                    .discover(URI.create(lab.baseUri() + "/post-risky"), Map.of(), uri -> true);
            assertThat(risky.candidates()).noneMatch(item -> item.location().equals("POST_FORM"));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void refusesAFormWhoseControlTypeChangesAfterDiscovery() throws Exception {
        AtomicInteger pageLoads = new AtomicInteger();
        AtomicInteger posts = new AtomicInteger();
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/page", exchange -> {
            int load = pageLoads.incrementAndGet();
            String type = load == 1 ? "search" : "password";
            html(exchange, "<form method='post' action='/search' aria-label='Search preview'>"
                    + "<input type='" + type + "' name='searchQuery'><button>Search</button></form>");
        });
        target.createContext("/search", exchange -> {
            posts.incrementAndGet();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        target.start();
        try {
            URI page = URI.create("http://127.0.0.1:" + target.getAddress().getPort() + "/page");
            var discovery = new BrowserPageInspector(System.getenv("HUNTASSIST_BROWSER"))
                    .discover(page, Map.of(), uri -> true);
            BrowserPageInspector.Candidate candidate = discovery.candidates().stream()
                    .filter(item -> item.location().equals("POST_FORM")).findFirst().orElseThrow();
            BrowserPageInspector.FormTarget form = candidate.form();

            var result = browser.probeForm(page, URI.create(form.actionUrl()), form.formIndex(),
                    form.fingerprint(), candidate.parameter(), nonce(), "harmless-marker",
                    EphemeralBrowserSession.empty(), uri -> true);

            assertThat(result.executionObserved()).isFalse();
            assertThat(result.outcome()).isEqualTo(BrowserProbeExecutor.Outcome.ERROR);
            assertThat(result.diagnostics()).anyMatch(note -> note.contains("form changed"));
            assertThat(posts).hasValue(0);
        } finally {
            target.stop(0);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void refusesAPageControlledPostBodyEvenWhenTheActionStillMatches() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/page", exchange -> html(exchange,
                "<form method='post' action='/search' aria-label='Search preview'>"
                        + "<input type='hidden' name='csrf' value='fresh-token'>"
                        + "<input type='search' name='searchQuery'><button>Search</button></form>"
                        + "<script>const nativeSubmit=HTMLFormElement.prototype.submit;"
                        + "HTMLFormElement.prototype.submit=function(){this.elements.namedItem('searchQuery').value='page-controlled';"
                        + "nativeSubmit.call(this);};</script>"));
        target.createContext("/search", exchange -> {
            posts.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        target.start();
        try {
            URI page = URI.create("http://127.0.0.1:" + target.getAddress().getPort() + "/page");
            var discovery = new BrowserPageInspector(System.getenv("HUNTASSIST_BROWSER"))
                    .discover(page, Map.of(), uri -> true);
            BrowserPageInspector.Candidate candidate = discovery.candidates().stream()
                    .filter(item -> item.location().equals("POST_FORM")).findFirst().orElseThrow();
            BrowserPageInspector.FormTarget form = candidate.form();

            var result = browser.probeForm(page, URI.create(form.actionUrl()), form.formIndex(),
                    form.fingerprint(), candidate.parameter(), nonce(), "intended-canary",
                    EphemeralBrowserSession.empty(), uri -> true);

            assertThat(result.executionObserved()).isFalse();
            assertThat(result.outcome()).isIn(BrowserProbeExecutor.Outcome.BLOCKED,
                    BrowserProbeExecutor.Outcome.ERROR);
            assertThat(result.blockedRequests()).isPositive();
            assertThat(posts).hasValue(0);
        } finally {
            target.stop(0);
        }
    }

    private BrowserProbeExecutor.ProbeResult probe(XssLab lab, String path, String marker, String payload) {
        return browser.probe(URI.create(lab.baseUri() + path + "?q=" + encoded(payload)), marker, payload, Map.of(), uri -> true);
    }

    private static String nonce() { return "ha_" + UUID.randomUUID().toString().replace("-", ""); }
    private static String svg(String nonce) { return "<svg onload=\"window.__huntassistProof('" + nonce + "')\"></svg>"; }
    private static String encoded(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20"); }
    private static void assertExecution(String context, BrowserProbeExecutor.ProbeResult result) {
        assertThat(result.outcome()).describedAs("%s: %s", context, result.diagnostics())
                .isEqualTo(BrowserProbeExecutor.Outcome.EXECUTION_OBSERVED);
        assertThat(result.executionObserved()).describedAs(context).isTrue();
        assertThat(result.responseReflected() || result.domReflected()).describedAs(context).isTrue();
    }
    private static void html(com.sun.net.httpserver.HttpExchange exchange, String html) throws java.io.IOException {
        byte[] bytes = ("<!doctype html><html><body>" + html + "</body></html>").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
    }
}
