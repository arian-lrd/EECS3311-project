package ca.yorku.eecs3311.huntassist.review;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.Range;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;
import org.jsoup.select.NodeVisitor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.UUID;

@Service
public class TemplateSourceReviewService {
    private static final int MAX_BYTES = 512 * 1024;
    private static final int MAX_FINDINGS = 100;
    private static final List<String> RAW_ATTRIBUTES = List.of("th:utext", "data-th-utext");
    private static final String TRUST_GUIDANCE =
            "Verify whether the expression can receive untrusted input.";

    public record Report(String filename, List<Finding> findings, int omittedFindings) {}
    public record Finding(String ruleId, int line, int column, String title, String detail, String remediation) {}

    private enum Rule {
        RAW_ATTRIBUTE("THYMELEAF-001", "Dynamic output bypasses HTML escaping",
                "This attribute renders a template expression as unescaped markup. ",
                "Use th:text for plain text. If markup is required, sanitize untrusted HTML with an allowlist before rendering."),
        RAW_INLINE("THYMELEAF-002", "Unescaped inline expression",
                "This inline expression writes its result into HTML without escaping. ",
                "Use [[...]] for plain text. If markup is required, sanitize untrusted HTML with an allowlist before rendering.");

        private final String id;
        private final String title;
        private final String detail;
        private final String remediation;

        Rule(String id, String title, String detail, String remediation) {
            this.id = id;
            this.title = title;
            this.detail = detail;
            this.remediation = remediation;
        }

        Finding at(int offset, int[] lineStarts) {
            int index = Arrays.binarySearch(lineStarts, offset);
            int line = index >= 0 ? index : -index - 2;
            return new Finding(id, line + 1, offset - lineStarts[line] + 1, title,
                    detail + TRUST_GUIDANCE, remediation);
        }
    }

    private final ProjectService projects;

    public TemplateSourceReviewService(ProjectService projects) {
        this.projects = projects;
    }

    public Report review(UUID projectId, String filename, InputStream input) {
        projects.require(projectId);
        String name = templateName(filename);
        String source = readTemplate(input);
        // Parse the file as inert HTML. No Thymeleaf engine, resource resolver, or model sees the source.
        var document = Parser.htmlParser().setTrackPosition(true).parseInput(source, "");
        var locations = new TreeMap<Integer, Rule>();
        NodeVisitor visitor = (node, depth) -> {
            if (node instanceof Element element) {
                inspectAttributes(element, source.length(), locations);
            } else if (node instanceof TextNode && htmlInliningEnabled(node)) {
                inspectText(source, node.sourceRange(), locations);
            }
        };
        visitor.traverse(document);
        int[] lines = lineStarts(source);
        var findings = locations.entrySet().stream().limit(MAX_FINDINGS)
                .map(entry -> entry.getValue().at(entry.getKey(), lines)).toList();
        return new Report(name, findings, locations.size() - findings.size());
    }

    private static String templateName(String filename) {
        String name = filename == null ? "" : filename.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).strip();
        String lower = name.toLowerCase(Locale.ROOT);
        if (name.length() > 160 || name.codePoints().anyMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.FORMAT)
                || !(lower.endsWith(".html") || lower.endsWith(".htm")) || name.startsWith(".")) {
            throw AppException.invalid("Choose a Thymeleaf template with an .html or .htm filename.");
        }
        return name;
    }

    private static String readTemplate(InputStream input) {
        if (input == null) {
            throw AppException.invalid("Choose a non-empty Thymeleaf template.");
        }
        final String source;
        try {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw AppException.invalid("Choose a template no larger than 512 KiB.");
            }
            source = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (IOException e) {
            throw AppException.invalid("The template must be readable UTF-8 text.");
        }
        String text = source.startsWith("\uFEFF") ? source.substring(1) : source;
        if (text.isBlank() || text.indexOf('\0') >= 0) {
            throw AppException.invalid("Choose a non-empty UTF-8 template file.");
        }
        return text;
    }

    private static void inspectAttributes(Element element, int sourceLength, TreeMap<Integer, Rule> locations) {
        for (String name : RAW_ATTRIBUTES) {
            if (!element.hasAttr(name)) {
                continue;
            }
            String expression = element.attr(name);
            if (hasRuntimeExpression(expression, 0, expression.length())) {
                Range range = element.attributes().sourceRange(name).nameRange();
                if (range.isTracked() && range.startPos() >= 0 && range.startPos() < sourceLength) {
                    locations.putIfAbsent(range.startPos(), Rule.RAW_ATTRIBUTE);
                }
            }
        }
    }

    private static boolean htmlInliningEnabled(Node node) {
        for (Node ancestor = node.parent(); ancestor instanceof Element element; ancestor = ancestor.parent()) {
            String mode = element.hasAttr("th:inline") ? element.attr("th:inline") : element.attr("data-th-inline");
            if (!mode.isBlank()) {
                return switch (mode.strip().toLowerCase(Locale.ROOT)) {
                    case "none", "javascript", "css" -> false;
                    default -> true;
                };
            }
        }
        return true;
    }

    private static void inspectText(String source, Range range, TreeMap<Integer, Rule> locations) {
        if (!range.isTracked() || range.startPos() < 0 || range.endPos() > source.length()) {
            return;
        }
        int end = range.endPos();
        int offset = range.startPos();
        while (offset + 1 < end) {
            if (source.charAt(offset) != '[' || source.charAt(offset + 1) != '(') {
                offset++;
                continue;
            }
            int closing = inlineEnd(source, offset + 2, end);
            if (closing < 0) {
                break;
            }
            if (hasRuntimeExpression(source, offset + 2, closing)) {
                locations.putIfAbsent(offset, Rule.RAW_INLINE);
            }
            offset = closing + 2;
        }
    }

    private static int inlineEnd(String text, int start, int end) {
        int nesting = 0;
        char quote = 0;
        for (int i = start; i < end; i++) {
            char current = text.charAt(i);
            if (quote != 0) {
                if (current == '\\') {
                    i++;
                } else if (current == quote) {
                    quote = 0;
                }
            } else if (current == '\'' || current == '"') {
                quote = current;
            } else if (current == ')' && nesting == 0 && i + 1 < end && text.charAt(i + 1) == ']') {
                return i;
            } else if (current == '(' || current == '{' || current == '[') {
                nesting++;
            } else if (nesting > 0 && (current == ')' || current == '}' || current == ']')) {
                nesting--;
            }
        }
        return -1;
    }

    private static boolean hasRuntimeExpression(String text, int start, int end) {
        char quote = 0;
        for (int i = start; i < end; i++) {
            char current = text.charAt(i);
            if (quote != 0) {
                if (current == '\\') {
                    i++;
                } else if (current == quote) {
                    quote = 0;
                }
            } else if (current == '\'' || current == '"') {
                quote = current;
            } else if ("$*#@~".indexOf(current) >= 0 && i + 1 < end && text.charAt(i + 1) == '{') {
                return true;
            }
        }
        return false;
    }

    private static int[] lineStarts(String source) {
        var starts = new int[source.length() + 1];
        int count = 1;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < source.length() && source.charAt(i + 1) == '\n') {
                    i++;
                }
                starts[count++] = i + 1;
            }
        }
        return Arrays.copyOf(starts, count);
    }
}
