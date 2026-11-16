package ca.yorku.eecs3311.huntassist.testing.xss;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.Boundary;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.Carrier;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.Encoding;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.InputLocation;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.Syntax;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.TargetContext;
import org.junit.jupiter.api.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XssRecipeCompilerTest {
    private final XssRecipeCompiler compiler = new XssRecipeCompiler();
    private final Set<String> references = Set.of("payload-note", "method.context", "lesson-123");

    @Test
    void compilesSourceCitedSelectBreakoutAndReportsUnsupportedKnowledge() {
        String response = """
                {"recipes":[{
                  "id":"select-svg-slash","title":"Close select with the cited SVG event form",
                  "targetContext":"SELECT_OPTION","boundary":"CLOSE_SELECT","carrier":"SVG_ONLOAD",
                  "syntax":"SLASH","encoding":"STANDARD","inputLocation":"QUERY",
                  "referenceIds":["payload-note","method.context"],
                  "rationale":"The cited note records a select boundary and slash-separated SVG event technique."
                }],"unsupported":[{
                  "referenceId":"lesson-123","reason":"INTERACTION_REQUIRED",
                  "explanation":"This note requires a click, which the current bounded runner does not perform."
                }]}
                """;

        var result = compiler.compileResponse(response, "SELECT_OPTION", "QUERY", references);

        assertThat(result.rejected()).isEmpty();
        assertThat(result.unsupported()).singleElement().satisfies(item -> {
            assertThat(item.referenceId()).isEqualTo("lesson-123");
            assertThat(item.reason()).isEqualTo(XssRecipeCompiler.UnsupportedReason.INTERACTION_REQUIRED);
        });
        assertThat(result.recipes()).singleElement().satisfies(recipe -> {
            assertThat(recipe.id()).startsWith("memory-select-svg-slash-");
            assertThat(recipe.context()).isEqualTo("SELECT_OPTION");
            assertThat(recipe.payloadTemplate()).isEqualTo("</select><svg/onload=\""
                    + XssRecipeCompiler.PROOF + "\"></svg>");
            assertThat(recipe.payloadTemplate()).contains(XssRecipeCompiler.PROOF)
                    .doesNotContain("alert", "fetch", "http://", "https://");
            assertThat(recipe.referenceIds()).containsExactly("payload-note", "method.context");
            assertThat(recipe.canonicalSpec()).contains("xss-recipe/v1", "boundary=CLOSE_SELECT",
                    "carrier=SVG_ONLOAD", "references=method.context,payload-note");
            assertThat(recipe.fingerprint()).hasSize(64).matches("[0-9a-f]{64}");
        });
    }

    @Test
    void rendersAllSupportedBoundariesAndExactContextHintsWithOneProof() {
        List<XssTechniqueRecipe> recipes = List.of(
                recipe("html", TargetContext.HTML, Boundary.NONE, Carrier.SCRIPT_ELEMENT, Syntax.MIXED_CASE),
                recipe("select", TargetContext.SELECT_OPTION, Boundary.CLOSE_SELECT, Carrier.IMG_ERROR, Syntax.SLASH),
                recipe("textarea", TargetContext.TEXTAREA, Boundary.CLOSE_TEXTAREA, Carrier.SVG_ONLOAD, Syntax.TAB),
                recipe("title", TargetContext.TITLE, Boundary.CLOSE_TITLE, Carrier.IMG_ERROR, Syntax.NEWLINE),
                recipe("style", TargetContext.STYLE, Boundary.CLOSE_STYLE, Carrier.DETAILS_TOGGLE, Syntax.STANDARD),
                recipe("raw-script", TargetContext.SCRIPT_RAW_TEXT, Boundary.CLOSE_SCRIPT, Carrier.IMG_ERROR, Syntax.MIXED_CASE),
                recipe("comment", TargetContext.COMMENT, Boundary.CLOSE_COMMENT, Carrier.SVG_ONLOAD, Syntax.STANDARD),
                recipe("attr-double", TargetContext.ATTRIBUTE_DOUBLE, Boundary.BREAK_DOUBLE_ATTRIBUTE, Carrier.IMG_ERROR, Syntax.STANDARD),
                recipe("attr-single", TargetContext.ATTRIBUTE_SINGLE, Boundary.BREAK_SINGLE_ATTRIBUTE, Carrier.SVG_ONLOAD, Syntax.SLASH),
                recipe("attr-unquoted", TargetContext.ATTRIBUTE_UNQUOTED, Boundary.BREAK_UNQUOTED_ATTRIBUTE, Carrier.DETAILS_TOGGLE, Syntax.TAB),
                recipe("js-single", TargetContext.JS_SINGLE, Boundary.BREAK_JS_SINGLE, Carrier.DIRECT_PROOF, Syntax.STANDARD),
                recipe("js-double", TargetContext.JS_DOUBLE, Boundary.BREAK_JS_DOUBLE, Carrier.DIRECT_PROOF, Syntax.STANDARD),
                recipe("js-template", TargetContext.JS_TEMPLATE, Boundary.JS_TEMPLATE_EXPRESSION, Carrier.DIRECT_PROOF, Syntax.STANDARD),
                recipe("dom", TargetContext.DOM_HTML, Boundary.NONE, Carrier.IMG_ERROR, Syntax.STANDARD));
        List<String> hints = List.of("HTML_TEXT", "SELECT_OPTION", "RCDATA_TEXTAREA", "RCDATA_TITLE",
                "RAWTEXT_STYLE", "SCRIPT_DATA", "HTML_COMMENT", "HTML_ATTRIBUTE_DOUBLE",
                "HTML_ATTRIBUTE_SINGLE", "HTML_ATTRIBUTE_UNQUOTED", "JS_STRING_SINGLE",
                "JS_STRING_DOUBLE", "JS_TEMPLATE", "DOM_HTML");

        for (int index = 0; index < recipes.size(); index++) {
            var compiled = compiler.compile(recipes.get(index), hints.get(index), "QUERY", references);
            assertThat(compiled.context()).isEqualTo(hints.get(index));
            assertThat(occurrences(compiled.payloadTemplate(), XssRecipeCompiler.PROOF))
                    .describedAs(recipes.get(index).id()).isEqualTo(1);
            assertThat(compiled.payloadTemplate()).doesNotContain("{{PROOF}}");
        }
        assertThat(compiler.compile(recipes.get(1), "HTML", "QUERY", references).context())
                .isEqualTo("SELECT_OPTION");
        assertThat(compiler.compile(recipes.get(10), "JS_STRING", "QUERY", references).context())
                .isEqualTo("JS_STRING_SINGLE");
    }

    @Test
    void doubleUrlEncodingAndCanonicalRecompilePreserveTrustedRuntimePayload() {
        var source = new XssTechniqueRecipe("encoded-svg", "Double decode SVG", TargetContext.HTML,
                Boundary.NONE, Carrier.SVG_ONLOAD, Syntax.SLASH, Encoding.DOUBLE_URL,
                InputLocation.QUERY, List.of("payload-note"), "Check a cited double-decoding path.");

        var compiled = compiler.compile(source, "HTML_TEXT", "QUERY", references);
        assertThat(compiled.payloadTemplate()).startsWith("%3Csvg%2Fonload%3D")
                .contains(XssRecipeCompiler.NONCE).doesNotContain("<svg");
        String decoded = URLDecoder.decode(compiled.payloadTemplate().replace(XssRecipeCompiler.NONCE, "fixednonce"),
                StandardCharsets.UTF_8);
        assertThat(decoded).contains("<svg/onload=", "window.__huntassistProof('fixednonce')");

        var rebuilt = compiler.recompile(compiled.canonicalSpec(), compiled.fingerprint());
        assertThat(rebuilt.payloadTemplate()).isEqualTo(compiled.payloadTemplate());
        assertThat(rebuilt.context()).isEqualTo("HTML_TEXT");
        assertThat(rebuilt.referenceIds()).containsExactly("payload-note");
        assertThatThrownBy(() -> compiler.recompile(compiled.canonicalSpec() + "x", compiled.fingerprint()))
                .isInstanceOf(AppException.class).hasMessageContaining("fingerprint");
    }

    @Test
    void rejectsModelCodeUnknownCitationsDuplicatesAndInvalidCombinations() {
        String rawPayload = """
                {"recipes":[{"id":"bad","title":"Bad","targetContext":"HTML","boundary":"NONE",
                "carrier":"IMG_ERROR","syntax":"STANDARD","encoding":"STANDARD","inputLocation":"QUERY",
                "referenceIds":["payload-note"],"rationale":"Bad","payloadTemplate":"<script>alert(1)</script>"}],
                "unsupported":[]}
                """;
        var raw = compiler.compileResponse(rawPayload, "HTML_TEXT", "QUERY", references);
        assertThat(raw.recipes()).isEmpty();
        assertThat(raw.rejected()).singleElement().asString().contains("exactly the documented fields");

        String duplicateExecutable = """
                {"recipes":[
                {"id":"same-one","title":"Same one","targetContext":"HTML","boundary":"NONE",
                "carrier":"IMG_ERROR","syntax":"STANDARD","encoding":"STANDARD","inputLocation":"QUERY",
                "referenceIds":["payload-note"],"rationale":"First citation."},
                {"id":"same-two","title":"Same two","targetContext":"HTML","boundary":"NONE",
                "carrier":"IMG_ERROR","syntax":"STANDARD","encoding":"STANDARD","inputLocation":"QUERY",
                "referenceIds":["method.context"],"rationale":"Different citation, same executable."}],"unsupported":[]}
                """;
        var duplicates=compiler.compileResponse(duplicateExecutable,"HTML_TEXT","QUERY",references);
        assertThat(duplicates.recipes()).hasSize(1);
        assertThat(duplicates.rejected()).singleElement().asString().contains("Duplicate executable recipe");

        var unknown = new XssTechniqueRecipe("unknown", "Unknown citation", TargetContext.HTML,
                Boundary.NONE, Carrier.IMG_ERROR, Syntax.STANDARD, Encoding.STANDARD,
                InputLocation.QUERY, List.of("invented-source"), "Unsupported citation.");
        assertThatThrownBy(() -> compiler.compile(unknown, "HTML_TEXT", "QUERY", references))
                .isInstanceOf(AppException.class).hasMessageContaining("unavailable memory reference");
        var duplicate = new XssTechniqueRecipe("duplicate", "Duplicate citation", TargetContext.HTML,
                Boundary.NONE, Carrier.IMG_ERROR, Syntax.STANDARD, Encoding.STANDARD,
                InputLocation.QUERY, List.of("payload-note", "payload-note"), "Duplicate citation.");
        assertThatThrownBy(() -> compiler.compile(duplicate, "HTML_TEXT", "QUERY", references))
                .isInstanceOf(AppException.class).hasMessageContaining("duplicate references");

        assertRejected(recipe("wrong-boundary", TargetContext.SELECT_OPTION, Boundary.NONE,
                Carrier.IMG_ERROR, Syntax.STANDARD), "Boundary");
        assertRejected(recipe("script-slash", TargetContext.HTML, Boundary.NONE,
                Carrier.SCRIPT_ELEMENT, Syntax.SLASH), "Script element");
        assertRejected(recipe("svg-case", TargetContext.HTML, Boundary.NONE,
                Carrier.SVG_ONLOAD, Syntax.MIXED_CASE), "SVG");
        assertRejected(recipe("dom-script", TargetContext.DOM_HTML, Boundary.NONE,
                Carrier.SCRIPT_ELEMENT, Syntax.STANDARD), "DOM HTML");
        assertRejected(new XssTechniqueRecipe("fragment-encoded", "Fragment encoded", TargetContext.DOM_HTML,
                Boundary.NONE, Carrier.IMG_ERROR, Syntax.STANDARD, Encoding.DOUBLE_URL,
                InputLocation.FRAGMENT, List.of("payload-note"), "Unsupported combination."), "query inputs");
        assertThatThrownBy(() -> compiler.compile(new XssTechniqueRecipe("fragment-html", "Fragment HTML",
                        TargetContext.HTML, Boundary.NONE, Carrier.IMG_ERROR, Syntax.STANDARD, Encoding.STANDARD,
                        InputLocation.FRAGMENT, List.of("payload-note"), "Wrong fragment context."),
                "AUTO", "FRAGMENT", references)).hasMessageContaining("DOM HTML");
        assertThatThrownBy(() -> compiler.compile(recipe("wrong-context", TargetContext.JS_SINGLE,
                        Boundary.BREAK_JS_SINGLE, Carrier.DIRECT_PROOF, Syntax.STANDARD),
                "HTML_TEXT", "QUERY", references)).hasMessageContaining("context does not match");
    }

    @Test
    void validatesUnsupportedRecordsAndStrictEnvelope() {
        String duplicateUnsupported = """
                {"recipes":[],"unsupported":[
                {"referenceId":"payload-note","reason":"STORED_MULTI_STEP","explanation":"Needs submission and viewing."},
                {"referenceId":"payload-note","reason":"STORED_MULTI_STEP","explanation":"Duplicate."},
                {"referenceId":"invented","reason":"OUT_OF_SCOPE","explanation":"Unknown reference."}]}
                """;
        var result = compiler.compileResponse(duplicateUnsupported, "AUTO", "QUERY", references);
        assertThat(result.unsupported()).hasSize(1);
        assertThat(result.rejected()).hasSize(2).anyMatch(value -> value.contains("Duplicate"))
                .anyMatch(value -> value.contains("unavailable memory reference"));

        String contradictory = """
                {"recipes":[{"id":"html","title":"HTML recipe","targetContext":"HTML",
                "boundary":"NONE","carrier":"IMG_ERROR","syntax":"STANDARD","encoding":"STANDARD",
                "inputLocation":"QUERY","referenceIds":["payload-note"],"rationale":"Supported."}],
                "unsupported":[{"referenceId":"payload-note","reason":"INSUFFICIENT_EVIDENCE",
                "explanation":"Contradictory."}]}
                """;
        var contradiction = compiler.compileResponse(contradictory, "HTML_TEXT", "QUERY", references);
        assertThat(contradiction.recipes()).hasSize(1);
        assertThat(contradiction.unsupported()).isEmpty();
        assertThat(contradiction.rejected()).singleElement().asString().contains("contradicts");

        assertThatThrownBy(() -> compiler.compileResponse("{\"recipes\":[]}", "AUTO", "QUERY", references))
                .isInstanceOf(AppException.class).hasMessageContaining("exactly recipes and unsupported");
        assertThatThrownBy(() -> compiler.compileResponse("{\"recipes\":[],\"unsupported\":[],\"command\":\"x\"}",
                "AUTO", "QUERY", references)).isInstanceOf(AppException.class).hasMessageContaining("exactly recipes");
        assertThatThrownBy(() -> compiler.compileResponse("{\"recipes\":[],\"unsupported\":[]} trailing",
                "AUTO", "QUERY", references)).isInstanceOf(AppException.class).hasMessageContaining("valid JSON");
        assertThatThrownBy(() -> compiler.compileResponse("{\"recipes\":[],\"recipes\":[],\"unsupported\":[]}",
                "AUTO", "QUERY", references)).isInstanceOf(AppException.class).hasMessageContaining("valid JSON");
        assertThat(XssRecipeCompiler.modelSchema()).contains("Do not return payloads", "untrusted data",
                "CLOSE_SELECT", "DOUBLE_URL", "STORED_MULTI_STEP");
    }

    private XssTechniqueRecipe recipe(String id, TargetContext context, Boundary boundary,
                                      Carrier carrier, Syntax syntax) {
        return new XssTechniqueRecipe(id, "Technique " + id, context, boundary, carrier, syntax,
                Encoding.STANDARD, InputLocation.QUERY, List.of("payload-note"),
                "A source-cited parser-context check.");
    }

    private void assertRejected(XssTechniqueRecipe recipe, String message) {
        assertThatThrownBy(() -> compiler.compile(recipe, "AUTO", recipe.inputLocation().name(), references))
                .isInstanceOf(AppException.class).hasMessageContaining(message);
    }

    private static int occurrences(String text, String needle) {
        int count = 0, at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) { count++; at += needle.length(); }
        return count;
    }
}
