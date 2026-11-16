package ca.yorku.eecs3311.huntassist.testing.lab;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** Composes the practice application; all mutable records are disposable, synthetic lab data. */
public final class PracticeSite implements AutoCloseable {
    public record Challenge(String family, String title, String route, String control, String expected) {}
    private static final List<Challenge> CHALLENGES = List.of(
            new Challenge("XSS", "Search results", "/practice/search?q=hello", "/practice/safe/search?q=hello", "HTML markup is reflected without output encoding; the fixed page renders it as text."),
            new Challenge("XSS", "Filter attribute", "/practice/filter?q=hello", "/practice/safe/search?q=hello", "The query reaches a double-quoted HTML attribute."),
            new Challenge("XSS", "JavaScript preview", "/practice/preview?q=hello", "/practice/csp?q=hello", "The query reaches a single-quoted JavaScript string."),
            new Challenge("XSS", "Live DOM preview", "/practice/live#hello", "/practice/safe/live#hello", "The fragment reaches an HTML sink after the document loads; the fixed page uses textContent."),
            new Challenge("XSS", "Draft editor", "/practice/textarea?q=hello", "", "The query reaches textarea content without escaping the element boundary."),
            new Challenge("XSS", "POST search", "/practice/post-search", "", "A classic form reflects searchQuery in its immediate POST response."),
            new Challenge("XSS", "Community messages", "/practice/board", "/practice/safe/board", "A stored message executes when another browser visits the board; the fixed view escapes it."),
            new Challenge("Discovery", "Dynamic search", "/practice/dynamic", "", "A same-origin GET API inserts a search form into the rendered page."),
            new Challenge("IDOR", "Read another invoice", "/practice/api/invoices?id=1002", "/practice/api/safe/invoices?id=1002", "Signed in as Alice, invoice 1002 belongs to Bob. Vulnerable read returns it; fixed read returns 403."),
            new Challenge("IDOR", "Change another invoice", "/practice/account", "", "The vulnerable update trusts the supplied invoice id; the fixed update checks ownership."),
            new Challenge("Mass assignment", "Account role", "/practice/account", "", "The vulnerable profile endpoint accepts a role field; the fixed endpoint only accepts editable profile fields."),
            new Challenge("CSRF", "Preferences", "/practice/account", "", "The vulnerable preference endpoint accepts writes without a CSRF check; the fixed route verifies origin and token."),
            new Challenge("SQL injection", "Catalog filter", "/practice/catalog?category=stationery", "/practice/safe/catalog?category=stationery", "The vulnerable SQL concatenates the category; the fixed query binds it as data."),
            new Challenge("Path traversal", "Document downloads", "/practice/download?name=welcome.txt", "/practice/safe/download?name=welcome.txt", "Traverse the virtual public directory to reach synthetic private files. No real files are accessible.")
    );

    private final PracticeData data = new PracticeData();
    private final PracticeXss xss = new PracticeXss();
    private final boolean focusXss;
    private volatile String resetToken = UUID.randomUUID().toString();

    public PracticeSite() { this(false); }

    public PracticeSite(boolean focusXss) { this.focusXss = focusXss; }

    public void handle(HttpExchange exchange) throws IOException {
        exchange.setAttribute("huntassist.focusXss", focusXss);
        try (exchange) {
            try {
                route(exchange);
            } catch (IllegalArgumentException invalid) {
                LabWeb.text(exchange, 400, "The lab could not read this input. Check the form encoding and field lengths.");
            }
        }
    }

    private void route(HttpExchange exchange) throws IOException {
            String host = exchange.getRequestHeaders().getFirst("Host");
            int port = exchange.getLocalAddress().getPort();
            if (host == null || !(host.equals("127.0.0.1:" + port) || host.equals("localhost:" + port))) {
                LabWeb.text(exchange, 403, "Open this local lab through 127.0.0.1 or localhost.");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/practice") || path.equals("/practice/")) {
                if (LabWeb.method(exchange, "GET")) LabWeb.page(exchange, 200, "Welcome", home());
            } else if (path.equals("/practice/guide")) {
                if (LabWeb.method(exchange, "GET")) LabWeb.page(exchange, 200, "Lab guide", guide());
            } else if (path.equals("/practice/manifest.json")) {
                if (LabWeb.method(exchange, "GET")) LabWeb.json(exchange, 200, CHALLENGES);
            } else if (path.equals("/practice/reset")) {
                reset(exchange);
            } else if (path.equals("/practice/assets/practice.css") || path.equals("/practice/assets/practice.js")) {
                if (!LabWeb.method(exchange, "GET")) return;
                String name = path.substring(path.lastIndexOf('/') + 1);
                try (var resource = PracticeSite.class.getResourceAsStream("/lab/" + name)) {
                    if (resource == null) LabWeb.text(exchange, 404, "Asset not found.");
                    else LabWeb.send(exchange, 200, name.endsWith(".css") ? "text/css; charset=UTF-8"
                            : "text/javascript; charset=UTF-8", new String(resource.readAllBytes(), StandardCharsets.UTF_8));
                }
            } else if (!xss.handle(exchange) && !data.handle(exchange)) {
                LabWeb.page(exchange, 404, "Page not found", "<section class='panel'><h1>That page isn't here.</h1><a href='/practice/'>Back to Harbor Desk</a></section>");
            }
    }

