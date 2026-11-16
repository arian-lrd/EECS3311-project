package ca.yorku.eecs3311.huntassist.review;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TemplateSourceReviewServiceTest {
    private final UUID project = UUID.randomUUID();
    private final ProjectService projects = mock(ProjectService.class);
    private final TemplateSourceReviewService service = new TemplateSourceReviewService(projects);

    @Test
    void reportsBothRawOutputFormsAtTheirOriginalLocations() {
        var report = review("""
                <main>
                  <p th:text="${title}"></p>
                  <p th:utext="${summary}"></p>
                  <p>Featured [(${description})] and [[${title}]]</p>
                  <aside data-th-utext="*{footer}"></aside>
                </main>
                """);
        assertThat(report.filename()).isEqualTo("page.html");
        assertThat(report.findings()).extracting("ruleId", "line", "column").containsExactly(
                tuple("THYMELEAF-001", 3, 6), tuple("THYMELEAF-002", 4, 15), tuple("THYMELEAF-001", 5, 10));
        assertThat(report.findings().getFirst().remediation()).contains("th:text");
        assertThat(report.findings().get(1).remediation()).contains("[[...]]");
        assertThat(report.toString()).doesNotContain("${summary}", "${description}");
    }

    @Test
    void ignoresEscapedTextCommentsStaticLiteralsAndDisabledInlining() {
        assertThat(review("""
                <!-- <div th:utext="${commentExample}">[(${anotherExample})]</div> -->
                <section th:inline="none"><p>[(${literalExample})]</p></section>
                <p th:text="${heading}">[[${heading}]]</p>
                <p th:utext="'Constant markup'">[('Constant text')]</p>
                <p th:utext="'Display the syntax ${example}'"></p>
                """).findings()).isEmpty();
    }

    @Test
    void locatesInlineExpressionsAfterCrLfAndWithNestedQuotedDelimiters() {
        var report = review("<p>Heading</p>\r\n<p>[( ${labels['label)]']} )]</p>");
        assertThat(report.findings()).extracting("ruleId", "line", "column")
                .containsExactly(tuple("THYMELEAF-002", 2, 4));
    }

    @Test
    void limitsReportedFindingsAndCountsTheRest() {
        var report = review("<p th:utext=\"${summary}\"></p>\n".repeat(102));
        assertThat(report.findings()).hasSize(100);
        assertThat(report.omittedFindings()).isEqualTo(2);
        assertThat(report.findings().getLast().line()).isEqualTo(100);
    }

    @Test
    void rejectsWrongExtensionOversizedFilesAndInvalidUtf8() {
        assertThatExceptionOfType(AppException.class).isThrownBy(() ->
                service.review(project, "page.txt", source("<p>Text</p>"))).withMessageContaining(".html");
        assertThatExceptionOfType(AppException.class).isThrownBy(() ->
                service.review(project, "page.htm", new ByteArrayInputStream(new byte[512 * 1024 + 1])))
                .withMessageContaining("512 KiB");
        assertThatExceptionOfType(AppException.class).isThrownBy(() ->
                service.review(project, "page.html", new ByteArrayInputStream(new byte[] {(byte) 0xff})))
                .withMessageContaining("UTF-8");
    }

    @Test
    void requiresAnExistingWorkspaceBeforeProcessingTheFile() {
        when(projects.require(project)).thenThrow(AppException.notFound("Project not found."));
        assertThatExceptionOfType(AppException.class).isThrownBy(() ->
                service.review(project, "page.html", source("<p>Text</p>"))).withMessage("Project not found.");
    }

    private TemplateSourceReviewService.Report review(String html) {
        return service.review(project, "folder/page.html", source(html));
    }

    private static ByteArrayInputStream source(String html) {
        return new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8));
    }
}
