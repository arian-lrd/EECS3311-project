package ca.yorku.eecs3311.huntassist.testing.xss;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class XssContextClassifierTest {
    @org.junit.jupiter.api.Test
    void keepsNewDomSinkAlongsideNormalizedCopyOfServerAttribute() {
        var contexts = new XssContextClassifier().classify("uniqueMarker",
                "<input value='uniqueMarker'>", "<input value=\"uniqueMarker\"><div>uniqueMarker</div>",
                true, true, "QUERY");
        org.assertj.core.api.Assertions.assertThat(contexts)
                .containsExactly("HTML_TEXT", "HTML_ATTRIBUTE_SINGLE");
    }
    private static final String MARKER = "ha_context_marker_1234";
    private final XssContextClassifier classifier = new XssContextClassifier();

    @Test
    void classifiesHtmlTextAndSpecialHtmlParserContexts() {
        assertContext("<div>" + MARKER + "</div>", "HTML_TEXT");
        assertContext("<select><option>" + MARKER + "</option></select>", "SELECT_OPTION");
        assertContext("<textarea>" + MARKER + "</textarea>", "RCDATA_TEXTAREA");
        assertContext("<title>" + MARKER + "</title>", "RCDATA_TITLE");
        assertContext("<style>.fixture{color:" + MARKER + "}</style>", "RAWTEXT_STYLE");
        assertContext("<!--" + MARKER + "-->", "HTML_COMMENT");
    }

    @Test
    void preservesTheOriginalAttributeQuoteContext() {
        assertContext("<input value=\"" + MARKER + "\">", "HTML_ATTRIBUTE_DOUBLE");
        assertContext("<input value='" + MARKER + "'>", "HTML_ATTRIBUTE_SINGLE");
        assertContext("<input value=" + MARKER + ">", "HTML_ATTRIBUTE_UNQUOTED");
    }

    @Test
    void distinguishesScriptStringsTemplatesAndRawScriptData() {
        assertContext("<script>const value='" + MARKER + "';</script>", "JS_STRING_SINGLE");
        assertContext("<script>const value=\"" + MARKER + "\";</script>", "JS_STRING_DOUBLE");
        assertContext("<script>const value=`" + MARKER + "`;</script>", "JS_TEMPLATE");
        assertContext("<script>/*" + MARKER + "*/</script>", "SCRIPT_DATA");
    }

    @Test
    void prioritizesSpecificParserContextsOverEarlierGenericReflections() {
        String response = "<div>" + MARKER + "</div><input value=\"" + MARKER
                + "\"><script>const value='" + MARKER + "';</script><textarea>" + MARKER + "</textarea>";

        assertThat(classifier.classify(MARKER, response, response, true, true))
                .containsExactly("JS_STRING_SINGLE", "RCDATA_TEXTAREA", "HTML_TEXT");
    }

    @Test
    void doesNotLetSeveralEarlierAttributeContextsHideTheLaterScriptSink() {
        String response = "<input a='" + MARKER + "' b=\"" + MARKER + "\" c=" + MARKER
                + "><div>" + MARKER + "</div><script>const text='" + MARKER + "';</script>";
        assertThat(classifier.classify(MARKER, response, "", true, false))
                .containsExactly("JS_STRING_SINGLE", "HTML_TEXT", "HTML_ATTRIBUTE_SINGLE");
    }

    @Test
    void parsesSeparateEvidenceFragmentsIndependentlyAndMarksTruncatedContextUncertain() {
        String excerpts = "<script data-note='" + MARKER + "'>"
                + XssContextClassifier.EXCERPT_SEPARATOR + "<textarea>" + MARKER + "</textarea>";
        assertThat(classifier.classify(MARKER, excerpts, "", true, false))
                .containsExactly("RCDATA_TEXTAREA", "HTML_ATTRIBUTE_SINGLE");
        assertThat(classifier.classify(MARKER,
                XssContextClassifier.TRUNCATED_CONTEXT_PREFIX + "const text='" + MARKER,
                "", true, false)).containsExactly("AUTO");
    }

    @Test
    void distinguishesDomOnlyAndUncertainReflection() {
        assertThat(classifier.classify(MARKER, "", "<div>" + MARKER + "</div>", false, true))
                .containsExactly("DOM_HTML");
        assertThat(classifier.classify(MARKER, "", "<input value=\"" + MARKER + "\">",
                false, true, "QUERY")).containsExactly("HTML_ATTRIBUTE_DOUBLE");
        assertThat(classifier.classify(MARKER, "<div>" + MARKER + "</div>",
                "<input value=\"" + MARKER + "\">", true, true, "QUERY"))
                .containsExactly("HTML_TEXT", "HTML_ATTRIBUTE_DOUBLE");
        assertThat(classifier.classify(MARKER, "response excerpt omitted", "", true, false))
                .containsExactly("AUTO");
        assertThat(classifier.classify(MARKER, "", "", false, false)).isEmpty();
    }

    @Test
    void rawResponseContextsTakePrecedenceOverNormalizedDomQuotes() {
        assertThat(classifier.classify(MARKER, "<input value='" + MARKER + "'>",
                "<input value=\"" + MARKER + "\">", true, true, "QUERY"))
                .containsExactly("HTML_ATTRIBUTE_SINGLE");
        String response = "<input value='" + MARKER + "'><div>" + MARKER
                + "</div><script>const text='" + MARKER + "';</script>";
        String dom = response.replace("value='" + MARKER + "'", "value=\"" + MARKER + "\"");
        assertThat(classifier.classify(MARKER, response, dom, true, true, "QUERY"))
                .containsExactly("JS_STRING_SINGLE", "HTML_TEXT", "HTML_ATTRIBUTE_SINGLE");
        assertThat(classifier.classify(MARKER, "response excerpt omitted", "<input value=\"" + MARKER + "\">",
                true, true, "QUERY")).containsExactly("HTML_ATTRIBUTE_DOUBLE");
    }

    private void assertContext(String response, String expected) {
        assertThat(classifier.classify(MARKER, response, response, true, true)).containsExactly(expected);
    }
}
