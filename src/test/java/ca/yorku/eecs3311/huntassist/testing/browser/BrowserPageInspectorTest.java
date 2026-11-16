package ca.yorku.eecs3311.huntassist.testing.browser;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.testing.lab.XssLab;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BrowserPageInspectorTest {
    private final BrowserPageInspector inspector = new BrowserPageInspector(System.getenv("HUNTASSIST_BROWSER"));

    @Test
    void rejectsUnsafeInputsBeforeLaunchingABrowser() {
        assertThatThrownBy(() -> inspector.discover(URI.create("file:///tmp/page"), Map.of(), uri -> true))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> inspector.discover(URI.create("http://127.0.0.1:9999/"), Map.of(), uri -> false))
                .isInstanceOf(AppException.class).hasMessageContaining("scope");
        assertThatThrownBy(() -> inspector.discover(URI.create("http://127.0.0.1:9999/"),
                Map.of("Host", "different.test"), uri -> true)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> inspector.discover(URI.create("http://127.0.0.1:9999/"),
                Map.of("Cookie", "session=a\r\nInjected: yes"), uri -> true)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> inspector.discover(URI.create("http://127.0.0.1:9999/?%FF=value"),
                Map.of(), uri -> true)).isInstanceOf(AppException.class).hasMessageContaining("encoding");
        assertThat(BrowserPageInspector.looksStateChanging(URI.create("https://example.test/log%6fut?q=x"))).isTrue();
        assertThat(BrowserPageInspector.looksStateChanging(URI.create("https://example.test/dele%74e?q=x"))).isTrue();
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void discoversDirectFormAndLinkInputsWithinOneBoundedPage() throws Exception {
        try (XssLab lab = new XssLab(0)) {
            URI target = URI.create(lab.baseUri() + "/discover?direct=hello#fixture");

            var discovery = inspector.discover(target, Map.of(),
                    uri -> uri.getHost().equals("127.0.0.1") && uri.getPort() == lab.baseUri().getPort());

            assertThat(discovery.pageUrl()).isEqualTo(target.toASCIIString());
            assertThat(discovery.httpStatus()).isEqualTo(200);
            assertThat(discovery.candidates()).hasSize(8);
            assertThat(discovery.omittedCandidates()).isPositive();
            assertThat(discovery.candidates()).extracting(BrowserPageInspector.Candidate::source)
                    .contains("PAGE_QUERY", "PAGE_FRAGMENT", "GET_FORM", "LINK");
            assertThat(discovery.candidates()).anySatisfy(candidate -> {
                assertThat(candidate.source()).isEqualTo("PAGE_QUERY");
                assertThat(candidate.parameter()).isEqualTo("direct");
            }).anySatisfy(candidate -> {
                assertThat(candidate.source()).isEqualTo("PAGE_FRAGMENT");
                assertThat(candidate.location()).isEqualTo("FRAGMENT");
                assertThat(candidate.parameter()).isEmpty();
            }).anySatisfy(candidate -> {
                assertThat(candidate.source()).isEqualTo("GET_FORM");
                assertThat(candidate.parameter()).isEqualTo("q");
                assertThat(candidate.url()).contains("/reflect?", "q=huntassist").doesNotContain("view=compact");
            }).anySatisfy(candidate -> {
                assertThat(candidate.source()).isEqualTo("LINK");
                assertThat(candidate.url()).contains("/script?q=hello");
            });
            assertThat(discovery.candidates()).allSatisfy(candidate -> {
                URI uri = URI.create(candidate.url());
                assertThat(uri.getHost()).isEqualTo("127.0.0.1");
                assertThat(uri.getPort()).isEqualTo(lab.baseUri().getPort());
                assertThat(candidate.parameter()).isNotIn("password", "upload", "duplicate", "postOnly");
                assertThat(uri.getPath()).doesNotContain("logout");
                assertThat(candidate.url()).doesNotContain("action=delete");
            });
            assertThat(discovery.warnings()).anyMatch(message -> message.contains("repeated parameter"))
                    .anyMatch(message -> message.contains("Hidden, session-like, password, and file"))
                    .anyMatch(message -> message.contains("state-changing"))
                    .anyMatch(message -> message.contains("cross-origin"))
                    .anyMatch(message -> message.contains("eight-input limit"));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void permitsOnlySafeExactOriginGetApisAndReturnsSanitizedCrawlLinksWithoutFollowingThem() throws Exception {
        AtomicInteger outsideRequests = new AtomicInteger();
        AtomicInteger changedRequests = new AtomicInteger();
        AtomicInteger apiRequests = new AtomicInteger();
        AtomicInteger nextRequests = new AtomicInteger();
        HttpServer outside = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        outside.createContext("/", exchange -> {
            outsideRequests.incrementAndGet();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        outside.start();
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String outsideUrl = "http://127.0.0.1:" + outside.getAddress().getPort() + "/private";
        target.createContext("/changed", exchange -> {
            changedRequests.incrementAndGet();
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        target.createContext("/api/form", exchange -> {
            apiRequests.incrementAndGet();
            try { Thread.sleep(900); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            fragment(exchange, "<form method='get' action='/reflect'><input name='apiQ'></form>");
        });
        target.createContext("/next", exchange -> {
            nextRequests.incrementAndGet();
            html(exchange, "<h1>This crawl target must only be returned, not followed.</h1>");
        });
        target.createContext("/page", exchange -> html(exchange, """
                <form method="get" action="/reflect"><input name="q" value="hello">
                  <select name="category"><option value="books" selected>Books</option></select></form>
                <iframe src="%s"></iframe>
                <a href="/changed?q=linked">A link that must not be followed</a>
                <a href="/changed?q=linked&amp;token=one&amp;token=two">Repeated secret-name control</a>
                <a href="/next#section">Safe crawl link</a>
                <a href="/page#one">First DOM fragment</a>
                <a href="/page#two">Second DOM fragment</a>
                <a href="/page#three">Third DOM fragment</a>
                <a href="/logout">State-changing crawl control</a>
                <a href="%s">Cross-origin crawl control</a>
                <div id="dynamic"></div>
                <script>
                  fetch('%s');
                  fetch('/api/form').then(response => response.text())
                    .then(html => document.getElementById('dynamic').innerHTML = html);
                  fetch('/changed', {method:'POST', body:'synthetic'});
                  fetch('/changed?action=delete');
                  window.open('/changed?q=popup');
                </script>
                """.formatted(outsideUrl, outsideUrl, outsideUrl)));
        target.start();
        try {
            URI page = URI.create("http://127.0.0.1:" + target.getAddress().getPort() + "/page");

            var discovery = inspector.discover(page, Map.of(), uri -> true);

            assertThat(discovery.candidates()).as(discovery.toString())
                    .anySatisfy(candidate -> {
                        assertThat(candidate.source()).isEqualTo("LINK");
                        assertThat(candidate.parameter()).isEqualTo("q");
                    }).anySatisfy(candidate -> {
                        assertThat(candidate.source()).isEqualTo("GET_FORM");
                        assertThat(candidate.parameter()).isEqualTo("apiQ");
                        assertThat(candidate.discoveredOn()).isEqualTo(page.toASCIIString());
                    }).anySatisfy(candidate -> {
                        assertThat(candidate.source()).isEqualTo("GET_FORM");
                        assertThat(candidate.parameter()).isEqualTo("q");
                        assertThat(candidate.url()).contains("q=huntassist", "category=books");
                    });
            assertThat(discovery.candidates()).allSatisfy(candidate ->
                    assertThat(candidate.url()).doesNotContain("token="));
            assertThat(discovery.candidates().stream()
                    .filter(candidate -> candidate.source().equals("LINK_FRAGMENT")
                            && candidate.url().contains("/page#"))).hasSize(1);
            assertThat(discovery.crawlLinks()).singleElement()
                    .isEqualTo(page.resolve("/next").toASCIIString());
            assertThat(outsideRequests).hasValue(0);
            assertThat(changedRequests).hasValue(0);
            assertThat(apiRequests).hasValue(1);
            assertThat(nextRequests).hasValue(0);
            assertThat(discovery.warnings()).anyMatch(message -> message.contains("blocked"));
        } finally {
            target.stop(0);
            outside.stop(0);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void skipsMalformedFragmentQueriesWithoutAbortingOtherDiscovery() throws Exception {
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/page", exchange -> html(exchange, """
                <form method="get" action="/reflect"><input name="q"></form>
                <a href="/page?%FF=x#route">Malformed fragment-query control</a>
                """));
        target.start();
        try {
            URI page = URI.create("http://127.0.0.1:" + target.getAddress().getPort() + "/page");
            var discovery = inspector.discover(page, Map.of(), uri -> true);
            assertThat(discovery.httpStatus()).isEqualTo(200);
            assertThat(discovery.candidates()).singleElement().satisfies(candidate -> {
                assertThat(candidate.source()).isEqualTo("GET_FORM");
                assertThat(candidate.parameter()).isEqualTo("q");
            });
            assertThat(discovery.warnings()).anyMatch(message -> message.contains("Invalid, cross-origin"));
        } finally { target.stop(0); }
    }

    @Test
    @EnabledIfSystemProperty(named = "huntassist.browser.tests", matches = "true")
    void reusesCapturedBrowserCookieStateForAuthenticatedDiscovery() throws Exception {
        HttpServer target = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        target.createContext("/private", exchange -> {
            if (!"sid=captured-session-secret".equals(exchange.getRequestHeaders().getFirst("Cookie"))) {
                byte[] denied = "Denied".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(401, denied.length);
                exchange.getResponseBody().write(denied);
                exchange.close();
                return;
            }
            html(exchange, "<form method='get' action='/reflect'><input name='q'></form>");
        });
        target.start();
        try {
            URI page = URI.create("http://127.0.0.1:" + target.getAddress().getPort() + "/private");
            EphemeralBrowserSession session = EphemeralBrowserSession.fromStorageState("""
                    {"cookies":[{"name":"sid","value":"captured-session-secret","domain":"127.0.0.1",
                    "path":"/","expires":-1,"httpOnly":true,"secure":false,"sameSite":"Lax"}],"origins":[]}
                    """);

            var discovery = inspector.discover(page, session, uri -> true);

            assertThat(discovery.httpStatus()).isEqualTo(200);
            assertThat(discovery.candidates()).anySatisfy(candidate -> {
                assertThat(candidate.source()).isEqualTo("GET_FORM");
                assertThat(candidate.parameter()).isEqualTo("q");
            });
            assertThat(discovery.toString()).doesNotContain("captured-session-secret");
        } finally {
            target.stop(0);
        }
    }

    private static void html(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = ("<!doctype html><html><body>" + body + "</body></html>")
                .getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void fragment(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
