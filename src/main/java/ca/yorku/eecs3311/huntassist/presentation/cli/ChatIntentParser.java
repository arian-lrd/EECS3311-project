package ca.yorku.eecs3311.huntassist.presentation.cli;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A deliberately small natural-language grammar for the interactive terminal.
 * It produces data-only intents; it never creates shell commands or Picocli arguments.
 */
final class ChatIntentParser {
    sealed interface Intent permits Scan, SignIn, SelectWorkspace, SessionFile, Simple, Unknown {}

    record Scan(String url, String bugType, boolean includeLimits) implements Intent {
        Scan(String url, String bugType) { this(url, bugType, false); }
    }

    record SignIn(String url) implements Intent {}

    record SelectWorkspace(String selector) implements Intent {}

    record SessionFile(String path) implements Intent {}

    enum Simple implements Intent {
        LIST_WORKSPACES,
        CURRENT_WORKSPACE,
        SHOW_LAST_RESULT,
        SHOW_LAST_RESULT_WITH_LIMITS,
        REPORT_LAST_RESULT,
        ASSESS_LAST_RESULT,
        SHOW_LAST_PAYLOADS,
        ADD_PENDING_SCOPE,
        CLEAR_SESSION,
        HELP,
        EXIT
    }

    record Unknown(String guidance) implements Intent {}

    private static final int MAX_INPUT_CHARACTERS = 8_192;
    private static final Pattern URL = Pattern.compile("(?i)https?://[^\\s<>\\\"']+");
    private static final Pattern ACTIVE_VERB = Pattern.compile("\\b(test|scan|check|assess|try|find|hunt|look|search)\\b");
    private static final Pattern XSS = Pattern.compile("\\b(xss|cross[ -]?site[ -]scripting)\\b");
    private static final Pattern SIGN_IN = Pattern.compile("\\b(sign(?: me)?[ -]?in|log[ -]?in|authenticate)\\b");
    private static final Pattern FENCED_QUOTE = Pattern.compile("(?s)```.*?(?:```|\\z)");
    private static final Pattern INLINE_QUOTE = Pattern.compile("(?<![A-Za-z0-9])'[^'\\n]+'");
    private static final Pattern MARKDOWN_URL = Pattern.compile("(?i)(?<!`)`(https?://[^`\\s<>\\\"']+)`(?!`)");
    private static final Pattern MARKDOWN_LINK = Pattern.compile(
            "(?i)\\[([^\\]\\r\\n]+)\\]\\((https?://[^)\\s<>\\\"']+)\\)");
    private static final Pattern READBACK_VERB = Pattern.compile(
            "\\b(show|display|list|what|which|provide|report|write|generate|give)\\b");
    private static final Pattern DIRECT_SCAN_ACTION = Pattern.compile(
            "(?i)(?:^|[.!?]\\s+)(?:(?:please|now)\\s+)?"
                    + "(?:(?:i\\s+want\\s+(?:you\\s+)?(?:to\\s+)?)|"
                    + "(?:(?:can|could|would|will)\\s+you\\s+(?:please\\s+)?)|)"
                    + "(?:test|scan|check|assess|try|find|hunt|look|search|"
                    + "(?:start|run)\\s+(?:(?:an?|the)\\s+)?(?:bounded\\s+)?(?:xss\\s+)?scan)\\b");
    private static final Pattern DEFER_SCAN = Pattern.compile(
            "(?i)^(?:please\\s+)?(?:do\\s+not|don't|never)\\s+(?:test|scan|run|start)\\b|"
                    + "\\b(?:do\\s+not|don't)\\s+(?:test|scan|run|start)\\b.{0,100}\\buntil\\b");
    private static final Pattern PREPARE_SCAN = Pattern.compile(
            "(?:please )?(?:prepare|plan|preview|propose|draft)\\b(?:(?!\\breport\\b).)*\\bscan\\b.*");
    private static final Pattern COMMIT_SCAN = Pattern.compile(
            "(?:please )?(?:authorize and )?commit\\b.*\\bscan\\b.*");
    private static final Pattern PREVIEW_BEFORE_SCAN = Pattern.compile(
            ".*\\b(?:confirm|show|display|describe|outline)\\b.*"
                    + "\\b(?:target|scope|techniques|stop gates?|plan)\\b.*"
                    + "\\bbefore (?:starting|running|scanning|proceeding)\\b.*");
    private static final Pattern BEFORE_SCAN_PREVIEW = Pattern.compile(
            ".*\\bbefore (?:starting|running|scanning|proceeding)\\b.*"
                    + "\\b(?:preview|confirm|show|display|describe|outline)\\b.*"
                    + "\\b(?:target|scope|techniques|stop gates?|plan)\\b.*");
    private static final Pattern SHELL_OR_CODE = Pattern.compile(
            "(?i)(?:^|\\R\\s*|\\b(?:run|execute|launch|invoke)\\s+)"
                    + "(?:sudo|bash|zsh|sh|fish|cmd|powershell|curl|wget|rm|python3?|node|java|javac)(?:\\s|$)|"
                    + "&&|\\|\\||`|\\$\\(|(?:^|\\s)[<>](?:\\s|$)");
    private static final Pattern SELECT_WORKSPACE = Pattern.compile(
            "(?i)^(?:use|select|open|switch(?:\\s+me)?\\s+to)\\s+(?:(?:workspace|project)\\s+)?(.+?)\\s*$");
    private static final Pattern SESSION_FILE = Pattern.compile(
            "(?i)^(?:use|load|set)\\s+(?:(?:a|the)\\s+)?session\\s+file\\s+(.+?)\\s*$");

