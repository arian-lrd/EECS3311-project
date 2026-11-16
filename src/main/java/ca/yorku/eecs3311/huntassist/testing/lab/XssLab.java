package ca.yorku.eecs3311.huntassist.testing.lab;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Deliberately vulnerable, synthetic fixtures. Binds only to IPv4 loopback and stores no user data. */
public final class XssLab implements AutoCloseable {
    private final HttpServer server;
    private final PracticeSite practice;
    private final ExecutorService executor = Executors.newFixedThreadPool(4);

    public XssLab(int port) throws IOException {
        this(port, false);
    }

    public XssLab(int port, boolean focusXss) throws IOException {
        if (port < 0 || port > 65535) throw new IllegalArgumentException("Choose a valid local lab port.");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        try { practice = new PracticeSite(focusXss); }
        catch (RuntimeException failure) { server.stop(0); executor.shutdownNow(); throw failure; }
        server.setExecutor(executor);
        server.createContext("/practice", practice::handle);
        server.createContext("/", this::handle);
        server.start();
    }

    public URI baseUri() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if (exchange.getRequestMethod().equals("POST") && path.equals("/post-reflect")) {
                byte[] bytes = exchange.getRequestBody().readNBytes(12_001);
                if (bytes.length > 12_000) { send(exchange, 413, "Test input is too long."); return; }
                String rawBody = new String(bytes, StandardCharsets.UTF_8);
                Map<String,String> form = query(rawBody);
                String value = form.getOrDefault("searchQuery", "hello");
                send(exchange, 200, "<!doctype html><html><body><h1>POST search result</h1>"
                        + "<pre id=request-body>" + escape(rawBody) + "</pre>"
                        + "<div id=reflection>" + value + "</div></body></html>");
                return;
            }
            if (!exchange.getRequestMethod().equals("GET")) {
                send(exchange, 405, "Unsupported synthetic fixture method.");
                return;
            }
            Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
            String value = query.getOrDefault("q", "hello");
            if (value.length() > 12000) { send(exchange, 413, "Test input is too long."); return; }
            String body;
            switch (path) {
                case "/", "/fixtures" -> body = """
                        <h1>HuntAssist local XSS lab</h1>
                        <p>This deliberately vulnerable app contains synthetic data and listens only on 127.0.0.1.</p>
                        <p><a href="/practice/">Open Harbor Desk: the full practice website with XSS, IDOR, and more</a></p>
                        <ul><li><a href="/auto">One-click automatic scan fixture</a></li>
                        <li><a href="/crawl-start">Bounded crawl fixture</a></li>
                        <li><a href="/api-page">API-rendered input fixture</a></li>
                        <li><a href="/post-search">Low-risk POST form fixture</a></li>
                        <li><a href="/discover?direct=hello#fixture">Automatic discovery coverage fixture</a></li>
                        <li><a href="/reflect?q=hello">Reflected HTML</a></li>
                        <li><a href="/escaped?q=hello">Escaped control</a></li>
                        <li><a href="/attribute?q=hello">Attribute context</a></li>
                        <li><a href="/script?q=hello">Script string context</a></li>
                        <li><a href="/script-double?q=hello">Double-quoted script string context</a></li>
                        <li><a href="/template?q=hello">Template literal context</a></li>
                        <li><a href="/select?q=hello">Select/option text context</a></li>
                        <li><a href="/textarea?q=hello">Textarea text context</a></li>
                        <li><a href="/comment?q=hello">HTML comment context</a></li>
                        <li><a href="/style?q=hello">Style raw-text context</a></li>
                        <li><a href="/script-data?q=hello">Script-data context</a></li>
                        <li><a href="/dom#hello">DOM fragment</a></li>
                        <li><a href="/csp?q=hello">CSP-protected control</a></li></ul>
                        """;
                case "/discover" -> body = """
                        <h1>Automatic XSS input discovery</h1>
                        <form method="get" action="/reflect">
                          <label>Search <input name="q" value="hello"></label>
                          <input type="hidden" name="view" value="compact">
                          <input type="password" name="password" value="synthetic-secret">
                          <input type="file" name="upload">
                          <button type="submit">Search</button>
                        </form>
                        <form action="/attribute">
                          <input name="term" value="hello">
                          <input name="duplicate" value="one">
                          <input name="duplicate" value="two">
                        </form>
                        <form method="post" action="/reflect"><input name="postOnly" value="ignored"></form>
                        <a href="/script?q=hello">Script query</a>
                        <a href="/select?q=hello">Select query</a>
                        <a href="/textarea?q=hello">Textarea query</a>
                        <a href="/comment?q=hello">Comment query</a>
                        <a href="/style?q=hello">Style query</a>
                        <a href="/logout?q=hello">State-changing path control</a>
                        <a href="/profile?action=delete">State-changing query control</a>
                        <a href="https://example.invalid/?q=hello">Cross-origin control</a>
                        <a href="/reflect?duplicate=one&amp;duplicate=two">Repeated query control</a>
                        """;
                case "/reflect" -> body = "<h1>Search result</h1><div id=reflection>" + value + "</div>";
                case "/auto" -> body = """
                        <h1>One-click automatic scan fixture</h1>
                        <form method="get" action="/reflect">
                          <label>Search <input name="q" value="hello"></label>
                          <button type="submit">Search</button>
                        </form>
                        """;
                case "/crawl-start" -> body = """
                        <h1>Bounded crawl start</h1>
                        <a href="/crawl-child#fixture">Continue to the synthetic child page</a>
                        <a href="/logout">State-changing path control</a>
                        <a href="/fixture.pdf">Non-HTML asset control</a>
                        """;
                case "/crawl-child" -> body = """
                        <h1>Bounded crawl child</h1>
                        <form method="get" action="/reflect">
                          <label>Discovered search <input name="q" value="hello"></label>
                        </form>
                        <a href="/crawl-start">Cycle control</a>
                        """;
                case "/api-page" -> body = """
                        <h1>API-rendered input</h1>
                        <div id="api-form"></div>
                        <script>
                          fetch('/api-form').then(response => response.text())
                            .then(html => document.getElementById('api-form').innerHTML = html);
                        </script>
                        """;
                case "/api-form" -> {
                    send(exchange, 200, "<form method=\"get\" action=\"/reflect\"><input name=\"q\" value=\"hello\"></form>");
                    return;
                }
                case "/post-search" -> body = """
                        <h1>POST search fixture</h1>
                        <form method="post" action="/post-reflect" aria-label="Search preview">
                          <input type="hidden" name="csrfToken" value="synthetic-csrf">
                          <label>Search query <input name="searchQuery" value="hello"></label>
                          <button type="submit">Search</button>
                        </form>
                        """;
                case "/post-risky" -> body = """
                        <h1>Risky POST classification control</h1>
                        <form id="sendEmail" method="post" action="/post-reflect" aria-label="Search preview">
                          <input type="hidden" name="csrfToken" value="synthetic-csrf">
                          <input type="search" name="searchQuery" value="hello">
                          <button type="submit">Search</button>
                        </form>
                        """;
                case "/escaped" -> body = "<h1>Escaped search result</h1><div id=reflection>" + escape(value) + "</div>";
                case "/attribute" -> body = "<h1>Attribute context</h1><input value=\"" + value + "\">";
                case "/script" -> body = "<h1>Script string context</h1><script>const search='" + value + "';</script>";
                case "/script-double" -> body = "<h1>Double-quoted script string context</h1><script>const search=\"" + value + "\";</script>";
                case "/template" -> body = "<h1>Template literal context</h1><script>const search=`" + value + "`;</script>";
                case "/select" -> body = "<h1>Select option context</h1><select><option>" + value + "</option></select>";
                case "/textarea" -> body = "<h1>Textarea context</h1><textarea>" + value + "</textarea>";
                case "/comment" -> body = "<h1>HTML comment context</h1><!--" + value + "-->";
                case "/style" -> body = "<h1>Style raw-text context</h1><style>.fixture{color:" + value + "}</style><div class=fixture>fixture</div>";
                case "/script-data" -> body = "<h1>Script-data context</h1><script>/*" + value + "*/</script>";
                case "/dom" -> body = """
                        <h1>DOM fragment rendering</h1><div id=reflection></div>
                        <script>document.getElementById('reflection').innerHTML=decodeURIComponent(location.hash.slice(1));</script>
                        """;
                case "/csp" -> {
                    exchange.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'; script-src 'none'; base-uri 'none'");
                    body = "<h1>CSP-protected reflection</h1><div id=reflection>" + value + "</div>";
                }
                case "/no-reflection" -> body = "<h1>No reflection</h1><p>The supplied query is not rendered.</p>";
                case "/authenticated" -> {
                    if (!"Bearer synthetic-lab-session".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                        send(exchange, 401, "Synthetic lab session required."); return;
                    }
                    body = "<h1>Synthetic authenticated page</h1><div>" + value + "</div>";
                }
                case "/redirect" -> {
                    exchange.getResponseHeaders().set("Location", "/reflect?q=" + java.net.URLEncoder.encode(value, StandardCharsets.UTF_8));
                    send(exchange, 302, "Redirecting within this lab."); return;
                }
                default -> { send(exchange, 404, "Fixture not found."); return; }
            }
            send(exchange, 200, "<!doctype html><html><head><meta charset=\"utf-8\"><title>HuntAssist XSS lab</title></head><body>" + body + "</body></html>");
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> values = new LinkedHashMap<>();
        if (raw == null) return values;
        for (String entry : raw.split("&")) {
            String[] pair = entry.split("=", 2);
            try { values.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8), pair.length == 2
                    ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : ""); }
            catch (IllegalArgumentException ignored) { /* malformed test input has no value */ }
        }
        return values;
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    @Override public void close() { server.stop(0); executor.shutdownNow(); practice.close(); }

    public static void main(String[] args) throws Exception {
        int port = args.length == 0 ? 8787 : Integer.parseInt(args[0]);
        XssLab lab = new XssLab(port);
        Runtime.getRuntime().addShutdownHook(new Thread(lab::close));
        System.out.println("Harbor Desk practice website listening at " + lab.baseUri() + "/practice/");
        new java.util.concurrent.CountDownLatch(1).await();
    }
}
