package ca.yorku.eecs3311.huntassist.memory;

import ca.yorku.eecs3311.huntassist.application.AppException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MemoryServiceTest {
    @TempDir Path temporary;
    private MemoryService memory;
    private Path root;
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    @BeforeEach
    void setup() throws Exception {
        root = temporary.toRealPath().resolve("memory");
        memory = new MemoryService(root.toString());
    }

    @Test
    void preservesExactSourceIncludingCodeLongSectionsAndUnicode() throws Exception {
        String content = "# Original notes\r\n\r\n```html\r\n<pre>Literal source & sample</pre>\r\n```\r\n"
                + "مثال 🔎\n" + "Long methodology context. ".repeat(250);
        var imported = memory.importBundle(bundle("xss", List.of(source("page-1", content)), List.of(method("rendering", "page-1"))));
        assertThat(imported.revision()).isEqualTo(1);
        assertThat(memory.sourceContent("xss", "page-1")).isEqualTo(content);
        Path snapshot = root.resolve("xss").resolve(imported.sources().getFirst().path());
        assertThat(Files.readAllBytes(snapshot)).containsExactly(content.getBytes(StandardCharsets.UTF_8));
        assertThat(Files.readString(root.resolve("xss/MEMORY.md"))).contains("Structured methodologies", "Rendering context");
        assertThat(imported.sources().getFirst().gaps()).containsExactly("Embedded image has not been transcribed.");
        assertThat(memory.sourceInputs("xss").getFirst().content()).isEqualTo(content);
        assertThat(memory.list()).singleElement().satisfies(summary -> {
            assertThat(summary.bugType()).isEqualTo("xss");
            assertThat(summary.sources()).isEqualTo(1);
            assertThat(summary.methods()).isEqualTo(1);
        });
    }

    @Test
    void importsAreIdempotentAndUpdatedSourceDoesNotRewriteTheInterpretation() throws Exception {
        var original = memory.importBundle(bundle("idor", List.of(source("page-1", "Original owner checks")),
                List.of(method("ownership", "page-1"))));
        var repeated = memory.importBundle(bundle("idor", List.of(source("page-1", "Original owner checks")),
                List.of(method("ownership", "page-1"))));
        assertThat(repeated).isEqualTo(original);
        var revised = memory.importBundle(bundle("idor", List.of(source("page-1", "Updated owner checks")), List.of()));
        assertThat(revised.revision()).isEqualTo(2);
        assertThat(revised.methods()).isEqualTo(original.methods());
        assertThat(revised.sources().getFirst().sha256()).isNotEqualTo(original.sources().getFirst().sha256());
        assertThat(Files.readString(root.resolve("idor").resolve(original.sources().getFirst().path())))
                .isEqualTo("Original owner checks");
        assertThat(memory.context("idor", "")).contains("SOURCE HAS CHANGED", "Embedded image has not been transcribed");
        try (var history = Files.list(root.resolve("idor/history"))) {
            assertThat(history.count()).isEqualTo(2);
        }
        assertThat(new MemoryService(root.toString()).read("idor")).isEqualTo(revised);
    }

    @Test
    void teachingCreatesPendingMemoryAndApprovalMakesItRetrievable() {
        assertThat(memory.list()).isEmpty();
        assertThat(Files.exists(root)).isFalse();
        var lesson = memory.teach("access-control", "Ownership rule", "Validate object ownership for each request.", "result-123");
        assertThat(lesson.state()).isEqualTo("DRAFT");
        assertThat(memory.context("access-control", "")).doesNotContain("Validate object ownership");
        assertThat(memory.teach("access-control", "Ownership rule", "Validate object ownership for each request.", "result-123"))
                .isEqualTo(lesson);
        assertThat(memory.read("access-control").revision()).isEqualTo(1);
        var accepted = memory.decideLesson("access-control", lesson.id(), "approve");
        assertThat(accepted.state()).isEqualTo("APPROVED");
        assertThat(memory.context("access-control", "ownership")).contains("Validate object ownership", "result-123");
        assertThat(memory.decideLesson("access-control", lesson.id(), "APPROVED")).isEqualTo(accepted);
        assertThat(memory.read("access-control").revision()).isEqualTo(2);
        assertThatThrownBy(() -> memory.decideLesson("access-control", lesson.id(), "reject"))
                .isInstanceOf(AppException.class);
    }

    @Test
    void rejectedLessonsCanBeCorrectedWithoutChangingHistoricalText() {
        var initial = memory.teach("idor", "Owner rules", "Incomplete observation", "result-123");
        var rejected = memory.decideLesson("idor", initial.id(), "reject");
        assertThat(memory.teach("idor", "Owner rules", "Incomplete observation", "result-123")).isEqualTo(rejected);
        assertThat(memory.read("idor").revision()).isEqualTo(2);
        var correction = memory.teach("idor", "Owner rules", "The corrected observation includes role context.", "result-123");
        assertThat(correction.id()).isNotEqualTo(initial.id());
        assertThat(memory.read("idor").lessons()).hasSize(2);
        assertThat(memory.read("idor").lessons().getFirst().text()).isEqualTo("Incomplete observation");
        assertThat(memory.read("idor").lessons().getFirst().state()).isEqualTo("REJECTED");
    }

    @Test
    void approvedLessonCanBeRetiredWithoutLosingItsHistory() throws Exception {
        var initial = memory.teach("idor", "Owner rules", "An outdated rule", "result-123");
        assertThatThrownBy(() -> memory.decideLesson("idor", initial.id(), "retire")).isInstanceOf(AppException.class);
        memory.decideLesson("idor", initial.id(), "approve");
        assertThat(memory.context("idor", "")).contains("An outdated rule");
        var retired = memory.decideLesson("idor", initial.id(), "retire");
        assertThat(retired.state()).isEqualTo("RETIRED");
        assertThat(memory.context("idor", "")).doesNotContain("An outdated rule");
        assertThat(memory.decideLesson("idor", initial.id(), "retire")).isEqualTo(retired);
        assertThat(memory.teach("idor", "Owner rules", "An outdated rule", "result-123")).isEqualTo(retired);
        assertThat(memory.read("idor").revision()).isEqualTo(3);
        assertThat(new MemoryService(root.toString()).read("idor").lessons()).containsExactly(retired);
        try (var revisions = Files.list(root.resolve("idor/history"))) {
            assertThat(revisions.count()).isEqualTo(3);
        }
        assertThatThrownBy(() -> memory.decideLesson("idor", initial.id(), "approve")).isInstanceOf(AppException.class);
    }

    @Test
    void emptyOriginalPageKeepsItsExactContentAndGap() {
        var empty = new MemoryService.SourceInput("blank-page", "Empty page", "https://notion.so/blank-page",
                "", "", "", List.of("Page has no exported body blocks."));
        var state = memory.importBundle(bundle("xxe", List.of(empty), List.of()));
        assertThat(state.sources()).hasSize(1);
        assertThat(state.sources().getFirst().gaps()).containsExactly("Page has no exported body blocks.");
        assertThat(memory.sourceContent("xxe", "blank-page")).isEmpty();
        assertThat(memory.sourceInputs("xxe")).containsExactly(empty);
        assertThat(state.methods()).isEmpty();
    }

    @Test
    void retryRepairsProjectionAfterStateCommitWithoutDuplicatingLesson() throws Exception {
        Path projection = root.resolve("idor/MEMORY.md");
        Files.createDirectories(projection);
        assertThatThrownBy(() -> memory.teach("idor", "Owner checks", "Pending ownership observation", "result-123"))
                .isInstanceOf(AppException.class);
        assertThat(Files.isRegularFile(root.resolve("idor/state.json"))).isTrue();
        Files.delete(projection);
        var recovered = memory.teach("idor", "Owner checks", "Pending ownership observation", "result-123");
        assertThat(recovered.state()).isEqualTo("DRAFT");
        assertThat(memory.read("idor").lessons()).containsExactly(recovered);
        assertThat(memory.read("idor").revision()).isEqualTo(1);
        assertThat(Files.readString(projection)).contains("Pending ownership observation");
    }

    @Test
    void duplicateImportRepairsStaleGeneratedProjection() throws Exception {
        var original = memory.importBundle(bundle("xss", List.of(source("page-1", "Original notes")),
                List.of(method("rendering", "page-1"))));
        Path projection = root.resolve("xss/MEMORY.md");
        String expected = Files.readString(projection);
        Files.writeString(projection, "stale generated projection");
        var repeated = memory.importBundle(bundle("xss", List.of(source("page-1", "Original notes")),
                List.of(method("rendering", "page-1"))));
        assertThat(repeated).isEqualTo(original);
        assertThat(Files.readString(projection)).isEqualTo(expected);
    }

    @Test
    void validatesWholeBundleBeforeSavingAnything() {
        assertThatThrownBy(() -> memory.importBundle(bundle("xss", List.of(source("page-1", "Intact source")),
                List.of(method("bad-reference", "unknown-page"))))).isInstanceOf(AppException.class);
        assertThat(Files.exists(root)).isFalse();
        assertThatThrownBy(() -> memory.importBundle(bundle("../outside", List.of(source("page-1", "data")), List.of())))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> memory.importBundle(bundle("xss", List.of(source("../outside", "data")), List.of())))
                .isInstanceOf(AppException.class);
        assertThat(Files.exists(root)).isFalse();
    }

    @Test
    void refusesSymlinkCategoryAndTamperedOriginal() throws Exception {
        Files.createDirectories(root);
        Path outside = temporary.toRealPath().resolve("outside");
        Files.createDirectories(outside);
        Files.createSymbolicLink(root.resolve("xss"), outside);
        assertThatThrownBy(() -> memory.importBundle(bundle("xss", List.of(source("p1", "data")), List.of())))
                .isInstanceOf(AppException.class);
        try (var files = Files.list(outside)) { assertThat(files.count()).isZero(); }
        var state = memory.importBundle(bundle("idor", List.of(source("p1", "untouched")), List.of()));
        Path snapshot = root.resolve("idor").resolve(state.sources().getFirst().path());
        Files.writeString(snapshot, "changed manually");
        assertThatThrownBy(() -> memory.sourceContent("idor", "p1")).isInstanceOf(AppException.class)
                .hasMessageContaining("fingerprint");
    }

    @Test
    void updatingMethodKeepsPriorRevisionAndSourceProvenance() throws Exception {
        var first = memory.importBundle(bundle("xss", List.of(source("p1", "source")), List.of(method("context", "p1"))));
        var changed = new MemoryService.MethodInput("context", "Revised context", List.of("HTML output"),
                List.of(), List.of("Record the precise context."), List.of("Context boundary"),
                List.of("Manual confirmation required."), List.of("p1"));
        var second = memory.importBundle(bundle("xss", List.of(), List.of(changed)));
        assertThat(second.revision()).isEqualTo(2);
        assertThat(second.methods()).singleElement().satisfies(value -> {
            assertThat(value.title()).isEqualTo("Revised context");
            assertThat(value.sourceHashes()).containsEntry("p1", first.sources().getFirst().sha256());
        });
        try (var files = Files.list(root.resolve("xss/history"))) {
            assertThat(files.toList()).anySatisfy(path -> {
                try { assertThat(Files.readString(path)).contains("Rendering context"); }
                catch (java.io.IOException failure) { throw new AssertionError(failure); }
            });
        }
    }

    private ByteArrayInputStream bundle(String type, List<MemoryService.SourceInput> sources,
                                        List<MemoryService.MethodInput> methods) {
        return new ByteArrayInputStream(json.writeValueAsBytes(new MemoryService.Bundle(1, type, sources, methods)));
    }

    private MemoryService.SourceInput source(String id, String content) {
        return new MemoryService.SourceInput(id, "Original methodology", "https://www.notion.so/" + id,
                "parent-page", "2026-11-12T00:00:00Z", content,
                List.of("Embedded image has not been transcribed."));
    }

    private MemoryService.MethodInput method(String key, String sourceId) {
        return new MemoryService.MethodInput(key, "Rendering context", List.of("HTML response"),
                List.of("Captured page"), List.of("Review data rendering context."), List.of("Observed context"),
                List.of("A capture alone cannot prove a vulnerability."), List.of(sourceId));
    }
}