    Intent parse(String input) {
        if (input == null) return new Unknown("Type help to see what I understand.");
        String raw = input.strip();
        if (raw.length() > MAX_INPUT_CHARACTERS || raw.codePoints().anyMatch(codePoint ->
                Character.isISOControl(codePoint) && codePoint != '\n'
                        && codePoint != '\r' && codePoint != '\t')) {
            return new Unknown("Keep each message under 8,192 characters and do not include control characters.");
        }
        // Fenced text is quoted data, not a command or a target to execute.
        String line = FENCED_QUOTE.matcher(raw).replaceAll(" ").strip();
        if (line.isEmpty()) return new Unknown("");

        String withoutInlineQuotes = INLINE_QUOTE.matcher(line).replaceAll(" ");
        String unquoted = withoutInlineQuotes.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        // Only discard inline examples when the surrounding request asks to read a prior result.
        String actionLine = unquoted.matches(".*\\b(?:show|display|provide|report)\\b.*"
                + "\\b(?:last|latest|recent)\\b.*\\b(?:result|scan)\\b.*")
                ? withoutInlineQuotes : line;
        actionLine = matchingMarkdownTargets(actionLine);
        if (actionLine == null) {
            return new Unknown("Markdown link text and destination differ. Give me one complete page URL for XSS.");
        }
        // Markdown around a URL is formatting, not executable code or a second target.
        actionLine = MARKDOWN_URL.matcher(actionLine).replaceAll("$1");
        String normalized = actionLine.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        List<String> urls = urls(actionLine);
        String withoutUrls = withoutUrls(actionLine);
        if (SHELL_OR_CODE.matcher(withoutUrls).find()) {
            return new Unknown("I do not run shell commands or code. Ask me to test one complete page URL for XSS.");
        }
        if (DEFER_SCAN.matcher(normalized).find()) {
            return new Unknown("No scan started. Ask me directly to test one authorized page URL for XSS when ready.");
        }
        if (COMMIT_SCAN.matcher(normalized).matches()) {
            String target = urls.size() == 1 ? " The target you supplied is " + urls.get(0) + "." : "";
            return new Unknown("This chat cannot prepare and commit a scan in separate steps."
                    + target + " Ask me directly to test one authorized page URL for XSS when you want it to run.");
        }
        if (PREPARE_SCAN.matcher(normalized).matches() || PREVIEW_BEFORE_SCAN.matcher(normalized).matches()
                || BEFORE_SCAN_PREVIEW.matcher(normalized).matches()) {
            return scanPreview(urls);
        }
        if (normalized.matches("(?:exit|quit|bye|goodbye|stop)\\.?")) return Simple.EXIT;
        if (normalized.equals("?") || normalized.matches("(?:help|commands|what can you do)\\??")) {
            return Simple.HELP;
        }
        if (normalized.matches(".*\\b(?:list|show|what|which)\\b.*\\b(?:workspaces?|projects?)\\b.*")) {
            if (normalized.matches(".*\\b(?:current|selected|using)\\b.*")) return Simple.CURRENT_WORKSPACE;
            return Simple.LIST_WORKSPACES;
        }
        if (normalized.matches(".*\\b(?:which|what|current)\\b.*\\b(?:workspace|project)\\b.*")) {
            return Simple.CURRENT_WORKSPACE;
        }
        boolean active = ACTIVE_VERB.matcher(normalized).find();
        boolean xss = XSS.matcher(normalized).find();
        // A direct scan request can ask for payloads or a report afterward in the same turn.
        // A readback request that mentions a previous scan keeps its readback intent.
        if (active && xss && urls.size() == 1
                && firstMatch(DIRECT_SCAN_ACTION, normalized) < firstMatch(READBACK_VERB, normalized)) {
            return scanIntent(urls.get(0), normalized);
        }
        if (normalized.matches(".*\\b(?:show|display|list|what|which)\\b.*\\bpayloads?\\b.*")
                || normalized.matches(".*\\b(?:payloads?)\\b.*\\b(?:used|sent|executed|worked)\\b.*")) {
            return Simple.SHOW_LAST_PAYLOADS;
        }
        if (normalized.matches(".*\\b(?:provide|prepare|write|generate|give)\\b.*\\breport\\b.*"
                + "\\b(?:completed|last|latest|recent)\\b.*\\bscan\\b.*")) {
            return Simple.REPORT_LAST_RESULT;
        }
        if (urls.isEmpty() && normalized.matches(".*\\b(?:completed|last|latest|recent)\\b.*"
                + "\\bscan\\b.*\\b(?:assess|evaluate|rate)\\b.*"
                + "\\b(?:exploitability|severity)\\b.*")) {
            return Simple.ASSESS_LAST_RESULT;
        }
        boolean lastResultRequested = normalized.matches(".*\\b(?:show|display|what|open|provide|report)\\b.*"
                + "\\b(?:last|latest|recent)\\b.*\\b(?:result|scan)\\b.*")
                && (urls.isEmpty() || normalized.matches("(?:please )?(?:show|display|provide|report)\\b.*"));
        if (lastResultRequested) {
            return normalized.matches(".*\\b(?:unknowns?|unsupported|skipped|incomplete)\\b.*")
                    ? Simple.SHOW_LAST_RESULT_WITH_LIMITS : Simple.SHOW_LAST_RESULT;
        }
        if (normalized.matches("(?:please )?(?:add|include|allow|authorize) "
                + "(?:(?:it|that|this)(?: host| site| page)?|the host|the site) "
                + "(?:(?:to|in) (?:the )?)?(?:scope|workspace|project)\\.?")) {
            return Simple.ADD_PENDING_SCOPE;
        }
        if (normalized.matches("(?:clear|forget|remove) (?:the )?session(?: file)?\\.?")) {
            return Simple.CLEAR_SESSION;
        }

        Matcher session = SESSION_FILE.matcher(line);
        if (session.matches()) {
            String path = unquote(session.group(1).strip());
            if (!path.isEmpty() && path.length() <= 4_096
                    && path.codePoints().noneMatch(Character::isISOControl)) return new SessionFile(path);
            return new Unknown("Say use session file followed by the private JSON file path.");
        }

        Matcher selection = SELECT_WORKSPACE.matcher(line);
        if (selection.matches()) {
            String selector = selection.group(1).strip();
            if (!selector.isEmpty() && selector.length() <= 120) return new SelectWorkspace(selector);
            return new Unknown("Say use workspace followed by its name or ID.");
        }

        String normalizedWithoutUrls = withoutUrls.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        if (SIGN_IN.matcher(normalizedWithoutUrls).find()) {
            if (urls.size() != 1) {
                return new Unknown(urls.isEmpty()
                        ? "Give me one complete in-scope sign-in URL."
                        : "Give me one sign-in URL at a time.");
            }
            String url = urls.get(0);
            return validPageUrl(url) ? new SignIn(url)
                    : new Unknown("Enter a complete http(s) sign-in URL without embedded credentials.");
        }
        if (active && xss) {
            if (urls.size() != 1) {
                return new Unknown(urls.isEmpty()
                        ? "Give me one complete http(s) page URL to test for XSS."
                        : "Give me one authorized starting-page URL at a time.");
            }
            return scanIntent(urls.get(0), normalized);
        }
        if (active && !urls.isEmpty()) {
            return new Unknown("Tell me which supported bug type to test. For now, try: test URL for XSS.");
        }
        if (!urls.isEmpty()) {
            return new Unknown("Say test followed by the page URL and for XSS when you want active testing.");
        }
        return new Unknown("I did not understand that. Type help for examples.");
    }

