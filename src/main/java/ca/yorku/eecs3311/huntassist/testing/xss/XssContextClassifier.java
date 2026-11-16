package ca.yorku.eecs3311.huntassist.testing.xss;

import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.Range;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Classifies a harmless reflection marker into the parser-context names understood by the XSS module.
 * This class only inspects bounded text supplied by the browser layer; it never evaluates page content.
 */
public final class XssContextClassifier {
    public static final String EXCERPT_SEPARATOR = "\n<!-- HuntAssist: next reflection -->\n";
    public static final String TRUNCATED_CONTEXT_PREFIX = "<!-- HuntAssist: parser context truncated -->\n";
    private static final int MAX_CONTEXTS = 3;
    private static final int MAX_EXCERPT_CHARS = 64 * 1024;

    public List<String> classify(String marker, String responseExcerpt, String domExcerpt,
                                 boolean responseReflected, boolean domReflected) {
        return classify(marker, responseExcerpt, domExcerpt, responseReflected, domReflected,
                responseReflected ? "QUERY" : "FRAGMENT");
    }

    public List<String> classify(String marker, String responseExcerpt, String domExcerpt,
                                 boolean responseReflected, boolean domReflected, String location) {
        if (!validMarker(marker)) {
            return responseReflected || domReflected ? List.of("AUTO") : List.of();
        }
        if (!responseReflected && !domReflected) return List.of();
        Set<String> contexts = new LinkedHashSet<>();
        if (responseReflected) inspectSource(bounded(responseExcerpt), marker, contexts);
        // HTML serialization normalizes attribute quotes and is not a second source context.
        // Preserve newly added DOM sinks, but not quote changes caused only by serialization.
        boolean usableSourceContext = contexts.stream().anyMatch(context -> !context.equals("AUTO"));
        if (domReflected) {
            if (!responseReflected && "FRAGMENT".equalsIgnoreCase(location)) contexts.add("DOM_HTML");
            else {
                Set<String> domContexts = new LinkedHashSet<>();
                inspectSource(bounded(domExcerpt), marker, domContexts);
                if (!usableSourceContext) {
                    if (domContexts.stream().anyMatch(context -> !context.equals("AUTO"))) contexts.remove("AUTO");
                    contexts.addAll(domContexts);
                } else {
                    Set<String> sourceFamilies = contexts.stream().map(XssContextClassifier::family)
                            .collect(java.util.stream.Collectors.toSet());
                    domContexts.stream().filter(context -> !context.equals("AUTO")
                            && !sourceFamilies.contains(family(context))).forEach(contexts::add);
                }
            }
        }
        if (contexts.isEmpty()) return List.of("AUTO");
        return contexts.stream().sorted(java.util.Comparator.comparingInt(XssContextClassifier::priority))
                .limit(MAX_CONTEXTS).toList();
    }

    private static void inspectSource(String source, String marker, Set<String> contexts) {
        if (!source.contains(marker)) return;
        for (String fragment : source.split(java.util.regex.Pattern.quote(EXCERPT_SEPARATOR), -1)) {
            if (fragment.startsWith(TRUNCATED_CONTEXT_PREFIX)) {
                contexts.add("AUTO");
                continue;
            }
            inspectFragment(fragment, marker, contexts);
        }
    }

    private static void inspectFragment(String source, String marker, Set<String> contexts) {
        try {
            var document = Parser.htmlParser().setTrackPosition(true).parseInput(source, "");
            document.traverse((node, depth) -> inspect(node, source, marker, contexts));
        } catch (RuntimeException ignored) {
            // A malformed or truncated excerpt is expected occasionally. It is a hypothesis, not an error.
        }
    }

    private static void inspect(Node node, String source, String marker, Set<String> contexts) {
        if (node instanceof Element element) {
            inspectAttributes(element, source, marker, contexts);
            return;
        }
        Range range = node.sourceRange();
        if (!containsMarker(source, range, marker)) return;
        if (node instanceof Comment) {
            contexts.add("HTML_COMMENT");
        } else if (node instanceof DataNode data) {
            inspectData(data, marker, contexts);
        } else if (node instanceof TextNode) {
            contexts.add(textContext(node));
        }
    }

    private static void inspectAttributes(Element element, String source, String marker, Set<String> contexts) {
        for (Attribute attribute : element.attributes()) {
            Range value = element.attributes().sourceRange(attribute.getKey()).valueRange();
            if (!containsMarker(source, value, marker)) continue;
            int before = value.startPos() - 1;
            char quote = before >= 0 && before < source.length() ? source.charAt(before) : 0;
            contexts.add(quote == '"' ? "HTML_ATTRIBUTE_DOUBLE"
                    : quote == '\'' ? "HTML_ATTRIBUTE_SINGLE" : "HTML_ATTRIBUTE_UNQUOTED");
        }
    }

