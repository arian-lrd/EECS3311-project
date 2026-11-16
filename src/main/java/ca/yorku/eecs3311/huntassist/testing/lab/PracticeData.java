package ca.yorku.eecs3311.huntassist.testing.lab;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Deliberately flawed business routes over synthetic, instance-local state. Never deploy publicly. */
public final class PracticeData implements AutoCloseable {
    private static final int MAX_SESSIONS = 128;
    private final Map<String, Account> accounts = new LinkedHashMap<>();
    private final Map<Integer, Invoice> invoices = new LinkedHashMap<>();
    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final Map<String, String> pending = new LinkedHashMap<>();
    private final Map<String, String> virtualFiles = Map.of(
            "/virtual/public/welcome.txt", "Welcome to Harbor Desk. All documents are synthetic.\n",
            "/virtual/private/payroll.txt", "SYNTHETIC PAYROLL — Bob: 7200 demo credits; Alice: 6800 demo credits.\n");
    private final String jdbcUrl = "jdbc:h2:mem:practice_" + UUID.randomUUID().toString().replace("-", "");
    private final String readerPassword = UUID.randomUUID().toString();
    private final Connection keeper;

    public PracticeData() {
        try {
            keeper = DriverManager.getConnection(jdbcUrl, "sa", "");
            try (var statement = keeper.createStatement()) {
                statement.execute("CREATE TABLE products(id INT PRIMARY KEY, name VARCHAR(100), category VARCHAR(30), published BOOLEAN)");
                statement.execute("CREATE USER lab_reader PASSWORD '" + readerPassword + "'");
                statement.execute("GRANT SELECT ON products TO lab_reader");
            }
            reset();
        } catch (SQLException failure) {
            throw new IllegalStateException("The isolated practice catalog could not start.", failure);
        }
    }

    public synchronized void reset() {
        accounts.clear(); invoices.clear(); sessions.clear(); pending.clear();
        accounts.put("alice", new Account("alice", "lab-alice", "Alice Chen"));
        accounts.put("bob", new Account("bob", "lab-bob", "Bob Rivera"));
        invoices.put(1001, new Invoice(1001, "alice", 129, "Alice's studio subscription"));
        invoices.put(1002, new Invoice(1002, "bob", 249, "Bob's private team invoice"));
        try (var statement = keeper.createStatement()) {
            statement.executeUpdate("DELETE FROM products");
            statement.executeUpdate("INSERT INTO products VALUES (1,'Studio notebook','stationery',TRUE),"
                    + "(2,'Travel mug','accessories',TRUE),(3,'Unreleased prototype','internal',FALSE)");
        } catch (SQLException failure) {
            throw new IllegalStateException("The isolated practice catalog could not reset.", failure);
        }
    }

    public synchronized boolean handle(HttpExchange e) throws IOException {
        String path = e.getRequestURI().getPath();
        switch (path) {
            case "/practice/login" -> login(e);
            case "/practice/mfa" -> mfa(e);
            case "/practice/logout" -> logout(e);
            case "/practice/account" -> account(e);
            case "/practice/api/invoices", "/practice/api/safe/invoices" -> invoice(e, path.contains("/safe/"), false);
            case "/practice/api/invoices/update", "/practice/api/safe/invoices/update" -> invoice(e, path.contains("/safe/"), true);
            case "/practice/api/profile", "/practice/api/safe/profile" -> profile(e, path.contains("/safe/"));
            case "/practice/api/preferences", "/practice/api/safe/preferences" -> preferences(e, path.contains("/safe/"));
            case "/practice/catalog", "/practice/safe/catalog" -> catalog(e, path.contains("/safe/"));
            case "/practice/files" -> files(e);
            case "/practice/download", "/practice/safe/download" -> download(e, path.contains("/safe/"));
            default -> { return false; }
        }
        return true;
    }

    private void login(HttpExchange e) throws IOException {
        if (e.getRequestMethod().equals("GET")) {
            LabWeb.page(e, 200, "Sign in to Harbor Desk", """
                    <section class="split"><div><p class="eyebrow">YOUR WORKSPACE</p><h1>Welcome back.</h1>
                    <p>Switch between two fictional customers to explore ownership and access.</p>
                    <p class="notice">Alice: <code>alice / lab-alice</code><br>Bob: <code>bob / lab-bob</code><br>Demo verification code: <code>123456</code></p></div>
                    <form class="panel" method="post" action="/practice/login"><h2>Sign in</h2>
                    <label>Username<input name="username" autocomplete="username" required></label>
                    <label>Password<input type="password" name="password" autocomplete="current-password" required></label>
                    <button type="submit">Continue</button></form></section>
                    """);
            return;
        }
        if (!LabWeb.method(e, "POST")) return;
        Map<String, String> fields = LabWeb.form(e);
        Account user = accounts.get(fields.get("username"));
        if (user == null || !user.password.equals(fields.get("password"))) {
            LabWeb.page(e, 401, "Sign-in failed", "<h1>Check the demo credentials</h1><p><a href='/practice/login'>Try again</a></p>");
            return;
        }
        if (pending.size() >= MAX_SESSIONS) pending.remove(pending.keySet().iterator().next());
        String token = UUID.randomUUID().toString();
        pending.put(token, user.username);
        cookie(e, "practice_pending", token);
        LabWeb.redirect(e, "/practice/mfa");
    }