    private static int firstMatch(Pattern pattern, String value) {
        Matcher match = pattern.matcher(value);
        return match.find() ? match.start() : Integer.MAX_VALUE;
    }

    private static String matchingMarkdownTargets(String line) {
        Matcher links = MARKDOWN_LINK.matcher(line);
        StringBuffer result = new StringBuffer();
        while (links.find()) {
            String visible = links.group(1);
            String destination = links.group(2);
            if (!visible.equals(destination)) return null;
            links.appendReplacement(result, Matcher.quoteReplacement(destination));
        }
        links.appendTail(result);
        return result.toString();
    }

    private static Intent scanIntent(String url, String normalized) {
        if (!validPageUrl(url)) {
            return new Unknown("Enter a complete http(s) page URL without embedded credentials.");
        }
        boolean includeLimits = normalized.matches(".*\\b(?:unknowns?|unsupported)\\b.*")
                && normalized.matches(".*\\b(?:report|result|fields)\\b.*");
        return new Scan(url, "xss", includeLimits);
    }

    private static List<String> urls(String line) {
        List<String> values = new ArrayList<>();
        Matcher matcher = URL.matcher(line);
        while (matcher.find()) values.add(trimSentencePunctuation(matcher.group()));
        return List.copyOf(values);
    }

    private static Unknown scanPreview(List<String> urls) {
        String target = urls.size() == 1 && validPageUrl(urls.get(0))
                ? "Supplied target: " + urls.get(0) + ". "
                : "Supply one complete http(s) target URL. ";
        return new Unknown("Preview only; no scan started. " + target
                + "Scope: the chosen workspace must include the target host; crawling stays on the same origin. "
                + "Techniques: bounded browser-backed XSS discovery with harmless markers, then memory-backed "
                + "witness checks for reflected inputs. Stop gates: out-of-scope or unsupported checks are "
                + "refused or skipped; crawling is limited to 24 pages, depth 3, and 90 seconds, with at most "
                + "24 active attempts. No scan is staged for later commit. Ask directly to test one authorized "
                + "page URL for XSS when ready.");
    }

    private static String withoutUrls(String line) {
        return URL.matcher(line).replaceAll(" URL ");
    }

    private static String trimSentencePunctuation(String value) {
        int end = value.length();
        while (end > 0 && ".,!;)]}".indexOf(value.charAt(end - 1)) >= 0) end--;
        return value.substring(0, end);
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static boolean validPageUrl(String value) {
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            return scheme != null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getPort() != 0 && uri.getPort() <= 65_535;
        } catch (IllegalArgumentException failure) {
            return false;
        }
    }
}
