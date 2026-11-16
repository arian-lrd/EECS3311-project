package ca.yorku.eecs3311.huntassist.testing.lab;

import com.sun.net.httpserver.HttpExchange;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Small HTTP/view adapter for the synthetic practice website, independent of the user's store. */
public final class LabWeb {
    private static final int MAX_INPUT_BYTES = 32_768;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private LabWeb() {}

    public static void page(HttpExchange exchange, int status, String title, String body) throws IOException {
        boolean focused = Boolean.TRUE.equals(exchange.getAttribute("huntassist.focusXss"));
        String navigation = focused
                ? "<a href='/practice/xss'>XSS exercises</a><a href='/practice/safe/search'>Escaped search</a>"
                    + "<a href='/practice/csp'>CSP control</a><a href='/practice/safe/board'>Escaped board</a>"
                : "<a href='/practice/xss'>Explore inputs</a><a href='/practice/catalog'>Catalog</a>"
                    + "<a href='/practice/board'>Community</a><a href='/practice/account'>Account</a>"
                    + "<a href='/practice/guide'>Lab guide</a><a class='button' href='/practice/login'>Sign in</a>";
        String footer = focused
                ? "<span>Focused XSS navigation: seven exercises and comparison controls. Other lab routes remain available manually.</span>"
                    + "<a href='/practice/xss'>XSS starting page</a>"
                : "<a href='/fixtures'>Original XSS fixtures</a><a href='/practice/guide'>Accounts &amp; expected results</a>";
        String document = """
                <!doctype html><html lang="en"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>%s · Harbor Desk</title><link rel="stylesheet" href="/practice/assets/practice.css">
                <link rel="icon" href="data:,">
                </head><body>
                <div class="lab-banner"><span class="lab-dot"></span> LOCAL SECURITY LAB%s <span>Fictional accounts. Deliberate bugs. Reset anytime.</span></div>
                <header class="site-header"><a class="brand" href="%s"><span class="brand-mark">H</span> Harbor Desk</a>
                <nav class="site-nav" aria-label="Main navigation">%s</nav></header>
                <main class="container">%s</main>
                <footer class="site-footer"><span>Harbor Desk / HuntAssist practice environment</span>
                %s</footer>
                </body></html>
                """.formatted(escape(title), focused ? " · FOCUSED XSS NAVIGATION" : "",
                        focused ? "/practice/xss" : "/practice/", navigation, body, footer);
        send(exchange, status, "text/html; charset=UTF-8", document);
    }

    public static void json(HttpExchange exchange, int status, Object value) throws IOException {
        send(exchange, status, "application/json; charset=UTF-8", JSON.writeValueAsString(value));
    }

    public static void text(HttpExchange exchange, int status, String value) throws IOException {
        send(exchange, status, "text/plain; charset=UTF-8", value);
    }

    public static void send(HttpExchange exchange, int status, String contentType, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    public static void redirect(HttpExchange exchange, String location) throws IOException {
        if (!location.startsWith("/practice/") || location.contains("\r") || location.contains("\n")) {
            throw new IllegalArgumentException("The lab redirects only to its own practice routes.");
        }
        exchange.getResponseHeaders().set("Location", location);
        exchange.sendResponseHeaders(303, -1);
    }

    public static boolean method(HttpExchange exchange, String expected) throws IOException {
        if (expected.equals(exchange.getRequestMethod())) return true;
        exchange.getResponseHeaders().set("Allow", expected);
        text(exchange, 405, "Use " + expected + " for this lab route.");
        return false;
    }

    public static Map<String,String> query(HttpExchange exchange) {
        String query = exchange.getRequestURI().getRawQuery();
        if (query != null && query.length() > MAX_INPUT_BYTES) throw new IllegalArgumentException("Input is too long.");
        return parse(query);
    }

    public static Map<String,String> form(HttpExchange exchange) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.toLowerCase(java.util.Locale.ROOT).startsWith("application/x-www-form-urlencoded")) {
            throw new IllegalArgumentException("Use a URL-encoded form for this lab route.");
        }
        byte[] bytes = exchange.getRequestBody().readNBytes(MAX_INPUT_BYTES + 1);
        if (bytes.length > MAX_INPUT_BYTES) throw new IllegalArgumentException("The lab accepts at most 32 KiB of input.");
        return parse(new String(bytes, StandardCharsets.UTF_8));
    }

    private static Map<String,String> parse(String raw) {
        Map<String,String> result = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return result;
        String[] fields = raw.split("&");
        if (fields.length > 64) throw new IllegalArgumentException("Too many form fields.");
        for (String field : fields) {
            String[] pair = field.split("=", 2);
            String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
            String value = pair.length == 2 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "";
            if (key.length() > 120 || value.length() > 12_000) throw new IllegalArgumentException("Input is too long.");
            result.put(key, value);
        }
        return result;
    }

    public static String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    public static URI origin(HttpExchange exchange) {
        int port = exchange.getLocalAddress().getPort();
        String host = ("localhost:" + port).equals(exchange.getRequestHeaders().getFirst("Host"))
                ? "localhost" : "127.0.0.1";
        return URI.create("http://" + host + ":" + port);
    }
}