    private void mfa(HttpExchange e) throws IOException {
        String token = cookieValue(e, "practice_pending");
        String username = pending.get(token);
        if (username == null) { LabWeb.redirect(e, "/practice/login"); return; }
        if (e.getRequestMethod().equals("GET")) {
            LabWeb.page(e, 200, "Verify your sign-in", """
                    <section class="panel"><p class="eyebrow">STEP 2 OF 2</p><h1>Verify your sign-in</h1>
                    <p>This synthetic second step uses <code>123456</code>. Nothing is emailed or sent by SMS.</p>
                    <form method="post" action="/practice/mfa"><label>Verification code<input name="code" inputmode="numeric" autocomplete="one-time-code" required></label>
                    <button type="submit">Open workspace</button></form></section>
                    """);
            return;
        }
        if (!LabWeb.method(e, "POST")) return;
        if (!"123456".equals(LabWeb.form(e).get("code"))) {
            LabWeb.text(e, 401, "Use the synthetic verification code 123456."); return;
        }
        pending.remove(token);
        if (sessions.size() >= MAX_SESSIONS) sessions.remove(sessions.keySet().iterator().next());
        String session = UUID.randomUUID().toString();
        sessions.put(session, new Session(username, UUID.randomUUID().toString()));
        cookie(e, "practice_session", session);
        e.getResponseHeaders().add("Set-Cookie", "practice_pending=; Path=/practice; Max-Age=0; HttpOnly; SameSite=Lax");
        LabWeb.redirect(e, "/practice/account");
    }

    private void logout(HttpExchange e) throws IOException {
        if (!LabWeb.method(e, "POST")) return;
        sessions.remove(cookieValue(e, "practice_session"));
        e.getResponseHeaders().add("Set-Cookie", "practice_session=; Path=/practice; Max-Age=0; HttpOnly; SameSite=Lax");
        LabWeb.redirect(e, "/practice/login");
    }

    private void account(HttpExchange e) throws IOException {
        if (!LabWeb.method(e, "GET")) return;
        Session session = sessions.get(cookieValue(e, "practice_session"));
        if (session == null) { LabWeb.redirect(e, "/practice/login"); return; }
        Account user = accounts.get(session.username());
        int ownId = user.username.equals("alice") ? 1001 : 1002;
        String body = "<p class='eyebrow'>CUSTOMER WORKSPACE</p><h1>Hello, " + LabWeb.escape(user.displayName) + ".</h1>"
                + "<p>Signed in as <strong>" + user.username + "</strong> · role: <strong>" + LabWeb.escape(user.role)
                + "</strong> · digest: <strong>" + LabWeb.escape(user.digest) + "</strong></p>"
                + "<div class='card-grid'><section class='panel'><h2>Your invoices</h2><p>Invoice " + ownId + " belongs to you. The other customer owns " + (ownId == 1001 ? 1002 : 1001) + ".</p>"
                + "<p><a href='/practice/api/invoices?id=" + ownId + "'>Open invoice JSON</a> · <a href='/practice/api/safe/invoices?id=" + ownId + "'>Ownership-checked version</a></p>"
                + "<form method='post' action='/practice/api/invoices/update'><label>Invoice ID<input name='id' value='" + ownId + "'></label>"
                + "<label>Invoice note<input name='note' value='Updated delivery note' maxlength='512'></label><button>Save invoice note</button></form></section>"
                + "<section class='panel'><h2>Profile settings</h2><form method='post' action='/practice/api/profile'>"
                + "<label>Display name<input name='displayName' value='" + LabWeb.escape(user.displayName) + "' maxlength='100'></label><button>Save profile</button></form>"
                + "<p class='muted'>The API accepts form fields. Compare it with <code>/practice/api/safe/profile</code>.</p></section>"
                + "<section class='panel'><h2>Digest preferences</h2><form method='post' action='/practice/api/preferences'>"
                + "<label>Digest frequency<select name='digest'><option>weekly</option><option>daily</option><option>off</option></select></label><button>Update digest</button></form>"
                + "<h3>Protected version</h3><form method='post' action='/practice/api/safe/preferences'>"
                + "<input type='hidden' name='csrf' value='" + session.csrf() + "'><label>Digest frequency<select name='digest'><option>weekly</option><option>daily</option><option>off</option></select></label>"
                + "<button>Update with CSRF validation</button></form></section></div>"
                + "<form method='post' action='/practice/logout'><button class='secondary'>Sign out</button></form>";
        LabWeb.page(e, 200, "Your Harbor Desk workspace", body);
    }

