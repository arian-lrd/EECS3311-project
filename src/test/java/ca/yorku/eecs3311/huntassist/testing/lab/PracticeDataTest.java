package ca.yorku.eecs3311.huntassist.testing.lab;

import com.sun.net.httpserver.HttpServer;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class PracticeDataTest {
    private PracticeData data;
    private HttpServer server;
    private HttpClient client;
    private URI base;

    @BeforeEach
    void start() throws Exception {
        data = new PracticeData();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                if (!data.handle(exchange)) LabWeb.text(exchange, 404, "Not found");
            }
        });
        server.start();
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void stop() {
        if (client != null) client.close();
        if (server != null) server.stop(0);
        if (data != null) data.close();
    }

    @Test
    void twoStepLoginRequiresBothStepsAndResetInvalidatesTheSession() throws Exception {
        HttpResponse<String> anonymousAccount = get("/practice/account");
        assertThat(anonymousAccount.statusCode()).isEqualTo(303);
        assertThat(anonymousAccount.headers().firstValue("Location")).contains("/practice/login");
        assertThat(get("/practice/api/invoices?id=1001").statusCode()).isEqualTo(401);
        assertThat(post("/practice/login", "username=alice&password=wrong").statusCode()).isEqualTo(401);
        assertThat(post("/practice/login", "username=alice&password=lab-alice").statusCode()).isEqualTo(303);
        assertThat(get("/practice/api/invoices?id=1001").statusCode()).isEqualTo(401);
        assertThat(post("/practice/mfa", "code=000000").statusCode()).isEqualTo(401);
        assertThat(post("/practice/mfa", "code=123456").statusCode()).isEqualTo(303);
        assertThat(get("/practice/account").body()).contains("Alice Chen", "alice");
        data.reset();
        assertThat(get("/practice/api/invoices?id=1001").statusCode()).isEqualTo(401);
    }

    @Test
    void demonstratesCrossAccountInvoiceReadsAndWritesWithOwnershipCheckedControls() throws Exception {
        login("alice");
        assertThat(get("/practice/api/invoices?id=1002").body()).contains("bob", "private team invoice");
        assertThat(get("/practice/api/safe/invoices?id=1002").statusCode()).isEqualTo(403);
        assertThat(post("/practice/api/safe/invoices/update", "id=1002&note=blocked-change").statusCode()).isEqualTo(403);
        assertThat(get("/practice/api/invoices?id=1002").body()).doesNotContain("blocked-change");
        assertThat(post("/practice/api/invoices/update", "id=1002&note=alice-edited-bob").statusCode()).isEqualTo(200);
        login("bob");
        assertThat(get("/practice/api/safe/invoices?id=1002").body()).contains("alice-edited-bob");
        assertThat(get("/practice/api/safe/invoices?id=1001").statusCode()).isEqualTo(403);
    }

    @Test
    void massAssignmentChangesTheDemoRoleWhileTheFixedProfileRejectsIt() throws Exception {
        login("alice");
        assertThat(post("/practice/api/safe/profile", "displayName=Alice&role=admin").statusCode()).isEqualTo(400);
        assertThat(get("/practice/api/profile").body()).contains("\"role\":\"member\"");
        var changed = post("/practice/api/profile", "displayName=Alice&role=admin");
        assertThat(changed.statusCode()).isEqualTo(200);
        assertThat(changed.body()).contains("\"role\":\"admin\"", "\"canViewDemoAdminPanel\":true");
        assertThat(post("/practice/api/safe/profile", "displayName=New+Name").body()).contains("New Name");
    }

    @Test
    void csrfControlRequiresTheSessionTokenAndMatchingOrigin() throws Exception {
        login("alice");
        assertThat(post("/practice/api/preferences", "digest=off", "https://foreign.invalid").statusCode()).isEqualTo(200);
        assertThat(post("/practice/api/safe/preferences", "digest=daily", base.toString()).statusCode()).isEqualTo(403);
        String csrf = Jsoup.parse(get("/practice/account").body()).selectFirst("input[name=csrf]").val();
        assertThat(post("/practice/api/safe/preferences", "digest=daily&csrf=" + csrf,
                "https://foreign.invalid").statusCode()).isEqualTo(403);
        assertThat(post("/practice/api/safe/preferences", "digest=daily&csrf=" + csrf,
                base.toString()).body()).contains("\"digest\":\"daily\"");
    }

    @Test
    void realSqlInjectionExposesOnlySyntheticHiddenRowsWhileParameterizedControlDoesNot() throws Exception {
        assertThat(get("/practice/catalog?category=stationery").body()).contains("Studio notebook")
                .doesNotContain("Unreleased prototype");
        String injected = encoded("' OR 1=1 -- ");
        var vulnerable = get("/practice/catalog?category=" + injected);
        assertThat(vulnerable.statusCode()).isEqualTo(200);
        assertThat(vulnerable.body()).contains("Unreleased prototype", "3 products returned");
        var safe = get("/practice/safe/catalog?category=" + injected);
        assertThat(safe.statusCode()).isEqualTo(200);
        assertThat(safe.body()).doesNotContain("Unreleased prototype").contains("0 products returned");
        assertThat(get("/practice/catalog?category=" + encoded("'; DROP TABLE products; --")).statusCode()).isEqualTo(400);
        assertThat(get("/practice/catalog?category=stationery").body()).contains("Studio notebook");
    }

    @Test
    void traversalReadsOnlyTheVirtualMapAndTheFixedRouteRejectsEscapes() throws Exception {
        assertThat(get("/practice/download?name=welcome.txt").statusCode()).isEqualTo(200);
        String path = encoded("../private/payroll.txt");
        assertThat(get("/practice/download?name=" + path).body()).contains("SYNTHETIC PAYROLL");
        assertThat(get("/practice/safe/download?name=" + path).statusCode()).isEqualTo(403);
        assertThat(get("/practice/download?name=" + encoded("../../../../etc/passwd")).statusCode()).isEqualTo(404);
        assertThat(get("/practice/safe/download?name=welcome.txt").statusCode()).isEqualTo(200);
    }

    private void login(String username) throws Exception {
        assertThat(post("/practice/login", "username=" + username + "&password=lab-" + username).statusCode()).isEqualTo(303);
        assertThat(post("/practice/mfa", "code=123456").statusCode()).isEqualTo(303);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(5)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body) throws Exception { return post(path, body, null); }

    private HttpResponse<String> post(String path, String body, String origin) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (origin != null) request.header("Origin", origin);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String encoded(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