    private static void inspectData(DataNode data, String marker, Set<String> contexts) {
        Element parent = data.parent() instanceof Element element ? element : null;
        String tag = parent == null ? "" : parent.normalName();
        if (tag.equals("style")) {
            contexts.add("RAWTEXT_STYLE");
            return;
        }
        if (!tag.equals("script")) {
            contexts.add("HTML_TEXT");
            return;
        }
        String script = data.getWholeData();
        int from = 0;
        while (true) {
            int at = script.indexOf(marker, from);
            if (at < 0) break;
            contexts.add(scriptContext(script, at));
            from = at + marker.length();
        }
    }

    private static String textContext(Node node) {
        for (Node current = node.parent(); current instanceof Element element; current = current.parent()) {
            switch (element.normalName()) {
                case "option" -> { return "SELECT_OPTION"; }
                case "textarea" -> { return "RCDATA_TEXTAREA"; }
                case "title" -> { return "RCDATA_TITLE"; }
                case "style" -> { return "RAWTEXT_STYLE"; }
                case "script" -> { return "SCRIPT_DATA"; }
                default -> { }
            }
        }
        return "HTML_TEXT";
    }

    /** A small lexical pass is sufficient to distinguish the finite JavaScript contexts we compile. */
    private static String scriptContext(String script, int markerOffset) {
        ScriptState state = ScriptState.CODE;
        for (int index = 0; index < markerOffset; index++) {
            char current = script.charAt(index);
            char next = index + 1 < markerOffset ? script.charAt(index + 1) : 0;
            switch (state) {
                case SINGLE -> {
                    if (current == '\\') index++;
                    else if (current == '\'') state = ScriptState.CODE;
                }
                case DOUBLE -> {
                    if (current == '\\') index++;
                    else if (current == '"') state = ScriptState.CODE;
                }
                case TEMPLATE -> {
                    if (current == '\\') index++;
                    else if (current == '`') state = ScriptState.CODE;
                }
                case LINE_COMMENT -> {
                    if (current == '\n' || current == '\r') state = ScriptState.CODE;
                }
                case BLOCK_COMMENT -> {
                    if (current == '*' && next == '/') {
                        state = ScriptState.CODE;
                        index++;
                    }
                }
                case CODE -> {
                    if (current == '\'') state = ScriptState.SINGLE;
                    else if (current == '"') state = ScriptState.DOUBLE;
                    else if (current == '`') state = ScriptState.TEMPLATE;
                    else if (current == '/' && next == '/') {
                        state = ScriptState.LINE_COMMENT;
                        index++;
                    } else if (current == '/' && next == '*') {
                        state = ScriptState.BLOCK_COMMENT;
                        index++;
                    }
                }
            }
        }
        return switch (state) {
            case SINGLE -> "JS_STRING_SINGLE";
            case DOUBLE -> "JS_STRING_DOUBLE";
            case TEMPLATE -> "JS_TEMPLATE";
            default -> "SCRIPT_DATA";
        };
    }

    private static boolean containsMarker(String source, Range range, String marker) {
        if (!range.isTracked() || range.startPos() < 0 || range.endPos() < range.startPos()
                || range.endPos() > source.length()) return false;
        return source.regionMatches(range.startPos(), marker, 0, marker.length())
                || source.substring(range.startPos(), range.endPos()).contains(marker);
    }

    private static boolean validMarker(String marker) {
        return marker != null && marker.length() >= 3 && marker.length() <= 256
                && marker.codePoints().allMatch(value -> Character.isLetterOrDigit(value) || value == '_' || value == '-');
    }

    private static String bounded(String value) {
        if (value == null || value.isEmpty()) return "";
        return value.substring(0, Math.min(value.length(), MAX_EXCERPT_CHARS));
    }

    private static int priority(String context) {
        return switch (context) {
            case "DOM_HTML", "JS_STRING_SINGLE", "JS_STRING_DOUBLE", "JS_TEMPLATE", "SCRIPT_DATA" -> 0;
            case "SELECT_OPTION", "RCDATA_TEXTAREA", "RCDATA_TITLE", "RAWTEXT_STYLE", "HTML_COMMENT" -> 1;
            case "HTML_TEXT" -> 2;
            case "AUTO" -> 3;
            default -> 4;
        };
    }

    private static String family(String context) {
        return context.startsWith("HTML_ATTRIBUTE_") ? "HTML_ATTRIBUTE" : context;
    }

    private enum ScriptState { CODE, SINGLE, DOUBLE, TEMPLATE, LINE_COMMENT, BLOCK_COMMENT }
}
