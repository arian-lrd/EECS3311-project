package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.testing.browser.BrowserProbeExecutor;
import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import ca.yorku.eecs3311.huntassist.testing.xss.XssRecipeCompiler;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

@Component
public class XssProbeExecutor implements TestingExecutor {
    private final BrowserProbeExecutor browser;
    private final XssRecipeCompiler compiler = new XssRecipeCompiler();
    public XssProbeExecutor(BrowserProbeExecutor browser) { this.browser=browser; }
    @Override public String moduleId() { return "xss"; }

    @Override public void validate(TestingService.Plan plan, TestingService.Probe probe) {
        validateTarget(plan);
        trustedTemplate(plan, probe);
    }

    @Override public TestingService.ProbeOutcome execute(TestingService.Plan plan, TestingService.Probe probe,
                                                         Map<String,String> headers, Predicate<URI> allowed) {
        if (plan.location().equals("POST_FORM")) {
            return execute(plan, probe, EphemeralBrowserSession.fromHeaders(headers), allowed);
        }
        String nonce=UUID.randomUUID().toString().replace("-", "");
        String payload=trustedTemplate(plan,probe).replace(XssRecipeCompiler.NONCE,nonce);
        URI request=TestingService.mutate(URI.create(plan.url()),plan.parameter(),plan.location(),payload);
        var observed=browser.probe(request,nonce,payload,headers,allowed);
        return outcome(plan, probe, request, nonce, observed);
    }

    @Override public TestingService.ProbeOutcome execute(TestingService.Plan plan, TestingService.Probe probe,
                                                         EphemeralBrowserSession session,
                                                         Predicate<URI> allowed) {
        String nonce=UUID.randomUUID().toString().replace("-", "");
        String payload=trustedTemplate(plan,probe).replace(XssRecipeCompiler.NONCE,nonce);
        URI request;
        BrowserProbeExecutor.ProbeResult observed;
        if (plan.location().equals("POST_FORM")) {
            TestingService.FormSpec form = validateTarget(plan);
            request = URI.create(form.actionUrl());
            observed = browser.probeForm(URI.create(form.sourcePageUrl()), request, form.formIndex(),
                    form.fingerprint(), plan.parameter(), nonce, payload, form.stored(), session, allowed);
        } else {
            request=TestingService.mutate(URI.create(plan.url()),plan.parameter(),plan.location(),payload);
            observed=browser.probe(request,nonce,payload,session,allowed);
        }
        return outcome(plan, probe, request, nonce, observed);
    }

    private static TestingService.ProbeOutcome outcome(TestingService.Plan plan,
                                                        TestingService.Probe probe, URI request,
                                                        String nonce,
                                                        BrowserProbeExecutor.ProbeResult observed) {
        return new TestingService.ProbeOutcome(probe.id(),probe.title(),request.toASCIIString(),observed.outcome().name(),
                observed.httpStatus(),observed.responseReflected()||observed.domReflected(),observed.executionObserved(),
                observed.responseExcerpt(),observed.domExcerpt(),observed.blockedRequests(),observed.requestCount(),
                observed.diagnostics(), nonce);
    }

    private static TestingService.FormSpec validateTarget(TestingService.Plan plan) {
        if (plan.location().equals("POST_FORM")) {
            TestingService.FormSpec form = plan.form();
            if (form == null || !form.sourcePageUrl().equals(plan.url()) || form.formIndex() < 0
                    || form.formIndex() > 200 || form.fingerprint() == null
                    || !form.fingerprint().matches("[0-9a-f]{64}")) {
                throw AppException.conflict("The saved POST form target is invalid.");
            }
            URI source = URI.create(form.sourcePageUrl());
            URI action = URI.create(form.actionUrl());
            String expected = ca.yorku.eecs3311.huntassist.testing.browser.BrowserPageInspector
                    .formFingerprint(source, action, form.formIndex(), plan.parameter(), form.stored());
            if (!expected.equals(form.fingerprint())) {
                throw AppException.conflict("The saved POST form fingerprint is invalid.");
            }
            return form;
        }
        if (plan.form() != null || !Set.of("QUERY", "FRAGMENT").contains(plan.location())) {
            throw AppException.conflict("The saved XSS request target is invalid.");
        }
        return null;
    }

    private String trustedTemplate(TestingService.Plan plan, TestingService.Probe probe) {
        if (probe.id().equals("baseline")) {
            if (!probe.title().equals("Harmless marker baseline") || !probe.context().equals("BASELINE")
                    || !probe.payloadTemplate().equals("huntassist-" + XssRecipeCompiler.NONCE)
                    || !probe.referenceIds().isEmpty() || !probe.origin().equals("BUILT_IN_BASELINE")
                    || !probe.recipeSpec().isEmpty() || !probe.recipeFingerprint().isEmpty()) {
                throw AppException.conflict("The XSS baseline definition is invalid.");
            }
            return probe.payloadTemplate();
        }
        if (!Set.of("MODEL_COMPILED", "BUILT_IN_FALLBACK").contains(probe.origin())
                || probe.recipeSpec().isBlank() || probe.recipeFingerprint().isBlank()) {
            throw AppException.conflict("This saved plan predates constrained XSS recipes. Create a fresh plan before running.");
        }
        var rebuilt=compiler.recompile(probe.recipeSpec(),probe.recipeFingerprint());
        Set<String> planReferences=plan.references().stream().map(TestingService.KnowledgeRef::id)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Set<String> probeReferences=new LinkedHashSet<>(probe.referenceIds());
        if (probeReferences.size()!=probe.referenceIds().size() || !planReferences.containsAll(probeReferences)
                || !probeReferences.equals(new LinkedHashSet<>(rebuilt.referenceIds()))) {
            throw AppException.conflict("The saved recipe memory references do not match this plan.");
        }
        if (!rebuilt.inputLocation().equals(plan.location())
                || rebuilt.inputLocation().equals("FRAGMENT") && !rebuilt.context().equals("DOM_HTML")) {
            throw AppException.conflict("The saved recipe input location is not supported by this plan.");
        }
        if (!rebuilt.context().equals(probe.context()) || !contextMatches(plan.contextHint(),rebuilt.context())) {
            throw AppException.conflict("The saved recipe parser context does not match this plan.");
        }
        if (!rebuilt.payloadTemplate().equals(probe.payloadTemplate())) {
            throw AppException.conflict("The saved payload preview does not match the trusted recipe compiler.");
        }
        return rebuilt.payloadTemplate();
    }

    private static boolean contextMatches(String requested,String exact) {
        if (requested.equals("AUTO") || requested.equals(exact)) return true;
        return switch (requested) {
            case "HTML" -> Set.of("HTML_TEXT","SELECT_OPTION","RCDATA_TEXTAREA","RCDATA_TITLE",
                    "RAWTEXT_STYLE","SCRIPT_DATA","HTML_COMMENT").contains(exact);
            case "ATTRIBUTE" -> Set.of("HTML_ATTRIBUTE_DOUBLE","HTML_ATTRIBUTE_SINGLE",
                    "HTML_ATTRIBUTE_UNQUOTED").contains(exact);
            case "JS_STRING" -> Set.of("JS_STRING_SINGLE","JS_STRING_DOUBLE").contains(exact);
            case "TEMPLATE_LITERAL" -> exact.equals("JS_TEMPLATE");
            case "DOM" -> exact.equals("DOM_HTML");
            default -> false;
        };
    }
}