    private String home() {
        return """
                <section class="hero home-hero"><div><p class="eyebrow">YOUR WORKSPACE, WITH A FEW LOOSE ENDS</p>
                <h1>Welcome to<br>Harbor Desk.</h1>
                <p class="lede">A small customer portal with a big testing surface. Browse the catalog, search your workspace,
                share a note, or follow an invoice. Every record here is fictional.</p>
                <div class="actions"><a class="button" href="/practice/xss">Explore the website <span aria-hidden="true">→</span></a>
                <a class="button secondary" href="/practice/guide">Open the lab guide</a></div></div>
                <aside class="panel"><p class="eyebrow">PRACTICE ENVIRONMENT / 01</p><h2>Built to be investigated.</h2>
                <p>Real requests. Two customer accounts. Deliberate mistakes and fixed counterparts to compare.</p>
                <div class="stats"><div class="stat"><strong>6</strong><span>Bug families</span></div>
                <div class="stat"><strong>2</strong><span>Test accounts</span></div>
                <div class="stat"><strong>∞</strong><span>Fresh starts</span></div></div>
                <p class="small muted">Your changes live in memory. Restart the lab or reset its data to start again.</p></aside></section>
                <section><div class="section-heading"><div><p class="eyebrow">PICK A PLACE TO START</p><h2>Inside the workspace</h2></div>
                <span class="badge">All systems are fictional</span></div>
                <div class="card-grid">
                <a class="card" href="/practice/search"><span class="eyebrow">01 / DISCOVER</span><h3>Workspace search</h3><p>Find documents and try the search, filter, and preview tools.</p><span class="card-link">Search the workspace →</span></a>
                <a class="card" href="/practice/account"><span class="eyebrow">02 / YOUR ACCOUNT</span><h3>Invoices &amp; settings</h3><p>Sign in as a customer. Follow records across account boundaries.</p><span class="card-link">Open account →</span></a>
                <a class="card" href="/practice/catalog"><span class="eyebrow">03 / BROWSE</span><h3>Supply catalog</h3><p>A simple catalog backed by a disposable database.</p><span class="card-link">Browse supplies →</span></a>
                <a class="card" href="/practice/board"><span class="eyebrow">04 / CONNECT</span><h3>Community board</h3><p>Leave a message, then return from a second browser session.</p><span class="card-link">Visit the board →</span></a>
                <a class="card" href="/practice/dynamic"><span class="eyebrow">05 / LIVE DATA</span><h3>Dynamic tools</h3><p>Discover a form that arrives through a same-origin API.</p><span class="card-link">Load dynamic search →</span></a>
                <a class="card" href="/practice/files"><span class="eyebrow">06 / DOCUMENTS</span><h3>Document library</h3><p>Explore a virtual file tree with public and private records.</p><span class="card-link">Open library →</span></a>
                </div></section>
                <section class="panel split"><div><p class="eyebrow">READY FOR HUNTASSIST</p><h2>Start with one page.</h2>
                <p>Use the XSS area as your scan's starting page. The lab guide lists the expected findings and controls.</p></div>
                <div><a class="button" href="/practice/xss">Open XSS starting page</a><p class="small muted">IDOR and the other families are also ready for manual/Burp testing. HuntAssist currently automates XSS.</p></div></section>
                """;
    }

    private String guide() {
        StringBuilder cards = new StringBuilder();
        for (Challenge challenge : CHALLENGES) {
            cards.append("<article class='card'><span class='tag'>").append(LabWeb.escape(challenge.family()))
                    .append("</span><h3>").append(LabWeb.escape(challenge.title())).append("</h3><p>")
                    .append(LabWeb.escape(challenge.expected())).append("</p><a href='")
                    .append(LabWeb.escape(challenge.route())).append("'>Open exercise →</a>");
            if (!challenge.control().isBlank()) cards.append(" · <a href='")
                    .append(LabWeb.escape(challenge.control())).append("'>Fixed/control page</a>");
            cards.append("</article>");
        }
        return """
                <section class="hero"><div><p class="eyebrow">THE ANSWER KEY</p><h1>Your testing playground.</h1>
                <p class="lede">Use these known outcomes to measure findings and false positives. The catalog below is ground truth for the lab, not an automatic scanner score.</p></div></section>
                <section class="panel"><h2>Two customers, two sets of records</h2><div class="table-wrap"><table>
                <thead><tr><th>Customer</th><th>Username</th><th>Password</th><th>MFA code</th><th>Own invoice</th></tr></thead>
                <tbody><tr><td>Alice</td><td>alice</td><td>lab-alice</td><td>123456</td><td>1001</td></tr>
                <tr><td>Bob</td><td>bob</td><td>lab-bob</td><td>123456</td><td>1002</td></tr></tbody></table></div>
                <p><a class="button" href="/practice/login">Sign in</a> Use separate browser profiles to keep the accounts apart.</p></section>
                <section class="card-grid">%s</section>
                <section class="panel"><h2>Start again</h2><p>Reset messages, invoices, profiles, preferences, sessions, and the synthetic catalog. Both accounts return to their initial state.</p>
                <form method="post" action="/practice/reset"><input type="hidden" name="token" value="%s"><button type="submit">Reset lab data</button></form>
                <p class="small muted">The lab binds to this computer only. There are no real customer records, filesystem downloads, or external services.</p>
                <a href="/practice/manifest.json">Machine-readable exercise list</a></section>
                """.formatted(cards, resetToken);
    }

    private synchronized void reset(HttpExchange exchange) throws IOException {
        if (!LabWeb.method(exchange, "POST")) return;
        if (!resetToken.equals(LabWeb.form(exchange).get("token"))) {
            LabWeb.text(exchange, 403, "Open the lab guide to reset this instance.");
            return;
        }
        data.reset();
        xss.reset();
        resetToken = UUID.randomUUID().toString();
        LabWeb.redirect(exchange, "/practice/guide");
    }

    @Override public void close() { data.close(); }
}
