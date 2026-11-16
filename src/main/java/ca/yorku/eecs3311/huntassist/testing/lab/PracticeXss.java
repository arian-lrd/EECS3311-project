package ca.yorku.eecs3311.huntassist.testing.lab;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Deliberately unsafe rendering for the isolated Harbor Desk training site. Never production code. */
public final class PracticeXss {
    private static final int MAX_MESSAGE_CHARS = 4_000;
    private static final int MAX_POSTS = 40;
    private static final String SEARCH_TOKEN = "practice-csrf-token";
    private final List<String> messages = new ArrayList<>();

    public PracticeXss() { reset(); }

    public synchronized void reset() {
        messages.clear();
        messages.add("The waterfront studio is ready for Friday's workshop. — Alice");
        messages.add("Updated the launch checklist and shared the mock invoice. — Bob");
    }

    public boolean handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/practice/board") || path.equals("/practice/safe/board")) {
            board(exchange, path.startsWith("/practice/safe/"));
            return true;
        }
        if (path.equals("/practice/post-search")) {
            postSearch(exchange);
            return true;
        }
        if (!List.of("/practice/xss", "/practice/search", "/practice/filter", "/practice/preview",
                "/practice/live", "/practice/safe/live", "/practice/safe/search", "/practice/csp",
                "/practice/dynamic", "/practice/api/search-form", "/practice/textarea").contains(path)) return false;
        if (!LabWeb.method(exchange, "GET")) return true;
        String value = LabWeb.query(exchange).getOrDefault("q", "workshop");
        if (value.length() > 8_192) {
            LabWeb.text(exchange, 413, "This training input is limited to 8192 characters.");
            return true;
        }
        switch (path) {
            case "/practice/xss" -> LabWeb.page(exchange, 200, "Search & collaboration", hub());
            case "/practice/search" -> search(exchange, value, false, false);
            case "/practice/safe/search" -> search(exchange, value, true, false);
            case "/practice/csp" -> search(exchange, value, false, true);
            case "/practice/filter" -> filter(exchange, value);
            case "/practice/preview" -> preview(exchange, value);
            case "/practice/textarea" -> textarea(exchange, value);
            case "/practice/live" -> live(exchange, false);
            case "/practice/safe/live" -> live(exchange, true);
            case "/practice/dynamic" -> dynamic(exchange);
            case "/practice/api/search-form" -> LabWeb.text(exchange, 200,
                    searchForm("/practice/search", "", "Search the workspace")
                            + "<p class='muted small'>This search control arrived through a GET API response.</p>");
            default -> throw new IllegalStateException("Unmapped practice route");
        }
        return true;
    }

    private static String hub() {
        return """
                <section class="hero compact"><p class="eyebrow">Workspace tools</p>
                  <h1>One workspace.<br>Many places to look.</h1>
                  <p class="lede">Find project notes, preview a message, and keep the team in the loop.
                    Each tool below provides a different input and rendering context for the practice lab.</p>
                </section>
                <div class="card-grid">
                  <a class="card feature-card" href="/practice/search"><span class="card-number">01 / HTML</span>
                    <h2>Workspace search</h2><p>Find notes and project updates across Harbor Desk.</p><span class="arrow">Open search →</span></a>
                  <a class="card feature-card" href="/practice/filter"><span class="card-number">02 / ATTRIBUTE</span>
                    <h2>Project filter</h2><p>Keep a saved filter in the search field.</p><span class="arrow">Filter projects →</span></a>
                  <a class="card feature-card" href="/practice/preview"><span class="card-number">03 / JAVASCRIPT</span>
                    <h2>Message preview</h2><p>Prepare a team announcement before sharing it.</p><span class="arrow">Preview message →</span></a>
                  <a class="card feature-card" href="/practice/live#Welcome"><span class="card-number">04 / DOM</span>
                    <h2>Live announcement</h2><p>A shareable preview powered by the URL fragment.</p><span class="arrow">Open live preview →</span></a>
                  <a class="card feature-card" href="/practice/post-search"><span class="card-number">05 / POST</span>
                    <h2>Archive search</h2><p>Search archived updates with a classic POST form.</p><span class="arrow">Search the archive →</span></a>
                  <a class="card feature-card" href="/practice/board"><span class="card-number">06 / STORED</span>
                    <h2>Team board</h2><p>Post a message that the next visitor can read.</p><span class="arrow">Visit the board →</span></a>
                  <a class="card feature-card" href="/practice/dynamic"><span class="card-number">07 / API RENDERED</span>
                    <h2>Connected search</h2><p>Load a search tool from the workspace API.</p><span class="arrow">Connect search →</span></a>
                  <a class="card feature-card" href="/practice/textarea"><span class="card-number">08 / TEXTAREA</span>
                    <h2>Draft editor</h2><p>Edit a prefilled draft in a multiline field.</p><span class="arrow">Edit a draft →</span></a>
                </div>
                <section class="panel control-panel"><div><p class="eyebrow">Comparison pages</p><h2>Check the controls, too.</h2>
                  <p class="muted">Compare execution with output encoding, DOM text rendering, and an enforced content policy.</p></div>
                  <div class="button-row"><a class="button secondary" href="/practice/safe/search">Escaped search</a>
                    <a class="button secondary" href="/practice/safe/live#Welcome">Safe live preview</a>
                    <a class="button secondary" href="/practice/csp">CSP search</a>
                    <a class="button secondary" href="/practice/safe/board">Escaped board</a></div>
                </section>
                """;
    }

    private static void search(HttpExchange exchange, String value, boolean safe, boolean csp) throws IOException {
        if (csp) exchange.getResponseHeaders().set("Content-Security-Policy",
                "default-src 'self'; script-src 'none'; frame-src 'none'; style-src 'self'; img-src 'self'; base-uri 'none'; object-src 'none'");
        String action = safe ? "/practice/safe/search" : csp ? "/practice/csp" : "/practice/search";
        String badge = safe ? "Encoded control" : csp ? "CSP control" : "Workspace search";
        LabWeb.page(exchange, 200, badge,
                heading("Discover", "Find your next idea.", "Search notes, projects, and team updates.")
                        + "<div class='split'><section class='panel'><span class='tag'>" + badge + "</span>"
                        + searchForm(action, value, "Search workspace")
                        + "<h2>Results for <span id='reflection'>" + (safe ? LabWeb.escape(value) : value)
                        + "</span></h2><div class='search-result'><span class='eyebrow'>PROJECT NOTE · 3 MIN READ</span>"
                        + "<h3>Building a better workshop</h3><p>Room plans, materials, and everything the team needs for a good session.</p></div>"
                        + "<div class='search-result'><span class='eyebrow'>TEAM UPDATE · YESTERDAY</span>"
                        + "<h3>Small details, thoughtful spaces</h3><p>The Harbor Desk team is preparing the next release.</p></div></section>"
                        + "<aside class='panel subtle'><p class='eyebrow'>Your workspace</p><h3>Make room for good work.</h3>"
                        + "<p>Harbor Desk brings projects, billing, and conversations together.</p>"
                        + "<a href='/practice/xss'>Explore all workspace tools →</a></aside></div>");
    }

    private static void filter(HttpExchange exchange, String value) throws IOException {
        LabWeb.page(exchange, 200, "Project filter", heading("Projects", "A clearer view of your work.", "Refine the workspace by a saved keyword.")
                + "<section class='panel'><form method='get' action='/practice/filter'><label>Saved search"
                // INTENTIONAL XSS: a double-quoted HTML attribute contains the unencoded input.
                + "<input name=\"q\" id=\"project-filter\" value=\"" + value + "\"></label>"
                + "<button>Apply filter</button></form></section>" + projectCards());
    }

    private static void preview(HttpExchange exchange, String value) throws IOException {
        LabWeb.page(exchange, 200, "Message preview", heading("Communications", "Give your message a first look.", "Preview an announcement before it goes to the team.")
                + "<section class='panel'>" + searchForm("/practice/preview", value, "Preview text")
                + "<article class='preview-card'><span class='tag'>Draft announcement</span><p id='message-preview'></p></article></section>"
                // INTENTIONAL XSS: raw input closes this single-quoted script string.
                + "<script>const announcement='" + value + "';document.getElementById('message-preview').textContent=announcement;</script>");
    }

    private static void textarea(HttpExchange exchange, String value) throws IOException {
        LabWeb.page(exchange, 200, "Draft editor", heading("Drafts", "Leave a thoughtful update.", "Start from the draft in the URL, then refine it here.")
                + "<section class='panel'><form method='get' action='/practice/textarea'><label>Draft text"
                // INTENTIONAL XSS: raw input can terminate the textarea element.
                + "<textarea name='q' rows='6'>" + value + "</textarea></label><button>Preview draft</button></form></section>");
    }

    private static void live(HttpExchange exchange, boolean safe) throws IOException {
        String path = safe ? "/practice/safe/live" : "/practice/live";
        LabWeb.page(exchange, 200, safe ? "Safe live announcement" : "Live announcement",
                heading("Live preview", "A message with its own link.", "The part of the address after # becomes the announcement below.")
                        + "<section class='panel'><span class='tag'>" + (safe ? "Text-only control" : "Fragment preview")
                        + "</span><div id='live-preview' class='preview-card'></div>"
                        + "<p class='muted'>Try editing the fragment in the address bar. This preview does not submit a form.</p>"
                        + "<a class='button secondary' href='" + path + "#Welcome%20to%20Harbor%20Desk'>Load welcome message</a></section>"
                        + "<script>function renderAnnouncement(){let content;try{content=decodeURIComponent(location.hash.slice(1))}"
                        + "catch(_){content='Invalid fragment encoding'};document.getElementById('live-preview')."
                        + (safe ? "textContent" : "innerHTML") + "=content||'Your announcement will appear here.';}"
                        + "addEventListener('hashchange',renderAnnouncement);renderAnnouncement();</script>");
    }

    private static void dynamic(HttpExchange exchange) throws IOException {
        LabWeb.page(exchange, 200, "Connected search",
                heading("Connected tools", "Your workspace, on demand.", "The search control loads from a workspace API after the page opens.")
                        + "<section class='panel' id='connected-search'><p class='muted'>Loading workspace search…</p></section>"
                        + "<script>fetch('/practice/api/search-form').then(r=>{if(!r.ok)throw Error('load');return r.text()})"
                        + ".then(html=>document.getElementById('connected-search').innerHTML=html)"
                        + ".catch(()=>document.getElementById('connected-search').textContent='Search could not load. Refresh to retry.');</script>");
    }

    private static void postSearch(HttpExchange exchange) throws IOException {
        String verb = exchange.getRequestMethod();
        if (!verb.equals("GET") && !verb.equals("POST")) {
            LabWeb.method(exchange, "GET");
            return;
        }
        Map<String, String> input = verb.equals("POST") ? LabWeb.form(exchange) : Map.of();
        if (verb.equals("POST") && !SEARCH_TOKEN.equals(input.get("csrfToken"))) {
            LabWeb.text(exchange, 403, "Use the search form's current synthetic token.");
            return;
        }
        String value = input.getOrDefault("searchQuery", "");
        if (value.length() > 8_192) { LabWeb.text(exchange, 413, "Search is limited to 8192 characters."); return; }
        LabWeb.page(exchange, 200, "Archive search",
                heading("Archive", "Good ideas deserve a second look.", "Search older workspace updates with the archive tool.")
                        + "<section class='panel'><form method='post' action='/practice/post-search' aria-label='Archive search'>"
                        + "<input type='hidden' name='csrfToken' value='" + SEARCH_TOKEN + "'>"
                        + "<label>Search archive<input type='search' name='searchQuery' placeholder='Try workshop'></label>"
                        + "<button type='submit'>Search archive</button></form>"
                        + (verb.equals("POST") ? "<h2>Archive results</h2><div id='post-reflection' class='preview-card'>" + value + "</div>"
                        : "<p class='muted'>Archived updates are synthetic. This search does not change any account or project.</p>")
                        + "</section>");
    }

    private void board(HttpExchange exchange, boolean safe) throws IOException {
        if (exchange.getRequestMethod().equals("POST") && !safe) {
            String message = LabWeb.form(exchange).getOrDefault("message", "").strip();
            if (message.isBlank() || message.length() > MAX_MESSAGE_CHARS) {
                LabWeb.text(exchange, 400, "Write a message between 1 and 4000 characters.");
                return;
            }
            synchronized (this) {
                if (messages.size() >= MAX_POSTS) messages.removeFirst();
                messages.add(message);
            }
            LabWeb.redirect(exchange, "/practice/board");
            return;
        }
        if (!LabWeb.method(exchange, "GET")) return;
        List<String> snapshot;
        synchronized (this) { snapshot = List.copyOf(messages); }
        StringBuilder posts = new StringBuilder("<div id='board-posts' class='board-posts'>");
        for (int index = 0; index < snapshot.size(); index++) {
            posts.append("<article class='panel board-post'><div class='post-heading'><span class='avatar'>HD</span>")
                    .append("<div><strong>Workspace member</strong><span class='muted small'>Synthetic message ")
                    .append(index + 1).append("</span></div><span class='tag'>Team</span></div>")
                    .append("<div class='board-message'>").append(safe ? LabWeb.escape(snapshot.get(index)) : snapshot.get(index))
                    .append("</div></article>");
        }
        posts.append("</div>");
        LabWeb.page(exchange, 200, safe ? "Escaped team board" : "Team board",
                heading("Team board", "Keep everyone in the loop.", "Updates remain here until the local lab is reset or restarted.")
                        + "<div class='split'><section>" + posts + "</section><aside class='panel'>"
                        + (safe ? "<span class='tag'>Encoded control</span><h2>The same messages, rendered as text.</h2>"
                        + "<p>Every stored message is HTML-escaped in this view.</p><a href='/practice/board'>Return to the team board →</a>"
                        : "<h2>Share an update</h2><form method='post' action='/practice/board'><label>Your message"
                        + "<textarea name='message' maxlength='4000' rows='5' required placeholder='What should the team know?'></textarea></label>"
                        + "<button type='submit'>Post update</button></form><p class='muted small'>Only synthetic lab messages belong here.</p>"
                        + "<a href='/practice/safe/board'>Compare the escaped board →</a>") + "</aside></div>");
    }

    private static String heading(String eyebrow, String title, String subtitle) {
        return "<section class='hero compact'><p class='eyebrow'>" + eyebrow + "</p><h1>" + title
                + "</h1><p class='lede'>" + subtitle + "</p></section>";
    }

    private static String searchForm(String action, String value, String label) {
        return "<form method='get' action='" + action + "' class='search-form'><label>" + label
                + "<input type='search' name='q' value='" + LabWeb.escape(value)
                + "' placeholder='Search the workspace'></label><button type='submit'>Search</button></form>";
    }

    private static String projectCards() {
        return """
                <div class="card-grid"><article class="card"><span class="tag">In progress</span><h2>Waterfront workshop</h2>
                  <p>Build a space for the next good idea.</p><div class="progress-track"><span style="width:72%"></span></div></article>
                  <article class="card"><span class="tag">Planning</span><h2>Autumn field notes</h2><p>Thoughtful research, shared with the team.</p>
                    <div class="progress-track"><span style="width:38%"></span></div></article></div>
                """;
    }
}
