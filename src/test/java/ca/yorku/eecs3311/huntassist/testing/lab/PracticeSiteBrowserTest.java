package ca.yorku.eecs3311.huntassist.testing.lab;

import ca.yorku.eecs3311.huntassist.testing.browser.BrowserPageInspector;
import ca.yorku.eecs3311.huntassist.testing.browser.BrowserProbeExecutor;
import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.WaitUntilState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** Executes the local practice website's vulnerable and fixed controls in a real browser. */
@EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
class PracticeSiteBrowserTest {
    private final BrowserProbeExecutor probes = new BrowserProbeExecutor(System.getenv("HUNTASSIST_BROWSER"));
    private final BrowserPageInspector inspector = new BrowserPageInspector(System.getenv("HUNTASSIST_BROWSER"));

    @Test
    void cspControlAlsoBlocksEmbeddingAnUnprotectedSameOriginPage() throws Exception {
        try (XssLab lab = new XssLab(0);
             Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                     .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
             Browser browser = launch(playwright);
             BrowserContext context = browser.newContext()) {
            AtomicBoolean executed = new AtomicBoolean();
            context.exposeBinding("__huntassistProof", (source, arguments) -> { executed.set(true); return null; });
            context.addInitScript("window.violations=[];addEventListener('securitypolicyviolation',e=>window.violations.push(e.effectiveDirective));");
            Page page = context.newPage();
            String child = "/practice/search?q=" + encoded(svg(nonce()));
            page.navigate(lab.baseUri() + "/practice/csp?q=" + encoded("<iframe src='" + child + "'></iframe>"));
            page.waitForFunction("() => window.violations.includes('frame-src')");
            assertThat(executed).isFalse();
        }
    }

    @Test
    void confirmsReflectedAttributeScriptAndDomBugsWhileFixedControlsPreventExecution() throws Exception {
        try (XssLab lab = new XssLab(0)) {
            String marker = nonce();
            String svg = svg(marker);
            assertExecution("HTML reflection", probe(lab, "/practice/search", marker, svg));
            assertExecution("Attribute boundary", probe(lab, "/practice/filter", marker, "\">" + svg));
            assertExecution("Textarea boundary", probe(lab, "/practice/textarea", marker, "</textarea>" + svg));
            assertExecution("Script string boundary", probe(lab, "/practice/preview", marker,
                    "';window.__huntassistProof('" + marker + "');//"));
            var dom = probes.probe(URI.create(lab.baseUri() + "/practice/live#" + encoded(svg)),
                    marker, svg, Map.of(), uri -> sameOrigin(lab, uri));
            assertExecution("DOM fragment", dom);
            assertThat(dom.responseReflected()).isFalse();
            assertThat(dom.domReflected()).isTrue();
            var safeDom = probes.probe(URI.create(lab.baseUri() + "/practice/safe/live#" + encoded(svg)),
                    marker, svg, Map.of(), uri -> sameOrigin(lab, uri));
            assertThat(safeDom.executionObserved()).isFalse();

            var escaped = probe(lab, "/practice/safe/search", marker, svg);
            assertThat(escaped.executionObserved()).isFalse();
            assertThat(escaped.responseReflected() || escaped.domReflected()).isTrue();
            var csp = probe(lab, "/practice/csp", marker, svg);
            assertThat(csp.executionObserved()).isFalse();
            assertThat(csp.diagnostics()).anyMatch(note -> note.contains("Content-Security-Policy"));
        }
    }

    @Test
    void discoversApiRenderedInputsAndTestsTheClassicPostSearchWithoutSavingTokens() throws Exception {
        try (XssLab lab = new XssLab(0)) {
            var dynamic = inspector.discover(lab.baseUri().resolve("/practice/dynamic"), Map.of(),
                    uri -> sameOrigin(lab, uri));
            assertThat(dynamic.candidates()).as(dynamic.toString()).anySatisfy(candidate -> {
                assertThat(candidate.source()).isEqualTo("GET_FORM");
                assertThat(candidate.url()).contains("/practice/search?");
                assertThat(candidate.parameter()).isEqualTo("q");
            });

            var discovery = inspector.discover(lab.baseUri().resolve("/practice/post-search"), Map.of(),
                    uri -> sameOrigin(lab, uri));
            var candidate = discovery.candidates().stream()
                    .filter(item -> item.location().equals("POST_FORM")).findFirst();
            assertThat(candidate).as(discovery.toString()).isPresent();
            var form = candidate.orElseThrow().form();
            String marker = nonce();
            var result = probes.probeForm(URI.create(form.sourcePageUrl()), URI.create(form.actionUrl()),
                    form.formIndex(), form.fingerprint(), candidate.orElseThrow().parameter(), marker,
                    svg(marker), EphemeralBrowserSession.empty(), uri -> sameOrigin(lab, uri));

            assertExecution("Classic POST reflection", result);
            assertThat(result.responseExcerpt() + result.domExcerpt()).doesNotContain("practice-csrf-token");
        }
    }

    @Test
    void storedMessageExecutesOnLaterRetrievalButIsInertInTheFixedBoard() throws Exception {
        try (XssLab lab = new XssLab(0);
             Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                     .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
             Browser browser = launch(playwright);
             BrowserContext context = browser.newContext()) {
            Page page = context.newPage();
            AtomicBoolean executed = new AtomicBoolean();
            String marker = nonce();
            context.exposeBinding("__huntassistProof", (source, arguments) -> {
                if (arguments.length == 1 && marker.equals(arguments[0])) executed.set(true);
                return null;
            });
            page.navigate(lab.baseUri() + "/practice/board");
            page.locator("[name=message]").fill(svg(marker));
            page.locator("form:has([name=message]) button[type=submit]").click();
            page.waitForCondition(executed::get);
            assertThat(executed).isTrue();

            executed.set(false);
            page.navigate(lab.baseUri() + "/practice/board");
            page.waitForCondition(executed::get);
            assertThat(page.locator("#board-posts svg").count()).isPositive();

            executed.set(false);
            page.navigate(lab.baseUri() + "/practice/safe/board");
            assertThat(page.locator("#board-posts svg").count()).isZero();
            assertThat(page.locator("#board-posts").innerText()).contains(svg(marker));
            page.waitForTimeout(200);
            assertThat(executed).isFalse();
        }
    }

