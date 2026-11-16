package ca.yorku.eecs3311.huntassist.testing;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import ca.yorku.eecs3311.huntassist.testing.xss.XssRecipeCompiler;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HexFormat;

import static ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.Boundary;
import static ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.Carrier;
import static ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.Encoding;
import static ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.InputLocation;
import static ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.Syntax;
import static ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe.TargetContext;

/** Converts cited XSS memory into bounded, data-only recipes rendered by trusted Java code. */
@Component
public class XssTestingModule implements TestingModule {
    private static final int MODEL_KNOWLEDGE_LIMIT = 8_000;
    private static final int MODEL_RESPONSE_LIMIT = 128 * 1024;
    private static final int MAX_CACHED_PROPOSALS = 16;

    private record ReferenceText(TestingService.KnowledgeRef ref, String searchable,
                                 String structured, List<String> noteExcerpts) {}
    private record Fallback(String id, String title, TargetContext context, Boundary boundary,
                            Carrier carrier, Syntax syntax, Encoding encoding, List<String> terms) {}

    private static final List<Fallback> FALLBACKS = List.of(
            new Fallback("html-script", "HTML script element witness", TargetContext.HTML, Boundary.NONE,
                    Carrier.SCRIPT_ELEMENT, Syntax.STANDARD, Encoding.STANDARD, List.of("script tag", "html", "reflect")),
            new Fallback("html-img-slash", "Slash-separated image event witness", TargetContext.HTML, Boundary.NONE,
                    Carrier.IMG_ERROR, Syntax.SLASH, Encoding.STANDARD, List.of("img/src/onerror", "onerror", "image payload")),
            new Fallback("html-svg-slash", "Slash-separated SVG event witness", TargetContext.HTML, Boundary.NONE,
                    Carrier.SVG_ONLOAD, Syntax.SLASH, Encoding.STANDARD, List.of("svg/onload", "svg", "onload")),
            new Fallback("html-details", "Open details event witness", TargetContext.HTML, Boundary.NONE,
                    Carrier.DETAILS_TOGGLE, Syntax.STANDARD, Encoding.STANDARD, List.of("details", "ontoggle")),
            new Fallback("select-close-img", "Close select before an image witness", TargetContext.SELECT_OPTION,
                    Boundary.CLOSE_SELECT, Carrier.IMG_ERROR, Syntax.STANDARD, Encoding.STANDARD, List.of("</select", "select", "option")),
            new Fallback("textarea-close-svg", "Close textarea before an SVG witness", TargetContext.TEXTAREA,
                    Boundary.CLOSE_TEXTAREA, Carrier.SVG_ONLOAD, Syntax.STANDARD, Encoding.STANDARD, List.of("textarea", "rcdata")),
            new Fallback("title-close-svg", "Close title before an SVG witness", TargetContext.TITLE,
                    Boundary.CLOSE_TITLE, Carrier.SVG_ONLOAD, Syntax.STANDARD, Encoding.STANDARD, List.of("title", "plain-text")),
            new Fallback("style-close-svg", "Close style before an SVG witness", TargetContext.STYLE,
                    Boundary.CLOSE_STYLE, Carrier.SVG_ONLOAD, Syntax.STANDARD, Encoding.STANDARD, List.of("style", "raw text")),
            new Fallback("script-close-svg", "Close script data before an SVG witness", TargetContext.SCRIPT_RAW_TEXT,
                    Boundary.CLOSE_SCRIPT, Carrier.SVG_ONLOAD, Syntax.STANDARD, Encoding.STANDARD, List.of("</script", "script terminator")),
            new Fallback("comment-close-img", "Close an HTML comment before an image witness", TargetContext.COMMENT,
                    Boundary.CLOSE_COMMENT, Carrier.IMG_ERROR, Syntax.STANDARD, Encoding.STANDARD, List.of("comment", "-->")),
            new Fallback("attribute-double", "Double-quoted attribute boundary", TargetContext.ATTRIBUTE_DOUBLE,
                    Boundary.BREAK_DOUBLE_ATTRIBUTE, Carrier.IMG_ERROR, Syntax.STANDARD, Encoding.STANDARD, List.of("attribute", "double quote", "quoted")),
            new Fallback("attribute-single", "Single-quoted attribute boundary", TargetContext.ATTRIBUTE_SINGLE,
                    Boundary.BREAK_SINGLE_ATTRIBUTE, Carrier.IMG_ERROR, Syntax.STANDARD, Encoding.STANDARD, List.of("attribute", "single quote", "quoted")),
            new Fallback("attribute-unquoted", "Unquoted attribute boundary", TargetContext.ATTRIBUTE_UNQUOTED,
                    Boundary.BREAK_UNQUOTED_ATTRIBUTE, Carrier.SVG_ONLOAD, Syntax.STANDARD, Encoding.STANDARD, List.of("attribute", "unquoted")),
            new Fallback("js-single", "Single-quoted JavaScript string boundary", TargetContext.JS_SINGLE,
                    Boundary.BREAK_JS_SINGLE, Carrier.DIRECT_PROOF, Syntax.STANDARD, Encoding.STANDARD, List.of("javascript string", "script string", "single quote")),
            new Fallback("js-double", "Double-quoted JavaScript string boundary", TargetContext.JS_DOUBLE,
                    Boundary.BREAK_JS_DOUBLE, Carrier.DIRECT_PROOF, Syntax.STANDARD, Encoding.STANDARD, List.of("javascript string", "script string", "double quote")),
            new Fallback("js-template", "JavaScript template expression boundary", TargetContext.JS_TEMPLATE,
                    Boundary.JS_TEMPLATE_EXPRESSION, Carrier.DIRECT_PROOF, Syntax.STANDARD, Encoding.STANDARD, List.of("template literal", "backtick", "expression placeholder")),
            new Fallback("dom-img", "DOM HTML image event witness", TargetContext.DOM_HTML, Boundary.NONE,
                    Carrier.IMG_ERROR, Syntax.SLASH, Encoding.STANDARD, List.of("innerhtml", "dom sink", "dom"))
    );

