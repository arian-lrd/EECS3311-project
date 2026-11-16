package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.testing.browser.BrowserProbeExecutor;
import ca.yorku.eecs3311.huntassist.testing.xss.XssRecipeCompiler;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XssProbeExecutorValidationTest {
    private final XssRecipeCompiler compiler = new XssRecipeCompiler();
    private RecordingBrowser browser;
    private XssProbeExecutor executor;
    private TestingService.Plan plan;
    private TestingService.Probe probe;

    @BeforeEach void setup() {
        browser = new RecordingBrowser();
        executor = new XssProbeExecutor(browser);
        var recipe = new XssTechniqueRecipe("select-svg", "Select boundary", XssTechniqueRecipe.TargetContext.SELECT_OPTION,
                XssTechniqueRecipe.Boundary.CLOSE_SELECT, XssTechniqueRecipe.Carrier.SVG_ONLOAD,
                XssTechniqueRecipe.Syntax.SLASH, XssTechniqueRecipe.Encoding.STANDARD,
                XssTechniqueRecipe.InputLocation.QUERY, List.of("method-one"), "Use the cited select parser boundary.");
        var compiled = compiler.compile(recipe, "SELECT_OPTION", "QUERY", Set.of("method-one"));
        probe = new TestingService.Probe(compiled.id(), compiled.title(), compiled.context(), compiled.payloadTemplate(),
                compiled.rationale(), compiled.referenceIds(), "MODEL_COMPILED", compiled.canonicalSpec(), compiled.fingerprint());
        var reference = new TestingService.KnowledgeRef("method-one", "Select method", "METHOD",
                List.of("source-one"), Map.of("source-one", "a".repeat(64)));
        plan = new TestingService.Plan(UUID.randomUUID(), UUID.randomUUID(), "xss",
                "http://127.0.0.1:8787/select?q=hello", "q", "QUERY", "SELECT_OPTION", null,
                Instant.now(), "MODEL_COMPILED", 1, List.of(reference), List.of(probe), List.of(), 64);
    }

    @Test void recompilesCanonicalRecipeBeforeSendingTheRenderedPreview() {
        executor.validate(plan, probe);
        var outcome = executor.execute(plan, probe, Map.of(), uri -> true);

        assertThat(browser.calls).isEqualTo(1);
        assertThat(browser.payload).startsWith("</select><svg/onload=")
                .contains("window.__huntassistProof('").doesNotContain(XssRecipeCompiler.NONCE);
        assertThat(browser.uri.getRawQuery()).contains("%3C%2Fselect%3E%3Csvg%2Fonload%3D");
        assertThat(outcome.probeId()).isEqualTo(probe.id());
    }

    @Test void rejectsLegacyOrTamperedPlanDataBeforeTheBrowser() {
        List<TestingService.Probe> invalid = List.of(
                changed(probe.payloadTemplate() + "<!--tampered-->", probe.context(), probe.referenceIds(),
                        probe.origin(), probe.recipeSpec(), probe.recipeFingerprint()),
                changed(probe.payloadTemplate(), "HTML_TEXT", probe.referenceIds(), probe.origin(),
                        probe.recipeSpec(), probe.recipeFingerprint()),
                changed(probe.payloadTemplate(), probe.context(), List.of("invented"), probe.origin(),
                        probe.recipeSpec(), probe.recipeFingerprint()),
                changed(probe.payloadTemplate(), probe.context(), probe.referenceIds(), probe.origin(),
                        probe.recipeSpec() + "x", probe.recipeFingerprint()),
                changed(probe.payloadTemplate(), probe.context(), probe.referenceIds(), "MODEL_COMPILED",
                        "", ""));

        for (TestingService.Probe item : invalid) {
            assertThatThrownBy(() -> executor.execute(plan, item, Map.of(), uri -> true))
                    .isInstanceOf(AppException.class);
        }
        assertThat(browser.calls).isZero();
    }

    private TestingService.Probe changed(String payload, String context, List<String> references,
                                         String origin, String spec, String fingerprint) {
        return new TestingService.Probe(probe.id(), probe.title(), context, payload, probe.rationale(),
                references, origin, spec, fingerprint);
    }

    private static final class RecordingBrowser extends BrowserProbeExecutor {
        int calls;
        URI uri;
        String payload;
        RecordingBrowser() { super(""); }
        @Override public ProbeResult probe(URI finalUrl, String nonce, String payload,
                                           Map<String, String> headers, Predicate<URI> allowed) {
            calls++;
            this.uri = finalUrl;
            this.payload = payload;
            return new ProbeResult(Outcome.REFLECTION_ONLY, 200, true, false, false,
                    "", "", 1, 0, List.of());
        }
    }
}