    private void invoice(HttpExchange e, boolean safe, boolean update) throws IOException {
        if (!LabWeb.method(e, update ? "POST" : "GET")) return;
        Session session = requireSession(e); if (session == null) return;
        Map<String, String> fields = update ? LabWeb.form(e) : LabWeb.query(e);
        Invoice invoice;
        try { invoice = invoices.get(Integer.parseInt(fields.getOrDefault("id", "0"))); }
        catch (NumberFormatException invalid) { invoice = null; }
        if (invoice == null) { LabWeb.json(e, 404, Map.of("error", "Invoice not found")); return; }
        // INTENTIONAL IDOR: the vulnerable branch verifies login but not object ownership.
        if (safe && !invoice.owner.equals(session.username())) {
            LabWeb.json(e, 403, Map.of("error", "This invoice belongs to another customer")); return;
        }
        if (update) {
            String note = fields.getOrDefault("note", "");
            if (note.length() > 512) { LabWeb.text(e, 400, "Use at most 512 characters."); return; }
            invoice.note = note;
        }
        LabWeb.json(e, 200, Map.of("id", invoice.id, "owner", invoice.owner, "total", invoice.total, "note", invoice.note));
    }

    private void profile(HttpExchange e, boolean safe) throws IOException {
        if (!e.getRequestMethod().equals("GET") && !LabWeb.method(e, "POST")) return;
        Session session = requireSession(e); if (session == null) return;
        Account user = accounts.get(session.username());
        if (e.getRequestMethod().equals("POST")) {
            Map<String, String> fields = LabWeb.form(e);
            String name = fields.getOrDefault("displayName", user.displayName);
            if (name.length() > 100) { LabWeb.text(e, 400, "Use at most 100 characters."); return; }
            if (safe && fields.containsKey("role")) {
                LabWeb.json(e, 400, Map.of("error", "role is not an editable profile field")); return;
            }
            user.displayName = name;
            // INTENTIONAL MASS ASSIGNMENT: a client can overwrite an authorization property.
            if (!safe && fields.containsKey("role")) {
                String role = fields.get("role");
                if (!List.of("member", "admin").contains(role)) { LabWeb.text(e, 400, "Unknown demo role."); return; }
                user.role = role;
            }
        }
        LabWeb.json(e, 200, Map.of("username", user.username, "displayName", user.displayName,
                "role", user.role, "canViewDemoAdminPanel", user.role.equals("admin")));
    }

    private void preferences(HttpExchange e, boolean safe) throws IOException {
        if (!LabWeb.method(e, "POST")) return;
        Session session = requireSession(e); if (session == null) return;
        Map<String, String> fields = LabWeb.form(e);
        if (safe && (!session.csrf().equals(fields.get("csrf"))
                || !LabWeb.origin(e).toASCIIString().equals(e.getRequestHeaders().getFirst("Origin")))) {
            LabWeb.json(e, 403, Map.of("error", "The CSRF token and same-origin request are required")); return;
        }
        String digest = fields.getOrDefault("digest", "weekly");
        if (!List.of("weekly", "daily", "off").contains(digest)) { LabWeb.text(e, 400, "Unknown digest frequency."); return; }
        accounts.get(session.username()).digest = digest;
        LabWeb.json(e, 200, Map.of("username", session.username(), "digest", digest));
    }