    private final MemoryService memory;
    private final String model;
    private final URI modelEndpoint;
    private final JsonMapper json = JsonMapper.builder().build();
    private final XssRecipeCompiler compiler = new XssRecipeCompiler();
    private final Map<String, Proposal> proposalCache = new LinkedHashMap<>(16, 0.75f, true);

    @org.springframework.beans.factory.annotation.Autowired
    public XssTestingModule(MemoryService memory, @Value("${huntassist.ollama.model:}") String model) {
        this(memory, model, URI.create("http://127.0.0.1:11434/api/chat"));
    }

    XssTestingModule(MemoryService memory, String model, URI modelEndpoint) {
        this.memory = memory;
        this.model = model == null ? "" : model.strip();
        this.modelEndpoint = requireLoopbackEndpoint(modelEndpoint);
    }

    @Override public TestingService.ModuleInfo info() {
        return new TestingService.ModuleInfo("xss", "XSS browser tests",
                "Cited query, fragment and form checks compiled from vulnerability memory into isolated browser witnesses.");
    }

    @Override public TestingService.Probe baseline() {
        return new TestingService.Probe("baseline", "Harmless marker baseline", "BASELINE", "huntassist-{{NONCE}}",
                "Compare plain reflection before interpreting executable probes.", List.of(),
                "BUILT_IN_BASELINE", "", "");
    }

