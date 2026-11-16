package ca.yorku.eecs3311.huntassist.review;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.evidence.EvidenceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlaybookServiceTest {
    private final UUID project = UUID.randomUUID();
    private final UUID otherProject = UUID.randomUUID();
    private final UUID endpoint = UUID.randomUUID();
    private final UUID observation = UUID.randomUUID();
    private EmbeddedDatabase database;
    private JdbcTemplate sql;
    private KnowledgeService knowledge;
    private PlaybookService playbook;
    private EvidenceService evidence;

    @BeforeEach
    void setup() {
        database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                .generateUniqueName(true).build();
        sql = new JdbcTemplate(database);
        sql.execute("create table projects(id uuid primary key)");
        sql.execute("create table evidence_endpoints(id uuid primary key, project_id uuid)");
        sql.execute("create table evidence_observations(id uuid primary key, endpoint_id uuid)");
        new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V3__review.sql"),
                new ClassPathResource("db/migration/V4__playbook_memory.sql"),
                new ClassPathResource("db/migration/V5__memory_learning_outbox.sql")).execute(database);
        sql.update("insert into projects values (?)", project);
        sql.update("insert into projects values (?)", otherProject);
        sql.update("insert into evidence_endpoints values (?, ?)", endpoint, project);
        sql.update("insert into evidence_observations values (?, ?)", observation, endpoint);

        ProjectService projects = mock(ProjectService.class);
        evidence = mock(EvidenceService.class);
        knowledge = new KnowledgeService(sql, projects);
        playbook = new PlaybookService(projects, evidence, knowledge,
                new VulnerabilityModuleRegistry(List.of(new XssMitigationModule())),
                new PlaybookRepository(sql));
    }

    @AfterEach
    void close() {
        database.shutdown();
    }

    @Test
    void approvalAndTesterFeedbackCreateAReusableImmutableRevision() {
        when(evidence.evidence(project, endpoint)).thenReturn(List.of(htmlObservation()));
        var note = knowledge.importNote(project, "xss-notes.md", text("""
                # Reflected output
                Review how user-controlled values are rendered in each HTML context.

                # Browser policy
                Record whether the page has a restrictive content security policy.
                """));

        var drafted = playbook.draftFromNote(project, note.id(), "xss", "HTML_RESPONSE_OBSERVED");
        assertThat(drafted.created()).isEqualTo(2);
        assertThat(drafted.cards()).allMatch(card -> card.state().equals("DRAFT"))
                .allMatch(card -> card.executionMode().equals("MANUAL_ONLY"));
        assertThat(playbook.match(project, endpoint, "xss").status()).isEqualTo("NO_APPROVED_CARDS");
        assertThatThrownBy(() -> playbook.recordResult(project, endpoint,
                drafted.cards().getFirst().id(), "POSSIBLE_FINDING", "Not yet approved"))
                .isInstanceOf(AppException.class);

        var approved = playbook.approve(project, drafted.cards().getFirst().id());
        var checklist = playbook.match(project, endpoint, "xss");
        assertThat(checklist.status()).isEqualTo("READY");
        assertThat(checklist.matches()).singleElement()
                .satisfies(match -> assertThat(match.card().id()).isEqualTo(approved.id()));

        var result = playbook.recordResult(project, endpoint, approved.id(),
                "POSSIBLE_FINDING", "A tester observed behavior that needs manual confirmation.");
        assertThat(result.evidenceIds()).containsExactly(observation);
        assertThat(playbook.results(project).getFirst().evidenceIds()).containsExactly(observation);
        var lesson = playbook.draftLesson(project, result.id(), "Refine reflected-output review",
                "Check the rendering context and record the exact trusted data boundary.",
                "Record the context, source, and reviewer decision.");
        assertThat(lesson.state()).isEqualTo("DRAFT");
        assertThat(lesson.revision()).isEqualTo(2);
        assertThat(playbook.match(project, endpoint, "xss").matches()).singleElement()
                .satisfies(match -> assertThat(match.card().revision()).isEqualTo(1));

        playbook.approve(project, lesson.id());
        assertThat(playbook.match(project, endpoint, "xss").matches()).singleElement()
                .satisfies(match -> {
                    assertThat(match.card().id()).isEqualTo(lesson.id());
                    assertThat(match.card().revision()).isEqualTo(2);
                    assertThat(match.card().origin()).isEqualTo("LESSON");
                });
        assertThat(playbook.cards(project)).filteredOn(card -> card.id().equals(approved.id()))
                .singleElement().satisfies(card -> assertThat(card.state()).isEqualTo("RETIRED"));
    }

    @Test
    void matchingUsesCapturedFactsAndProjectOwnership() {
        when(evidence.evidence(project, endpoint)).thenReturn(List.of(jsonObservation()));
        var note = knowledge.importNote(project, "review.md", text("# HTML review\nInspect HTML output contexts."));
        var card = playbook.draftFromNote(project, note.id(), "xss", "HTML_RESPONSE_OBSERVED")
                .cards().getFirst();
        playbook.approve(project, card.id());

        assertThat(playbook.match(project, endpoint, "xss").status()).isEqualTo("NO_APPLICABLE_CARDS");
        assertThatThrownBy(() -> playbook.approve(otherProject, card.id()))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> playbook.draftFromNote(otherProject, note.id(), "xss", "ANY_SCOPED_ENDPOINT"))
                .isInstanceOf(AppException.class);
    }

    @Test
    void newerNoteVersionDoesNotSilentlyReplaceApprovedCard() {
        when(evidence.evidence(project, endpoint)).thenReturn(List.of(htmlObservation()));
        var first = knowledge.importNote(project, "method.md", text("# Rendering\nReview the original method."));
        var card = playbook.draftFromNote(project, first.id(), "xss", "HTML_RESPONSE_OBSERVED")
                .cards().getFirst();
        playbook.approve(project, card.id());
        var second = knowledge.importNote(project, "method.md",
                text("# Rendering\nThis is a new, reviewed method."));

        var retained = playbook.match(project, endpoint, "xss").matches().getFirst().card();
        assertThat(retained.id()).isEqualTo(card.id());
        assertThat(retained.guidance()).contains("original method");
        assertThat(retained.sourceCurrent()).isFalse();

        var revision = playbook.draftFromNote(project, second.id(), "xss", "HTML_RESPONSE_OBSERVED")
                .cards().getFirst();
        assertThat(revision.familyId()).isEqualTo(card.familyId());
        assertThat(revision.revision()).isEqualTo(2);
        playbook.approve(project, revision.id());

        assertThat(playbook.match(project, endpoint, "xss").matches()).singleElement()
                .satisfies(match -> {
                    assertThat(match.card().id()).isEqualTo(revision.id());
                    assertThat(match.card().guidance()).contains("new, reviewed method");
                });
        assertThat(playbook.cards(project)).filteredOn(item -> item.id().equals(card.id()))
                .singleElement().satisfies(item -> assertThat(item.state()).isEqualTo("RETIRED"));
        assertThat(sql.queryForObject("""
                select count(*) from playbook_event
                where card_id = ? and event_type = 'CARD_RETIRED'
                """, Integer.class, card.id())).isEqualTo(1);
    }

    private EvidenceService.Observation htmlObservation() {
        return new EvidenceService.Observation(observation, UUID.randomUUID(), 1, 200,
                "text/html", "member", false, false, false);
    }

    private EvidenceService.Observation jsonObservation() {
        return new EvidenceService.Observation(observation, UUID.randomUUID(), 1, 200,
                "application/json", "member", false, false, false);
    }

    private static ByteArrayInputStream text(String content) {
        return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
    }
}
