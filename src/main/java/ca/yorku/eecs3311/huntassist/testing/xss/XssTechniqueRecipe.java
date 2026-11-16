package ca.yorku.eecs3311.huntassist.testing.xss;

import java.util.List;

/**
 * Data-only description of an XSS parser-context check. The model may choose these values, but it
 * cannot provide HTML, JavaScript, URLs, headers, or browser actions.
 */
public record XssTechniqueRecipe(
        String id,
        String title,
        TargetContext targetContext,
        Boundary boundary,
        Carrier carrier,
        Syntax syntax,
        Encoding encoding,
        InputLocation inputLocation,
        List<String> referenceIds,
        String rationale) {

    public XssTechniqueRecipe {
        referenceIds = referenceIds == null ? List.of() : List.copyOf(referenceIds);
    }

    public enum TargetContext {
        HTML,
        SELECT_OPTION,
        TEXTAREA,
        TITLE,
        STYLE,
        SCRIPT_RAW_TEXT,
        COMMENT,
        ATTRIBUTE_DOUBLE,
        ATTRIBUTE_SINGLE,
        ATTRIBUTE_UNQUOTED,
        JS_SINGLE,
        JS_DOUBLE,
        JS_TEMPLATE,
        DOM_HTML
    }

    public enum Boundary {
        NONE,
        CLOSE_SELECT,
        CLOSE_TEXTAREA,
        CLOSE_TITLE,
        CLOSE_STYLE,
        CLOSE_SCRIPT,
        CLOSE_COMMENT,
        BREAK_DOUBLE_ATTRIBUTE,
        BREAK_SINGLE_ATTRIBUTE,
        BREAK_UNQUOTED_ATTRIBUTE,
        BREAK_JS_SINGLE,
        BREAK_JS_DOUBLE,
        JS_TEMPLATE_EXPRESSION
    }

    public enum Carrier {
        DIRECT_PROOF,
        SCRIPT_ELEMENT,
        IMG_ERROR,
        SVG_ONLOAD,
        DETAILS_TOGGLE
    }

    public enum Syntax { STANDARD, SLASH, TAB, NEWLINE, MIXED_CASE }

    public enum Encoding { STANDARD, DOUBLE_URL }

    public enum InputLocation { QUERY, FRAGMENT, POST_FORM }
}