    @Override public Proposal propose(Input input) {
        MemoryService.State state;
        List<ReferenceText> knowledge = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        synchronized (memory) {
            state = memory.read("xss");
            Map<String, MemoryService.Source> sources = new LinkedHashMap<>();
            state.sources().forEach(source -> sources.put(source.id(), source));
            Map<String, String> originals = new LinkedHashMap<>();
            for (var method : state.methods()) {
                if (method.sourceHashes().entrySet().stream().anyMatch(entry -> !sources.containsKey(entry.getKey())
                        || !entry.getValue().equals(sources.get(entry.getKey()).sha256()))) {
                    warnings.add("Skipped outdated interpretation: " + method.title());
                    continue;
                }
                String structured = bounded(method.title() + "\nWhen: " + method.appliesWhen()
                        + "\nPrerequisites: " + method.prerequisites() + "\nSteps: " + method.steps()
                        + "\nObservations: " + method.observations() + "\nLimits: " + method.limitations(), 2_400);
                StringBuilder searchable = new StringBuilder(structured.toLowerCase(Locale.ROOT));
                List<String> excerpts = new ArrayList<>();
                for (String sourceId : method.sourceIds()) {
                    String original = originals.computeIfAbsent(sourceId, id -> memory.sourceContent("xss", id));
                    searchable.append('\n').append(original.toLowerCase(Locale.ROOT));
                    String sourceTitle = sources.containsKey(sourceId) ? sources.get(sourceId).title() : sourceId;
                    for (String excerpt : excerpts(original, contextTerms(input.contextHint()), 1_300, 2)) {
                        if (excerpts.size() >= 4) break;
                        excerpts.add("Source " + sourceTitle + " [" + sourceId + "]:\n" + excerpt);
                    }
                }
                knowledge.add(new ReferenceText(new TestingService.KnowledgeRef(method.key(), method.title(), "METHOD",
                        method.sourceIds(), method.sourceHashes()), searchable.toString(), structured, List.copyOf(excerpts)));
            }
            for (var lesson : state.lessons()) if (lesson.state().equals("APPROVED")) {
                String lessonText = bounded(lesson.text(), 2_400);
                knowledge.add(new ReferenceText(new TestingService.KnowledgeRef(lesson.id(), lesson.title(),
                        "APPROVED_LESSON", List.of(), Map.of()),
                        (lesson.title() + " " + lesson.text()).toLowerCase(Locale.ROOT), lessonText, List.of()));
            }
        }
        if (knowledge.isEmpty()) {
            throw AppException.invalid("XSS memory needs at least one current structured method or accepted lesson.");
        }
        Set<String> uniqueReferenceIds = new LinkedHashSet<>();
        for (ReferenceText item : knowledge) {
            if (!uniqueReferenceIds.add(item.ref().id())) {
                throw AppException.conflict("XSS memory contains an ambiguous reference identifier. Rename the imported method and try again.");
            }
        }

        warnings.add("Every executable preview is rendered by a fixed Java grammar. Note text and model text are never executed directly.");
        warnings.add("An execution witness applies only to this input and browser context. Reflection alone is a lead; no signal does not prove the page safe.");
        if (input.contextHint().equals("AUTO")) {
            warnings.add("AUTO treats parser contexts as hypotheses. Inspect every generated recipe before running; planning sends no target request.");
        }

        Set<String> allowedReferences = knowledge.stream().map(item -> item.ref().id())
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        if (model.isBlank()) {
            warnings.add("Local model planning is disabled. These are Java-built fallback recipes, not a full translation of the notes.");
            return fallback(input, state.revision(), knowledge, allowedReferences, warnings,
                    "MEMORY_RULES_MODEL_DISABLED");
        }
        if (!model.matches("[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,99}")) {
            warnings.add("The configured local model name is invalid. Java-built fallback recipes were used.");
            return fallback(input, state.revision(), knowledge, allowedReferences, warnings,
                    "MEMORY_RULES_MODEL_INVALID");
        }
        String cacheKey = proposalKey(input, knowledge);
        Proposal cached;
        synchronized (proposalCache) { cached = proposalCache.get(cacheKey); }
        if (cached != null) {
            List<String> cachedWarnings = new ArrayList<>(cached.warnings());
            cachedWarnings.add("Reused a note-based model plan for unchanged executable memory and the same input context.");
            Set<String> referenceIds = cached.references().stream().map(TestingService.KnowledgeRef::id)
                    .collect(java.util.stream.Collectors.toSet());
            return new Proposal(cached.plannerStatus(), state.revision(),
                    citedReferences(knowledge, cached.probes(), referenceIds), cached.probes(), List.copyOf(cachedWarnings));
        }
        Proposal proposal = compileWithModel(input, state.revision(), knowledge, allowedReferences, warnings);
        if (proposal.probes().stream().anyMatch(probe -> probe.origin().equals("MODEL_COMPILED"))) {
            synchronized (proposalCache) {
                proposalCache.put(cacheKey, proposal);
                while (proposalCache.size() > MAX_CACHED_PROPOSALS)
                    proposalCache.remove(proposalCache.keySet().iterator().next());
            }
        }
        return proposal;
    }