    private void catalog(HttpExchange e, boolean safe) throws IOException {
        if (!LabWeb.method(e, "GET")) return;
        String category = LabWeb.query(e).getOrDefault("category", "stationery");
        if (category.length() > 200 || category.contains(";")) {
            LabWeb.text(e, 400, "Use one bounded catalog expression; stacked statements are disabled."); return;
        }
        List<Map<String, Object>> products = new ArrayList<>();
        // This connection has SELECT privilege only. Injection can expose synthetic hidden rows,
        // but cannot create Java aliases, access files, execute commands, or modify schema/data.
        try (Connection reader = DriverManager.getConnection(jdbcUrl, "lab_reader", readerPassword)) {
            String sql = safe ? "SELECT id,name,category,published FROM products WHERE category=? AND published=TRUE"
                    : "SELECT id,name,category,published FROM products WHERE category='" + category + "' AND published=TRUE";
            try (var statement = reader.prepareStatement(sql)) {
                statement.setQueryTimeout(1); statement.setMaxRows(20);
                if (safe) statement.setString(1, category);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) products.add(Map.of("id", rows.getInt(1), "name", rows.getString(2),
                            "category", rows.getString(3), "published", rows.getBoolean(4)));
                }
            }
        } catch (SQLException invalid) {
            LabWeb.page(e, 400, "Catalog search", "<h1>The catalog query could not be completed</h1><p>The synthetic query parser rejected this input.</p>"); return;
        }
        StringBuilder body = new StringBuilder("<p class='eyebrow'>HARBOR DESK GOODS</p><h1>The studio catalog</h1>")
                .append("<p>Browse thoughtful tools for your workspace. Published collections: stationery and accessories.</p>")
                .append("<form class='panel' method='get' action='").append(safe ? "/practice/safe/catalog" : "/practice/catalog")
                .append("'><label>Category<input name='category' value='").append(LabWeb.escape(category)).append("'></label><button>Browse collection</button></form>")
                .append("<div class='table-wrap'><table><thead><tr><th>Product</th><th>Category</th><th>Published</th></tr></thead><tbody>");
        for (var product : products) body.append("<tr><td>").append(LabWeb.escape((String) product.get("name")))
                .append("</td><td>").append(LabWeb.escape((String) product.get("category")))
                .append("</td><td>").append(product.get("published")).append("</td></tr>");
        body.append("</tbody></table></div><p>").append(products.size()).append(" products returned.</p><p><a href='/practice/")
                .append(safe ? "catalog" : "safe/catalog").append("'>Open the ").append(safe ? "vulnerable" : "parameterized")
                .append(" version</a></p>");
        LabWeb.page(e, 200, "Studio catalog", body.toString());
    }

    private void files(HttpExchange e) throws IOException {
        if (!LabWeb.method(e, "GET")) return;
        LabWeb.page(e, 200, "Resource library", """
                <p class="eyebrow">TEAM RESOURCES</p><h1>Made to share.</h1><p>A small virtual document library for the Harbor Desk team.</p>
                <section class="panel"><h2>Welcome pack</h2><p>Everything you need to find your feet.</p>
                <p><a class="button" href="/practice/download?name=welcome.txt">Read welcome.txt</a></p>
                <form method="get" action="/practice/download"><label>Document name<input name="name" value="welcome.txt"></label><button>Open document</button></form>
                <p><a href="/practice/safe/download?name=welcome.txt">Open the confined version</a></p></section>
                """);
    }

    private void download(HttpExchange e, boolean safe) throws IOException {
        if (!LabWeb.method(e, "GET")) return;
        String name = LabWeb.query(e).getOrDefault("name", "welcome.txt");
        if (name.length() > 200 || name.indexOf('\0') >= 0) { LabWeb.text(e, 400, "Invalid virtual document name."); return; }
        // Pure path arithmetic over this fixed map; there is no filesystem read anywhere here.
        String resolved = Path.of("/virtual/public").resolve(name).normalize().toString();
        if (safe && !resolved.startsWith("/virtual/public/")) {
            LabWeb.text(e, 403, "Document must remain within the public library."); return;
        }
        String content = virtualFiles.get(resolved);
        LabWeb.text(e, content == null ? 404 : 200, content == null ? "Virtual document not found." : content);
    }

    private Session requireSession(HttpExchange e) throws IOException {
        Session session = sessions.get(cookieValue(e, "practice_session"));
        if (session == null) LabWeb.json(e, 401, Map.of("error", "Sign in with a demo account first", "login", "/practice/login"));
        return session;
    }

    private static String cookieValue(HttpExchange e, String name) {
        String header = e.getRequestHeaders().getFirst("Cookie");
        if (header != null) for (String item : header.split(";")) {
            String[] pair = item.strip().split("=", 2);
            if (pair.length == 2 && pair[0].equals(name)) return pair[1];
        }
        return "";
    }

    private static void cookie(HttpExchange e, String name, String value) {
        e.getResponseHeaders().add("Set-Cookie", name + "=" + value + "; Path=/practice; HttpOnly; SameSite=Lax");
    }

    @Override public synchronized void close() {
        sessions.clear(); pending.clear(); accounts.clear(); invoices.clear();
        try { keeper.close(); } catch (SQLException ignored) { /* In-memory database disappears with its last connection. */ }
    }

    private record Session(String username, String csrf) {}
    private static final class Account {
        final String username, password;
        String displayName, role = "member", digest = "weekly";
        Account(String username, String password, String displayName) {
            this.username = username; this.password = password; this.displayName = displayName;
        }
    }
    private static final class Invoice {
        final int id, total;
        final String owner;
        String note;
        Invoice(int id, String owner, int total, String note) {
            this.id = id; this.owner = owner; this.total = total; this.note = note;
        }
    }
}
