package ca.yorku.eecs3311.huntassist.presentation.web;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.memory.MemoryInterpreter;
import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.datasource.url=jdbc:h2:mem:memory-browser-tests;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "huntassist.ollama.model=", "logging.level.root=OFF"
})
class MemoryControllerTest {
    @TempDir static Path temporary;
    @Autowired WebApplicationContext context;
    @Autowired MemoryService memory;
    private MockMvc browser;

    @DynamicPropertySource
    static void memoryProperties(DynamicPropertyRegistry properties) throws java.io.IOException {
        String location = temporary.toRealPath().resolve("memory").toString();
        properties.add("huntassist.memory-root", () -> location);
    }

    @BeforeEach
    void prepareBrowser() {
        browser = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void rendersOriginalCodeInertAndRequiresReviewBeforeUsingATaughtLesson() throws Exception {
        String original = "# Original notes\n\n```html\n<script>window.memorySourceRan = true;</script>\n```\n";
        var source = new MemoryService.SourceInput("nested-payload-page", "Nested payload notes",
                "https://www.notion.so/example", "parent-xss-page", "2026-11-12T00:00:00Z", original,
                List.of("An image attachment could not be extracted."));
        var method = new MemoryService.MethodInput("context-review", "Understand the rendering context",
                List.of("HTML rendering"), List.of("Authorized test account"),
                List.of("Compare the observed context with the source notes."), List.of("Encoding varies by context."),
                List.of("A reflection is not proof of script execution."), List.of(source.id()));
        var bundle = new MemoryService.Bundle(1, "xss", List.of(source), List.of(method));
        String serialized = JsonMapper.builder().build().writeValueAsString(bundle);
        memory.importBundle(new ByteArrayInputStream(serialized.getBytes(StandardCharsets.UTF_8)));

        var page = browser.perform(get("/memory/xss").param("source", source.id())
                        .header("Host", "127.0.0.1:8765"))
                .andExpect(status().isOk()).andReturn();
        var document = Jsoup.parse(page.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(document.selectFirst("#original pre").wholeText()).isEqualTo(original);
        assertThat(document.select("script")).isEmpty();
        assertThat(document.text()).contains("parent-xss-page", "Understand the rendering context",
                "An image attachment could not be extracted.");
        assertThat(page.getResponse().getHeader("Content-Security-Policy")).contains("default-src 'none'");
        var session = (MockHttpSession) page.getRequest().getSession();
        String token = document.selectFirst("input[name=_csrf]").val();

        browser.perform(post("/memory/xss/teach").header("Host", "127.0.0.1:8765").session(session)
                        .param("title", "Widget rendering").param("text", "Check the widget renderer separately."))
                .andExpect(status().isForbidden());
        assertThat(memory.read("xss").lessons()).isEmpty();

        browser.perform(post("/memory/xss/teach").header("Host", "127.0.0.1:8765").session(session)
                        .param("_csrf", token).param("title", "Widget rendering")
                        .param("text", "Check the widget renderer separately.").param("sourceResultId", "review-42"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/memory/xss"));
        var lesson = memory.read("xss").lessons().getFirst();
        assertThat(lesson.state()).isEqualTo("DRAFT");
        assertThat(memory.context("xss", "widget")).doesNotContain("Check the widget renderer separately.");

        browser.perform(post("/memory/xss/lessons/" + lesson.id() + "/decision")
                        .header("Host", "127.0.0.1:8765").session(session)
                        .param("_csrf", token).param("decision", "APPROVE"))
                .andExpect(status().is3xxRedirection());
        assertThat(memory.context("xss", "widget")).contains("Check the widget renderer separately.");

        browser.perform(get("/memory/xss").header("Host", "127.0.0.1:8765").param("q", "widget"))
                .andExpect(status().isOk());
    }

    @Test
    void teachesANewCategoryWithoutAWorkspaceAndLeavesDisabledInterpretationUnchanged() throws Exception {
        var page = browser.perform(get("/memory").header("Host", "localhost:8765"))
                .andExpect(status().isOk()).andReturn();
        var document = Jsoup.parse(page.getResponse().getContentAsString(StandardCharsets.UTF_8));
        var session = (MockHttpSession) page.getRequest().getSession();
        String token = document.selectFirst("input[name=_csrf]").val();
        browser.perform(post("/memory/teach").header("Host", "localhost:8765").session(session)
                        .param("_csrf", token).param("bugType", "idor").param("title", "Ownership boundaries")
                        .param("text", "Record the owner of each test fixture."))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/memory/idor"));
        int revision = memory.read("idor").revision();
        var interpretation = browser.perform(post("/memory/idor/interpret")
                        .header("Host", "localhost:8765").session(session).param("_csrf", token))
                .andExpect(status().is3xxRedirection()).andReturn();
        assertThat(memory.read("idor").revision()).isEqualTo(revision);
        browser.perform(get("/memory/idor").header("Host", "localhost:8765")
                        .flashAttrs(interpretation.getFlashMap()))
                .andExpect(status().isOk());
    }

    @Test
    void refusesToAttachAnOldInterpretationToSourcesChangedDuringTheModelCall() {
        String type = "provenance-check";
        var source = new MemoryService.SourceInput("source-one", "Original", "", "", "",
                "Original methodology.", List.of());
        importBundle(new MemoryService.Bundle(1, type, List.of(source), List.of()));
        var derived = new MemoryService.MethodInput("old-content", "Old interpretation", List.of(),
                List.of(), List.of("Based on original methodology."), List.of(), List.of(), List.of(source.id()));
        var concurrentModel = new MemoryInterpreter("") {
            @Override
            public Interpretation interpret(String bugType, List<MemoryService.SourceInput> inputs, int fromChunk) {
                assertThat(inputs.getFirst().content()).isEqualTo("Original methodology.");
                var changed = new MemoryService.SourceInput(source.id(), source.title(), "", "", "",
                        "Revised methodology.", List.of());
                importBundle(new MemoryService.Bundle(1, type, List.of(changed), List.of()));
                return new Interpretation("INTERPRETED", List.of(derived), 1, 1, List.of(), List.of());
            }
        };
        var controller = new MemoryController(memory, concurrentModel, null);

        assertThatThrownBy(() -> controller.interpret(type, 0, false, new RedirectAttributesModelMap()))
                .isInstanceOf(AppException.class)
                .satisfies(failure -> assertThat(((AppException) failure).code()).isEqualTo(AppException.Code.CONFLICT));
        assertThat(memory.read(type).methods()).isEmpty();
        assertThat(memory.sourceContent(type, source.id())).isEqualTo("Revised methodology.");
    }

    private void importBundle(MemoryService.Bundle bundle) {
        var encoded = JsonMapper.builder().build().writeValueAsString(bundle).getBytes(StandardCharsets.UTF_8);
        memory.importBundle(new ByteArrayInputStream(encoded));
    }
}