    private Proposal compileWithModel(Input input, int revision, List<ReferenceText> knowledge,
                                      Set<String> allowedReferences, List<String> originalWarnings) {
        List<String> warnings = new ArrayList<>(originalWarnings);
        String failureStatus = "MEMORY_RULES_MODEL_UNAVAILABLE";
        String failureDetail = "The local model request did not complete.";
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).proxy(HttpClient.Builder.NO_PROXY).build()) {
            List<Map<String, Object>> promptReferences=modelReferences(knowledge,input);
            Set<String> promptReferenceIds=promptReferences.stream().map(item -> (String)item.get("id"))
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
            Map<String, Object> prompt = modelPrompt(input, promptReferences);
            boolean automatic = input.contextHint().equals("AUTO");
            String system = "You plan bounded XSS parser-context checks from the user's cited memory. "
                    + "Use relevant syntax and transformation ideas in the supplied notes, but express them only through the finite recipe grammar. "
                    + "Plan reusable parser-boundary techniques, not a verdict that a live page is vulnerable. "
                    + "The caller already inferred the requested context; do not demand target-page evidence from methodology notes. "
                    + (automatic
                        ? "For uncertain AUTO context, return up to eight diverse, relevant recipes across distinct parser hypotheses, carriers, or syntax. "
                        : "Return one useful recipe, or two only when their executable carrier or syntax differs. ")
                    + "Do not duplicate equivalent recipes. "
                    + "Skip irrelevant references silently. List unsupported only for a relevant technique that this workflow cannot perform. "
                    + "Never list a reference as unsupported if a recipe cites it. Keep rationales and explanations under 180 characters. "
                    + (input.stored() ? "This workflow supports one ordinary text form submission and same-origin GET readback, including POST/redirect/GET. "
                        + "Stored XSS is supported for that workflow; do not mark it STORED_MULTI_STEP solely because the value persists. "
                        : "This workflow tests the immediate response or DOM; persistent writes and later readback are not selected. ")
                    + "Java will validate and render every recipe. "
                    + XssRecipeCompiler.modelSchema();
            int recipeLimit = automatic ? 8 : 2;
            int unsupportedLimit = automatic ? 4 : 2;
            int predictionLimit = automatic ? 2_200 : 1_600;
            String body = json.writeValueAsString(Map.of("model", model, "stream", false, "think", false,
                    "format", XssRecipeCompiler.modelFormat(input.contextHint(), input.location(), promptReferenceIds,
                            recipeLimit, unsupportedLimit), "keep_alive", "10m",
                    "options", Map.of("temperature", 0, "num_ctx", 6_144, "num_predict", predictionLimit), "messages", List.of(
                            Map.of("role", "system", "content", system),
                            Map.of("role", "user", "content", json.writeValueAsString(prompt)))));
            HttpRequest request = HttpRequest.newBuilder(modelEndpoint).timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArrayConsumer(chunk -> chunk.ifPresent(value -> {
                if (bytes.size() + value.length > MODEL_RESPONSE_LIMIT) throw new IllegalArgumentException("Model output too large");
                bytes.writeBytes(value);
            })));
            if (response.statusCode() != 200) {
                failureDetail = "The local model returned HTTP " + response.statusCode() + ".";
                throw new IllegalStateException("Local model unavailable");
            }
            failureStatus = "MEMORY_RULES_MODEL_INVALID";
            failureDetail = "The local model response envelope was not valid JSON.";
            var envelope = json.readTree(bytes.toString(StandardCharsets.UTF_8));
            if (envelope.path("done_reason").asText("").equals("length")) {
                failureDetail = "The local model reached its output-token limit before finishing the recipe document.";
                throw new IllegalStateException("Truncated local model response");
            }
            String content = envelope.path("message").path("content").asText("");
            XssRecipeCompiler.Compilation result;
            try {
                result = compiler.compileResponse(content, input.contextHint(), input.location(), promptReferenceIds);
            } catch (AppException invalid) {
                // Compiler messages are fixed validation descriptions; never expose model response text.
                failureDetail = invalid.getMessage();
                throw invalid;
            }
            result.rejected().forEach(reason -> warnings.add("Model recipe not used: " + reason));
            result.unsupported().forEach(item -> warnings.add("Unsupported memory technique " + item.referenceId()
                    + " (" + item.reason() + "): " + item.explanation()));
            if (result.recipes().isEmpty() && result.unsupported().isEmpty()) {
                failureDetail = "No recipe or supported limitation passed validation.";
                throw AppException.invalid("The model returned no valid recipes or supported limitations.");
            }
            List<TestingService.Probe> probes = result.recipes().stream()
                    .map(recipe -> probe(recipe, "MODEL_COMPILED")).toList();
            String status = result.rejected().isEmpty() && result.unsupported().isEmpty()
                    ? "MODEL_COMPILED" : "MODEL_PARTIAL";
            Set<String> unsupportedReferences = result.unsupported().stream()
                    .map(XssRecipeCompiler.UnsupportedTechnique::referenceId)
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
            return new Proposal(status, revision, citedReferences(knowledge, probes, unsupportedReferences),
                    probes, List.copyOf(warnings));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AppException(AppException.Code.CANCELLED, "Planning interrupted.");
        } catch (Exception failure) {
            warnings.add(failureStatus.equals("MEMORY_RULES_MODEL_UNAVAILABLE")
                    ? "The local model could not complete planning. " + failureDetail + " Java-built fallback recipes were used."
                    : "The local model did not return a valid constrained recipe. " + failureDetail + " Java-built fallback recipes were used.");
            return fallback(input, revision, knowledge, allowedReferences, warnings, failureStatus);
        }
    }

    private Proposal fallback(Input input, int revision, List<ReferenceText> knowledge,
                              Set<String> allowedReferences, List<String> warnings, String status) {
        List<TestingService.Probe> probes = new ArrayList<>();
        for (Fallback fallback : orderedFallbacks(input)) {
            if (probes.size() == 8 || !applicable(fallback.context(), input)) continue;
            List<String> references = knowledge.stream()
                    .filter(item -> fallback.terms().stream().anyMatch(item.searchable()::contains))
                    .map(item -> item.ref().id()).distinct().limit(3).toList();
            if (references.isEmpty()) continue;
            var recipe = new XssTechniqueRecipe(fallback.id(), fallback.title(), fallback.context(),
                    fallback.boundary(), fallback.carrier(), fallback.syntax(), fallback.encoding(),
                    InputLocation.valueOf(input.location()), references,
                    "The cited memory discusses this parser boundary or syntax. Java rendered a fixed local proof witness; no note payload was copied into execution.");
            try {
                probes.add(probe(compiler.compile(recipe, input.contextHint(), input.location(), allowedReferences),
                        "BUILT_IN_FALLBACK"));
            } catch (AppException ignored) {
                // A fallback that does not match the selected exact context is simply not proposed.
            }
        }
        return new Proposal(status, revision, citedReferences(knowledge, probes, Set.of()),
                List.copyOf(probes), List.copyOf(warnings));
    }

    private static List<Fallback> orderedFallbacks(Input input) {
        if (!input.contextHint().equals("AUTO")) return FALLBACKS;
        List<String> priority=List.of("html-img-slash","select-close-img","textarea-close-svg",
                "script-close-svg","attribute-double","js-single","js-template","dom-img");
        Map<String,Integer> rank=new LinkedHashMap<>();
        for (int index=0;index<priority.size();index++) rank.put(priority.get(index),index);
        return FALLBACKS.stream().sorted(java.util.Comparator.comparingInt(
                item -> rank.getOrDefault(item.id(),priority.size()+FALLBACKS.indexOf(item)))).toList();
    }

    private static TestingService.Probe probe(XssRecipeCompiler.CompiledRecipe recipe, String origin) {
        return new TestingService.Probe(recipe.id(), recipe.title(), recipe.context(), recipe.payloadTemplate(),
                recipe.rationale(), recipe.referenceIds(), origin, recipe.canonicalSpec(), recipe.fingerprint());
    }

    private static List<TestingService.KnowledgeRef> citedReferences(List<ReferenceText> knowledge,
                                                                     List<TestingService.Probe> probes,
                                                                     Set<String> additionalReferences) {
        Set<String> cited = probes.stream().flatMap(probe -> probe.referenceIds().stream())
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        cited.addAll(additionalReferences);
        return knowledge.stream().map(ReferenceText::ref).filter(ref -> cited.contains(ref.id())).toList();
    }

    private static boolean applicable(TargetContext context, Input input) {
        if (input.location().equals("FRAGMENT")) return context == TargetContext.DOM_HTML;
        String hint = input.contextHint();
        if (hint.equals("AUTO")) return true;
        return switch (hint) {
            case "HTML_TEXT" -> context == TargetContext.HTML;
            case "HTML" -> Set.of(TargetContext.HTML,TargetContext.SELECT_OPTION,TargetContext.TEXTAREA,
                    TargetContext.TITLE,TargetContext.STYLE,TargetContext.SCRIPT_RAW_TEXT,
                    TargetContext.COMMENT).contains(context);
            case "ATTRIBUTE" -> Set.of(TargetContext.ATTRIBUTE_DOUBLE, TargetContext.ATTRIBUTE_SINGLE,
                    TargetContext.ATTRIBUTE_UNQUOTED).contains(context);
            case "HTML_ATTRIBUTE_DOUBLE" -> context == TargetContext.ATTRIBUTE_DOUBLE;
            case "HTML_ATTRIBUTE_SINGLE" -> context == TargetContext.ATTRIBUTE_SINGLE;
            case "HTML_ATTRIBUTE_UNQUOTED" -> context == TargetContext.ATTRIBUTE_UNQUOTED;
            case "HTML_COMMENT" -> context == TargetContext.COMMENT;
            case "SELECT_OPTION" -> context == TargetContext.SELECT_OPTION;
            case "RCDATA_TEXTAREA" -> context == TargetContext.TEXTAREA;
            case "RCDATA_TITLE" -> context == TargetContext.TITLE;
            case "RAWTEXT_STYLE" -> context == TargetContext.STYLE;
            case "SCRIPT_DATA" -> context == TargetContext.SCRIPT_RAW_TEXT;
            case "JS_STRING" -> Set.of(TargetContext.JS_SINGLE, TargetContext.JS_DOUBLE).contains(context);
            case "JS_STRING_SINGLE" -> context == TargetContext.JS_SINGLE;
            case "JS_STRING_DOUBLE" -> context == TargetContext.JS_DOUBLE;
            case "TEMPLATE_LITERAL", "JS_TEMPLATE" -> context == TargetContext.JS_TEMPLATE;
            case "DOM", "DOM_HTML" -> context == TargetContext.DOM_HTML;
            default -> false;
        };
    }

    private List<Map<String, Object>> modelReferences(List<ReferenceText> knowledge, Input input) {
        List<ReferenceText> methods=knowledge.stream().filter(item -> item.ref().kind().equals("METHOD"))
                .sorted(java.util.Comparator.comparingInt((ReferenceText item) -> relevance(item,input.contextHint())).reversed())
                .toList();
        List<ReferenceText> lessons=knowledge.stream().filter(item -> item.ref().kind().equals("APPROVED_LESSON"))
                .sorted(java.util.Comparator.comparingInt((ReferenceText item) -> relevance(item,input.contextHint())).reversed())
                .toList();
        List<ReferenceText> ordered=new ArrayList<>();
        int methodIndex=0,lessonIndex=0;
        while (methodIndex<methods.size() || lessonIndex<lessons.size()) {
            if (methodIndex<methods.size()) ordered.add(methods.get(methodIndex++));
            if (lessonIndex<lessons.size()) ordered.add(lessons.get(lessonIndex++));
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (ReferenceText item : ordered) {
            if (result.size() == 4) break;
            String excerpts = String.join("\n\n", item.noteExcerpts());
            String text = item.structured() + (excerpts.isBlank() ? "" : "\n\nOriginal note excerpts:\n" + excerpts);
            int perReference=item.ref().kind().equals("APPROVED_LESSON") ? 1_000 : 2_000;
            text = bounded(text, perReference);
            Map<String,Object> candidate = promptReference(item, text);
            List<Map<String,Object>> trial = new ArrayList<>(result);
            trial.add(candidate);
            if (serializedPromptLength(input, trial) <= MODEL_KNOWLEDGE_LIMIT) {
                result.add(candidate);
                continue;
            }

            int low = 0, high = text.length(), best = -1;
            while (low <= high) {
                int middle = (low + high) >>> 1;
                Map<String,Object> shortened = promptReference(item, bounded(text, middle));
                trial.set(trial.size() - 1, shortened);
                if (serializedPromptLength(input, trial) <= MODEL_KNOWLEDGE_LIMIT) {
                    best = middle;
                    low = middle + 1;
                } else high = middle - 1;
            }
            if (best >= 300) result.add(promptReference(item, bounded(text, best)));
            break;
        }
        return List.copyOf(result);
    }

    private static Map<String,Object> promptReference(ReferenceText item, String knowledge) {
        return Map.of("id", item.ref().id(), "title", item.ref().title(),
                "kind", item.ref().kind(), "knowledge", knowledge);
    }

    private int serializedPromptLength(Input input, List<Map<String,Object>> references) {
        return json.writeValueAsString(modelPrompt(input, references)).length();
    }

    private static Map<String,Object> modelPrompt(Input input, List<Map<String,Object>> references) {
        return Map.of("requestedContext", input.contextHint(), "inputLocation", input.location(),
                "workflow", input.stored() ? "CLASSIC_FORM_WRITE_AND_GET_READBACK" : "IMMEDIATE_RESPONSE_OR_DOM",
                "memoryReferences", references);
    }

    private String proposalKey(Input input, List<ReferenceText> knowledge) {
        // Draft lessons/revision counters are absent from executable knowledge. Approved lessons,
        // method edits, source hashes/content, parser context and workflow all invalidate this key.
        String canonical = json.writeValueAsString(Map.of("context", input.contextHint(), "location", input.location(),
                "stored", input.stored(), "knowledge", knowledge));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static int relevance(ReferenceText item,String hint) {
        int score=0;
        for (String term:contextTerms(hint)) if (item.searchable().contains(term.toLowerCase(Locale.ROOT))) score++;
        return score;
    }

    private static List<String> contextTerms(String hint) {
        return switch (hint) {
            case "SELECT_OPTION" -> List.of("</select", "option", "select");
            case "RCDATA_TEXTAREA" -> List.of("textarea", "rcdata", "</textarea");
            case "RCDATA_TITLE" -> List.of("title", "plain-text", "</title");
            case "RAWTEXT_STYLE" -> List.of("style", "raw text", "</style");
            case "SCRIPT_DATA" -> List.of("</script", "script terminator", "script string");
            case "HTML_COMMENT" -> List.of("comment", "-->", "html parser");
            case "HTML_ATTRIBUTE_DOUBLE", "HTML_ATTRIBUTE_SINGLE", "HTML_ATTRIBUTE_UNQUOTED", "ATTRIBUTE" ->
                    List.of("attribute", "quote", "onerror", "onfocus");
            case "JS_STRING_SINGLE", "JS_STRING_DOUBLE", "JS_STRING" ->
                    List.of("javascript string", "script string", "</script", "quote");
            case "JS_TEMPLATE", "TEMPLATE_LITERAL" -> List.of("template literal", "backtick", "${");
            case "DOM_HTML", "DOM" -> List.of("innerhtml", "dom", "fragment", "onerror");
            default -> List.of("</select", "img/src/onerror", "svg/onload", "details", "</script",
                    "attribute", "template literal", "innerhtml");
        };
    }

    private static List<String> excerpts(String original, List<String> terms, int window, int max) {
        if (original == null || original.isBlank()) return List.of();
        String lower = original.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        List<Integer> positions = new ArrayList<>();
        for (String term : terms) {
            int at = lower.indexOf(term.toLowerCase(Locale.ROOT));
            if (at >= 0 && positions.stream().noneMatch(existing -> Math.abs(existing - at) < window / 2)) positions.add(at);
            if (positions.size() >= max) break;
        }
        if (positions.isEmpty()) positions.add(0);
        for (int at : positions) {
            int start = Math.max(0, at - window / 3);
            int end = Math.min(original.length(), start + window);
            result.add(original.substring(start, end).replace('\u0000', ' ').strip());
        }
        return List.copyOf(result);
    }

    private static String bounded(String text, int limit) {
        String clean = text == null ? "" : text.replace('\u0000', ' ');
        if (clean.length()<=limit) return clean;
        String suffix=" [excerpt]";
        if (limit<=suffix.length()) return clean.substring(0,limit);
        return clean.substring(0,limit-suffix.length())+suffix;
    }

    private static URI requireLoopbackEndpoint(URI endpoint) {
        if (endpoint == null || !"http".equals(endpoint.getScheme()) || endpoint.getHost() == null
                || !(endpoint.getHost().equals("127.0.0.1") || endpoint.getHost().equals("localhost"))
                || endpoint.getUserInfo() != null || endpoint.getFragment() != null) {
            throw new IllegalArgumentException("The XSS planner model endpoint must be local HTTP.");
        }
        return endpoint;
    }
}
