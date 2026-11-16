package ca.yorku.eecs3311.huntassist.presentation.web;

import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.testing.TestingService;
import ca.yorku.eecs3311.huntassist.testing.XssAutoScanService;
import ca.yorku.eecs3311.huntassist.testing.browser.EphemeralBrowserSession;
import ca.yorku.eecs3311.huntassist.testing.browser.InteractiveLoginService;
import ca.yorku.eecs3311.huntassist.testing.xss.XssRecipeCompiler;
import ca.yorku.eecs3311.huntassist.testing.xss.XssTechniqueRecipe;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:h2:mem:testing-browser-ui;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "huntassist.ollama.model=", "logging.level.root=OFF"
})
class TestingControllerTest {
    @TempDir static Path temporary;
    @Autowired WebApplicationContext context;
    @Autowired ProjectService projects;
    @MockitoBean TestingService testing;
    @MockitoBean XssAutoScanService scans;
    @MockitoBean InteractiveLoginService login;
    private MockMvc web;
    private UUID project;
    private static final String HOST = "127.0.0.1:8765";
    private static final String TARGET = "http://127.0.0.1:8787/reflected?q=hello";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) throws java.io.IOException {
        String path = temporary.toRealPath().resolve("memory").toString();
        properties.add("huntassist.memory-root", () -> path);
    }

    @BeforeEach
    void setup() {
        web = MockMvcBuilders.webAppContextSetup(context).build();
        project = projects.create("UI test workspace", List.of("127.0.0.1"), List.of(), "Local fixture only").id();
        when(testing.modules()).thenReturn(List.of(new TestingService.ModuleInfo("xss", "XSS", "Browser proof")));
        when(testing.plans(project)).thenReturn(List.of());
        when(testing.history(project)).thenReturn(List.of());
        when(scans.history(project)).thenReturn(List.of());
    }

    @Test
    void scansFromOneUrlFieldAndRendersAnEscapedAggregateResult() throws Exception {
        var initial = web.perform(get(route()).header("Host", HOST)).andExpect(status().isOk()).andReturn();
        var document = Jsoup.parse(initial.getResponse().getContentAsString(StandardCharsets.UTF_8));
        var session = (MockHttpSession) initial.getRequest().getSession();
        String csrf = document.selectFirst("form[action$='/scans'] input[name=_csrf]").val();
        assertThat(document.selectFirst("form[action$='/scans'] input[name=url]")).isNotNull();
        assertThat(document.selectFirst("form[action$='/scans'] input[name=parameter]")).isNull();
        assertThat(document.text()).contains("Quick XSS scan", "Scan this site for XSS", "Advanced testing controls");

        UUID scanId = UUID.randomUUID();
        UUID planId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        String maliciousDisplay = "http://127.0.0.1:8787/reflect?q=</code><script>bad()</script>";
        var attempt = new XssAutoScanService.Attempt(maliciousDisplay, "q", "QUERY", "GET_FORM",
                "HTML_TEXT", "EXECUTION_OBSERVED", true, true, planId, runId,
                List.of("Unique browser proof observed"));
        var scan = new XssAutoScanService.Scan(scanId, project, TARGET, "COMPLETED", Instant.now(),
                Instant.now(), 1, 0, List.of(attempt), List.of("Bounded to one page"));
        Map<String,String> sessionHeaders = Map.of("Cookie", "fixture=session", "Authorization", "Bearer fixture");
        when(scans.start(project, TARGET, sessionHeaders)).thenReturn(scan);
        when(scans.show(project, scanId)).thenReturn(scan);

        web.perform(post(route() + "/scans").session(session).header("Host", HOST).param("url", TARGET))
                .andExpect(status().isForbidden());
        var submitted = web.perform(post(route() + "/scans").session(session).header("Host", HOST)
                        .param("_csrf", csrf).param("url", TARGET)
                        .param("cookie", "fixture=session").param("authorization", "Bearer fixture"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(route() + "?scan=" + scanId + "#scan-result")).andReturn();
        assertThat(submitted.getFlashMap().toString()).contains("scan started")
                .doesNotContain("scan finished", "fixture=session", "Bearer fixture");
        verify(scans).start(project, TARGET, sessionHeaders);
        verify(testing, never()).plan(any(), any(), any(), any(), any(), any(), any());
        verify(testing, never()).run(any(), any(), anyMap());

        var rendered = web.perform(get(route()).param("scan", scanId.toString()).header("Host", HOST))
                .andExpect(status().isOk()).andReturn();
        var result = Jsoup.parse(rendered.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(result.select("#scan-result script")).isEmpty();
        assertThat(result.selectFirst("#scan-result").text()).contains("Inputs discovered 1",
                "Reflected inputs 1", "Memory-backed tests run 1", "Browser execution observed 1",
                maliciousDisplay, "Unique browser proof observed");
        assertThat(rendered.getResponse().getContentAsString()).doesNotContain("<script>bad()</script>",
                "fixture=session", "Bearer fixture");
    }

    @Test
    void runningScanOffersProgressRefreshWithoutClaimingThereAreNoInputsYet() throws Exception {
        UUID scanId = UUID.randomUUID();
        var running = new XssAutoScanService.Scan(scanId, project, TARGET, "RUNNING", Instant.now(),
                null, 0, 0, List.of(), List.of("Bounded discovery is in progress"));
        when(scans.show(project, scanId)).thenReturn(running);
        var response = web.perform(get(route()).param("scan", scanId.toString()).header("Host", HOST))
                .andExpect(status().isOk()).andReturn().getResponse();
        var result = Jsoup.parse(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(result.selectFirst("#scan-result").text()).contains("running in the background",
                "Refresh scan progress", "still discovering or checking inputs", "Started");
        assertThat(result.selectFirst("#scan-result").text()).doesNotContain("No supported input was available");
        var refresh = result.selectFirst("#scan-result form[method=get]");
        assertThat(refresh).isNotNull();
        // A fragment would allow identical GET submissions to stay in the current document.
        assertThat(refresh.attr("action")).isEqualTo(route()).doesNotContain("#");
        assertThat(refresh.selectFirst("input[type=hidden][name=scan]").val()).isEqualTo(scanId.toString());
        assertThat(refresh.selectFirst("button[type=submit]").text()).isEqualTo("Refresh scan progress");
        assertThat(result.select("script")).isEmpty();
        assertThat(response.getHeader("Content-Security-Policy")).contains("default-src 'none'")
                .doesNotContain("script-src");
    }

    @Test
    void separatesPlanningFromExecutionAndRendersPayloadsAndEvidenceAsText() throws Exception {
        var initial = web.perform(get(route()).header("Host", HOST)).andExpect(status().isOk()).andReturn();
        var document = Jsoup.parse(initial.getResponse().getContentAsString(StandardCharsets.UTF_8));
        var session = (MockHttpSession) initial.getRequest().getSession();
        String csrf = document.selectFirst("input[name=_csrf]").val();
        var plan = plan();
        when(testing.plan(project, "xss", TARGET, "q", "QUERY", "HTML_TEXT", null)).thenReturn(plan);
        when(testing.show(project, plan.id())).thenReturn(plan);

        web.perform(post(route() + "/plans").session(session).header("Host", HOST)
                        .param("url", TARGET).param("parameter", "q").param("contextHint", "HTML_TEXT"))
                .andExpect(status().isForbidden());
        web.perform(post(route() + "/plans").session(session).header("Host", HOST).param("_csrf", csrf)
                        .param("url", TARGET).param("parameter", "q").param("contextHint", "HTML_TEXT"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(route() + "?plan=" + plan.id() + "#test-plan"));
        verify(testing, never()).run(any(), any(), anyMap());

        var preview = web.perform(get(route()).param("plan", plan.id().toString()).header("Host", HOST))
                .andExpect(status().isOk()).andReturn();
        var previewDocument = Jsoup.parse(preview.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(previewDocument.select("script")).isEmpty();
        assertThat(previewDocument.selectFirst("#test-plan pre").wholeText()).isEqualTo(plan.probes().getFirst().payloadTemplate());
        assertThat(previewDocument.text()).contains("source-page", "Memory revision", "MODEL COMPILED",
                "Java validated", "Run these tests", plan.probes().getFirst().recipeFingerprint());
        assertThat(previewDocument.selectFirst("#test-plan ol.review-list details pre").wholeText())
                .isEqualTo(plan.probes().getFirst().recipeSpec());

        var outcome = new TestingService.ProbeOutcome("html", "HTML reflection", TARGET, "EXECUTION_OBSERVED", 200,
                true, true, "<script>response()</script>", "<img src=x onerror=example()>", 1, 2, List.of("Unique proof observed"));
        var run = new TestingService.Run(UUID.randomUUID(), project, plan.id(), "COMPLETED", Instant.now(), Instant.now(),
                List.of(outcome), "lesson-123", List.of());
        when(testing.run(project, plan.id(), Map.of("Cookie", "fixture=session", "Authorization", "Bearer fixture"))).thenReturn(run);
        when(testing.result(project, run.id())).thenReturn(run);
        web.perform(post(route() + "/plans/" + plan.id() + "/run").session(session).header("Host", HOST))
                .andExpect(status().isForbidden());
        var executed = web.perform(post(route() + "/plans/" + plan.id() + "/run").session(session).header("Host", HOST)
                        .param("_csrf", csrf).param("cookie", "fixture=session").param("authorization", "Bearer fixture"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(route() + "?run=" + run.id() + "#test-result")).andReturn();
        assertThat(executed.getFlashMap().toString()).doesNotContain("fixture=session", "Bearer fixture");
        var resultPage = web.perform(get(route()).param("run", run.id().toString()).header("Host", HOST))
                .andExpect(status().isOk()).andReturn();
        var result = Jsoup.parse(resultPage.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(result.select("script")).isEmpty();
        assertThat(result.select("#test-result pre").getFirst().wholeText()).isEqualTo(outcome.responseExcerpt());
        assertThat(result.text()).contains("Observed in the browser", "lesson-123", "1 blocked");
        assertThat(result.select("input[name=cookie],input[name=authorization]")).allSatisfy(field -> assertThat(field.val()).isEmpty());
    }

    @Test
    void selectsAnExactCaptureUrlWithoutReplayingOrPersistingTheCapture() throws Exception {
        var initial = web.perform(get(route()).header("Host", HOST)).andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) initial.getRequest().getSession();
        String csrf = Jsoup.parse(initial.getResponse().getContentAsString()).selectFirst("input[name=_csrf]").val();
        String har = """
                {"log":{"entries":[{"request":{"method":"GET","url":"http://127.0.0.1:8787/reflected?q=hello%20there","headers":[]},"response":{"status":200,"headers":[],"content":{"mimeType":"text/html"}}}]}}
                """;
        var upload = new MockMultipartFile("file", "capture.har", "application/json", har.getBytes(StandardCharsets.UTF_8));
        var selected = web.perform(multipart(route() + "/capture").file(upload).session(session).header("Host", HOST).param("_csrf", csrf))
                .andExpect(status().isOk()).andReturn();
        var document = Jsoup.parse(selected.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(document.text()).contains("Entry 1", "q=hello%20there");
        var chosen = web.perform(post(route() + "/choose").session(session).header("Host", HOST).param("_csrf", csrf)
                        .param("url", "http://127.0.0.1:8787/reflected?q=hello%20there").param("parameter", "q"))
                .andExpect(status().isOk()).andReturn();
        var form = Jsoup.parse(chosen.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(form.selectFirst("input[name=url]").val()).isEqualTo("http://127.0.0.1:8787/reflected?q=hello%20there");
        assertThat(form.selectFirst("input[name=parameter]").val()).isEqualTo("q");
        verify(testing, never()).run(any(), any(), anyMap());
        verify(testing, never()).plan(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void capturedSignInIsCsrfProtectedAndBoundToOneWorkspace() throws Exception {
        var initial = web.perform(get(route()).header("Host", HOST)).andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) initial.getRequest().getSession();
        String csrf = Jsoup.parse(initial.getResponse().getContentAsString())
                .selectFirst("input[name=_csrf]").val();
        String loginUrl = "http://127.0.0.1:8787/login";
        String secret = "captured-site-secret";
        EphemeralBrowserSession captured = EphemeralBrowserSession.fromStorageState("""
                {"cookies":[{"name":"sid","value":"captured-site-secret","domain":"127.0.0.1",
                "path":"/","expires":-1,"httpOnly":true,"secure":false,"sameSite":"Lax"}],"origins":[]}
                """);
        when(login.capture(project, loginUrl)).thenReturn(captured);

        web.perform(post(route() + "/session/login").session(session).header("Host", HOST)
                        .param("loginUrl", loginUrl))
                .andExpect(status().isForbidden());
        var signedIn = web.perform(post(route() + "/session/login").session(session).header("Host", HOST)
                        .param("_csrf", csrf).param("loginUrl", loginUrl))
                .andExpect(status().is3xxRedirection()).andReturn();
        assertThat(signedIn.getFlashMap().toString()).doesNotContain(secret);
        java.util.Collections.list(session.getAttributeNames()).forEach(name ->
                assertThat(String.valueOf(session.getAttribute(name))).doesNotContain(secret));

        var firstScan = new XssAutoScanService.Scan(UUID.randomUUID(), project, TARGET, "COMPLETED",
                Instant.now(), Instant.now(), 0, 0, List.of(), List.of());
        when(scans.start(project, TARGET, captured)).thenReturn(firstScan);
        web.perform(post(route() + "/scans").session(session).header("Host", HOST)
                        .param("_csrf", csrf).param("url", TARGET))
                .andExpect(status().is3xxRedirection());
        verify(scans).start(project, TARGET, captured);

        UUID other = projects.create("Other workspace", List.of("other.example.test"), List.of(), "").id();
        String otherTarget = "https://other.example.test/search?q=hello";
        var otherScan = new XssAutoScanService.Scan(UUID.randomUUID(), other, otherTarget, "COMPLETED",
                Instant.now(), Instant.now(), 0, 0, List.of(), List.of());
        when(scans.start(other, otherTarget, Map.of())).thenReturn(otherScan);
        web.perform(post("/projects/" + other + "/testing/scans").session(session).header("Host", HOST)
                        .param("_csrf", csrf).param("url", otherTarget))
                .andExpect(status().is3xxRedirection());

        verify(scans).start(other, otherTarget, Map.of());
        verify(scans, never()).start(eq(other), eq(otherTarget), any(EphemeralBrowserSession.class));
    }

    private String route() { return "/projects/" + project + "/testing"; }

    private TestingService.Plan plan() {
        var source = new TestingService.KnowledgeRef("method-one", "Memory revision reference", "METHOD", List.of("source-page"), Map.of("source-page", "a".repeat(64)));
        var recipe = new XssTechniqueRecipe("html", "HTML reflection", XssTechniqueRecipe.TargetContext.HTML,
                XssTechniqueRecipe.Boundary.NONE, XssTechniqueRecipe.Carrier.SCRIPT_ELEMENT,
                XssTechniqueRecipe.Syntax.STANDARD, XssTechniqueRecipe.Encoding.STANDARD,
                XssTechniqueRecipe.InputLocation.QUERY, List.of(source.id()),
                "Inspect the <script>context</script> from the notes.");
        var compiled = new XssRecipeCompiler().compile(recipe, "HTML_TEXT", "QUERY", java.util.Set.of(source.id()));
        var probe = new TestingService.Probe(compiled.id(), compiled.title(), compiled.context(), compiled.payloadTemplate(),
                compiled.rationale(), compiled.referenceIds(), "MODEL_COMPILED", compiled.canonicalSpec(), compiled.fingerprint());
        return new TestingService.Plan(UUID.randomUUID(), project, "xss", TARGET, "q", "QUERY", "HTML_TEXT", null,
                Instant.now(), "MODEL_COMPILED", 4, List.of(source), List.of(probe), List.of("Synthetic test plan"), 64);
    }
}