    @Test
    void homeStaysLocalAndFitsDesktopAndMobileViewports() throws Exception {
        try (XssLab lab = new XssLab(0);
             Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                     .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
             Browser browser = launch(playwright);
             BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                     .setViewportSize(1440, 1000))) {
            Page page = context.newPage();
            page.navigate(lab.baseUri() + "/practice/", new Page.NavigateOptions()
                    .setWaitUntil(WaitUntilState.NETWORKIDLE));
            assertThat(page.locator("body").innerText()).contains("Harbor Desk");
            assertThat(page.locator("h1").count()).isEqualTo(1);
            Object offOriginLinks = page.evaluate("""
                    () => Array.from(document.querySelectorAll('a[href]'))
                      .map(a => a.href).filter(href => new URL(href).origin !== location.origin)
                    """);
            assertThat((List<?>) offOriginLinks).isEmpty();
            page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/practice-site.png"))
                    .setFullPage(true));

            try (BrowserContext mobile = browser.newContext(new Browser.NewContextOptions().setViewportSize(390, 844))) {
                Page phone = mobile.newPage();
                phone.navigate(lab.baseUri() + "/practice/", new Page.NavigateOptions().setWaitUntil(WaitUntilState.NETWORKIDLE));
                assertThat((Boolean) phone.evaluate("() => document.documentElement.scrollWidth <= innerWidth"))
                        .as("The practice home should not horizontally overflow on a phone").isTrue();
                phone.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/practice-site-mobile.png")));
            }
        }
    }

    @Test
    void twoStepLoginSeparatesUsersAndExposesOnlyTheDeliberateIdorRoute() throws Exception {
        try (XssLab lab = new XssLab(0);
             Playwright playwright = Playwright.create(new Playwright.CreateOptions()
                     .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
             Browser browser = launch(playwright);
             BrowserContext alice = browser.newContext();
             BrowserContext bob = browser.newContext()) {
            signIn(alice.newPage(), lab, "alice", "lab-alice");
            signIn(bob.newPage(), lab, "bob", "lab-bob");

            var ownAlice = alice.request().get(lab.baseUri() + "/practice/api/safe/invoices?id=1001");
            assertThat(ownAlice.status()).isEqualTo(200);
            assertThat(ownAlice.text()).contains("alice");
            ownAlice.dispose();
            var ownBob = bob.request().get(lab.baseUri() + "/practice/api/safe/invoices?id=1002");
            assertThat(ownBob.status()).isEqualTo(200);
            assertThat(ownBob.text()).contains("bob");
            ownBob.dispose();

            var broken = alice.request().get(lab.baseUri() + "/practice/api/invoices?id=1002");
            assertThat(broken.status()).isEqualTo(200);
            assertThat(broken.text()).contains("bob");
            broken.dispose();
            var fixed = alice.request().get(lab.baseUri() + "/practice/api/safe/invoices?id=1002");
            assertThat(fixed.status()).isEqualTo(403);
            fixed.dispose();
            var reverse = bob.request().get(lab.baseUri() + "/practice/api/safe/invoices?id=1001");
            assertThat(reverse.status()).isEqualTo(403);
            reverse.dispose();
        }
    }

    private static void signIn(Page page, XssLab lab, String username, String password) {
        page.navigate(lab.baseUri() + "/practice/login");
        page.locator("[name=username]").fill(username);
        page.locator("[name=password]").fill(password);
        page.locator("form:has([name=username]) button[type=submit]").click();
        page.waitForURL("**/practice/mfa");
        page.locator("[name=code]").fill("123456");
        page.locator("form:has([name=code]) button[type=submit]").click();
        page.waitForURL("**/practice/account");
    }

    private BrowserProbeExecutor.ProbeResult probe(XssLab lab, String path, String marker, String payload) {
        return probes.probe(URI.create(lab.baseUri() + path + "?q=" + encoded(payload)), marker, payload,
                Map.of(), uri -> sameOrigin(lab, uri));
    }

    private static void assertExecution(String label, BrowserProbeExecutor.ProbeResult result) {
        assertThat(result.executionObserved()).as(label + ": " + result.diagnostics()).isTrue();
        assertThat(result.outcome()).isEqualTo(BrowserProbeExecutor.Outcome.EXECUTION_OBSERVED);
    }

    private static Browser launch(Playwright playwright) {
        BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions().setHeadless(true);
        String executable = System.getenv("HUNTASSIST_BROWSER");
        if (executable == null || executable.isBlank()) launch.setChannel("chrome");
        else launch.setExecutablePath(Path.of(executable));
        return playwright.chromium().launch(launch);
    }

    private static boolean sameOrigin(XssLab lab, URI uri) {
        return "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())
                && lab.baseUri().getPort() == uri.getPort();
    }

    private static String nonce() { return "ha_" + UUID.randomUUID().toString().replace("-", ""); }
    private static String svg(String nonce) { return "<svg onload=\"window.__huntassistProof('" + nonce + "')\"></svg>"; }
    private static String encoded(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
