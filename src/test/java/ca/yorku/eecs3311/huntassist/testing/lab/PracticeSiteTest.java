package ca.yorku.eecs3311.huntassist.testing.lab;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.Socket;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;

class PracticeSiteTest {
    @Test
    void focusedNavigationIsExplicitAndDoesNotChangeHandlersOrOtherLabInstances() throws Exception {
        try (XssLab full = new XssLab(0); XssLab focused = new XssLab(0, true); HttpClient client = client()) {
            String page = get(client, focused, "/practice/xss").body();
            assertThat(page).contains("FOCUSED XSS NAVIGATION", "seven exercises and comparison controls");
            assertThat(Jsoup.parse(page).select("a[href]").eachAttr("href"))
                    .contains("/practice/search", "/practice/textarea", "/practice/safe/board")
                    .doesNotContain("/practice/", "/practice/account", "/practice/login", "/practice/guide", "/fixtures");
            String original = get(client, full, "/practice/xss").body();
            assertThat(original).doesNotContain("FOCUSED XSS NAVIGATION");
            assertThat(Jsoup.parse(original).select("a[href]").eachAttr("href"))
                    .contains("/practice/account", "/practice/guide", "/fixtures");
            assertThat(get(client, focused, "/practice/search?q=synthetic-marker").body()).contains("synthetic-marker");
            assertThat(get(client, focused, "/practice/account").statusCode())
                    .isEqualTo(get(client, full, "/practice/account").statusCode());
        }
    }

    @Test
    void resetRestoresRecordsRemovesMessagesAndInvalidatesSessionsAndOldResetToken() throws Exception {
        try (XssLab lab = new XssLab(0); HttpClient client = client()) {
            String token = Jsoup.parse(get(client, lab, "/practice/guide").body()).selectFirst("input[name=token]").val();
            post(client, lab, "/practice/login", "username=alice&password=lab-alice");
            post(client, lab, "/practice/mfa", "code=123456");
            assertThat(post(client, lab, "/practice/api/invoices/update", "id=1002&note=reset-marker").statusCode()).isEqualTo(200);
            post(client, lab, "/practice/board", "message=board-reset-marker");
            assertThat(get(client, lab, "/practice/board").body()).contains("board-reset-marker");
            assertThat(post(client, lab, "/practice/reset", "token=wrong").statusCode()).isEqualTo(403);
            assertThat(post(client, lab, "/practice/reset", "token=" + token).statusCode()).isEqualTo(303);
            assertThat(get(client, lab, "/practice/api/invoices?id=1002").statusCode()).isEqualTo(401);
            assertThat(get(client, lab, "/practice/board").body()).doesNotContain("board-reset-marker");
            post(client, lab, "/practice/login", "username=alice&password=lab-alice");
            post(client, lab, "/practice/mfa", "code=123456");
            assertThat(get(client, lab, "/practice/api/invoices?id=1002").body()).contains("private team invoice").doesNotContain("reset-marker");
            assertThat(post(client, lab, "/practice/reset", "token=" + token).statusCode()).isEqualTo(403);
        }
    }

    @Test
    void servesAssetsAndManifestAndHandlesInvalidInputWithoutClosingTheConnection() throws Exception {
        try (XssLab lab = new XssLab(0); HttpClient client = client()) {
            var css = get(client, lab, "/practice/assets/practice.css");
            assertThat(css.statusCode()).isEqualTo(200);
            assertThat(css.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/css");
            assertThat(get(client, lab, "/practice/manifest.json").body()).contains("XSS", "IDOR", "SQL injection", "CSRF", "Mass assignment", "Path traversal");
            assertThat(post(client, lab, "/practice/board", "message=%ZZ").statusCode()).isEqualTo(400);
            assertThat(get(client, lab, "/practice/").statusCode()).isEqualTo(200);
            assertThat(get(client, lab, "/practice/reset").statusCode()).isEqualTo(405);
            assertThat(get(client, lab, "/practice/not-found").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void rejectsNonLocalHostHeaders() throws Exception {
        try (XssLab lab = new XssLab(0); Socket socket = new Socket("127.0.0.1", lab.baseUri().getPort())) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write("GET /practice/ HTTP/1.1\r\nHost: unrelated.invalid\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(response).startsWith("HTTP/1.1 403");
        }
    }

    private HttpClient client() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .connectTimeout(Duration.ofSeconds(5)).build();
    }
    private HttpResponse<String> get(HttpClient client, XssLab lab, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(lab.baseUri().resolve(path)).timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> post(HttpClient client, XssLab lab, String path, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(lab.baseUri().resolve(path)).timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
