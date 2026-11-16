package ca.yorku.eecs3311.huntassist.review;

import ca.yorku.eecs3311.huntassist.memory.MemoryLearningService;
import ca.yorku.eecs3311.huntassist.memory.MemoryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MemoryLearningServiceTest {
    @TempDir Path directory;
    private final UUID project = UUID.randomUUID();
    private final UUID endpoint = UUID.randomUUID();
    private final UUID evidence = UUID.randomUUID();
    private EmbeddedDatabase database;
    private JdbcTemplate sql;
    private PlaybookRepository repository;
    private TransactionTemplate transaction;
    private int sequence;

    @BeforeEach
    void setup() throws IOException {
        directory = directory.toRealPath();
        database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                .generateUniqueName(true).build();
        sql = new JdbcTemplate(database);
        sql.execute("create table projects(id uuid primary key)");
        sql.execute("create table evidence_endpoints(id uuid primary key, project_id uuid)");
        sql.execute("create table evidence_observations(id uuid primary key, endpoint_id uuid)");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V3__review.sql"),
                new ClassPathResource("db/migration/V4__playbook_memory.sql")).execute(database);
        sql.update("insert into projects values (?)", project);
        sql.update("insert into evidence_endpoints values (?, ?)", endpoint, project);
        sql.update("insert into evidence_observations values (?, ?)", evidence, endpoint);
        repository = new PlaybookRepository(sql);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(database));
    }

    @AfterEach
    void close() {
        database.shutdown();
    }

    @Test
    void resultAndLearningEntryCommitOrRollbackTogetherAndExcludeUnfinishedNotes() {
        migrateLearning();
        var saved = result("xss", "POSSIBLE_FINDING", "Context matters here.");
        transaction.executeWithoutResult(status -> repository.insertResult(project, saved));
        var rolledBack = result("xss", "NO_ISSUE_OBSERVED", "This transaction must disappear.");
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            repository.insertResult(project, rolledBack);
            throw new IllegalStateException("Simulate later audit write failure");
        })).isInstanceOf(IllegalStateException.class);
        transaction.executeWithoutResult(status -> {
            repository.insertResult(project, result("xss", "IN_REVIEW", "Still testing"));
            repository.insertResult(project, result("xss", "BLOCKED", " \t\n"));
        });

        assertThat(sql.queryForList("select result_id from memory_learning_outbox", UUID.class))
                .containsExactly(saved.id());
        assertThat(sql.queryForObject("select count(*) from playbook_result where id = ?",
                Integer.class, rolledBack.id())).isZero();
        assertThat(sql.queryForObject("select count(*) from playbook_result_evidence where result_id = ?",
                Integer.class, rolledBack.id())).isZero();
    }

    @Test
    void migrationBackfillsHistoricalFinalNotesOnce() {
        var historical = result("idor", "NOT_APPLICABLE", "The object is public by design.");
        insertHistorical(historical);
        insertHistorical(result("xss", "IN_REVIEW", "Still checking"));
        insertHistorical(result("xss", "BLOCKED", "   "));
        migrateLearning();
        assertThat(sql.queryForList("select result_id from memory_learning_outbox", UUID.class))
                .containsExactly(historical.id());
        // A repeated backfill statement cannot enqueue duplicate work.
        sql.update("""
                insert into memory_learning_outbox(result_id, created_at)
                select r.id, r.recorded_at from playbook_result r
                where r.outcome <> 'IN_REVIEW' and trim(r.tester_note) <> ''
                and not exists(select 1 from memory_learning_outbox o where o.result_id = r.id)
                """);
        assertThat(sql.queryForObject("select count(*) from memory_learning_outbox", Integer.class)).isOne();
    }

    @Test
    void workerSeesOnlyCommittedResultsAndPreservesContextAsAnUnapprovedDraft() throws Exception {
        migrateLearning();
        MemoryService memory = new MemoryService(directory.toString());
        MemoryLearningService worker = new MemoryLearningService(sql, memory);
        var saved = result("xss", "NO_ISSUE_OBSERVED", "Escaping held in the tested HTML text context.");
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            transaction.executeWithoutResult(status -> {
                repository.insertResult(project, saved);
                try {
                    assertThat(executor.submit(worker::drain).get(5, TimeUnit.SECONDS).delivered()).isZero();
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                }
            });
        }
        worker.onStartup();
        assertThat(worker.status()).isEqualTo(new MemoryLearningService.QueueStatus(0, 1, 0));
        assertThat(memory.read("xss").lessons()).singleElement().satisfies(lesson -> {
            assertThat(lesson.state()).isEqualTo("DRAFT");
            assertThat(lesson.sourceResultId()).isEqualTo(project + ":" + saved.id());
            assertThat(lesson.text()).contains(project.toString(), endpoint.toString(), saved.cardId().toString(),
                    saved.id().toString(), evidence.toString(), saved.note(), "NO_ISSUE_OBSERVED",
                    "Playbook card revision: 1", "Review it before generalizing", "not by itself establish");
        });
        assertThat(worker.drain().delivered()).isZero();
        assertThat(memory.read("xss").lessons()).hasSize(1);
    }

    @Test
    void failedMemoryWriteRemainsPendingWhileLaterCategoriesProgress() {
        migrateLearning();
        MemoryService memory = new MemoryService(directory.toString()) {
            private boolean first = true;

            @Override
            public synchronized Lesson teach(String bugType, String title, String text, String sourceResultId) {
                if (first && bugType.equals("xss")) {
                    first = false;
                    throw new IllegalStateException("Simulate an unavailable memory file");
                }
                return super.teach(bugType, title, text, sourceResultId);
            }
        };
        var first = result("xss", "BLOCKED", "This rendering path requires an authenticated account.");
        var second = result("idor", "POSSIBLE_FINDING", "Ownership needs follow-up with a second test account.");
        transaction.executeWithoutResult(status -> {
            repository.insertResult(project, first);
            repository.insertResult(project, second);
        });
        MemoryLearningService worker = new MemoryLearningService(sql, memory);
        assertThat(worker.drain()).isEqualTo(new MemoryLearningService.DeliveryResult(1, 1, 1));
        assertThat(worker.status()).isEqualTo(new MemoryLearningService.QueueStatus(1, 1, 1));
        assertThat(memory.read("idor").lessons()).hasSize(1);
        worker.processPending();
        assertThat(worker.status()).isEqualTo(new MemoryLearningService.QueueStatus(0, 2, 0));
        assertThat(memory.read("xss").lessons()).hasSize(1);
        assertThat(sql.queryForObject("select attempts from memory_learning_outbox where result_id = ?",
                Integer.class, first.id())).isEqualTo(2);
    }

    @Test
    void savedFileThenFailedDeliveryMarkRetriesWithoutDuplicatingOrResurrectingRejectedDraft() {
        migrateLearning();
        MemoryService memory = new MemoryService(directory.toString());
        JdbcTemplate flakySql = new JdbcTemplate(database) {
            private boolean first = true;

            @Override
            public int update(String query, Object... args) {
                if (first && query.contains("set delivered_at =")) {
                    first = false;
                    throw new IllegalStateException("Simulate lost delivery acknowledgement");
                }
                return super.update(query, args);
            }
        };
        var saved = result("xss", "POSSIBLE_FINDING", "Observation requiring confirmation.");
        transaction.executeWithoutResult(status -> repository.insertResult(project, saved));
        MemoryLearningService worker = new MemoryLearningService(flakySql, memory);
        assertThat(worker.drain()).isEqualTo(new MemoryLearningService.DeliveryResult(0, 1, 1));
        var draft = memory.read("xss").lessons().getFirst();
        memory.decideLesson("xss", draft.id(), "REJECT");
        assertThat(worker.drain()).isEqualTo(new MemoryLearningService.DeliveryResult(1, 0, 0));
        assertThat(memory.read("xss").lessons()).singleElement()
                .satisfies(lesson -> assertThat(lesson.state()).isEqualTo("REJECTED"));
    }

    private void migrateLearning() {
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V5__memory_learning_outbox.sql"))
                .execute(database);
    }

    private PlaybookService.Result result(String category, String outcome, String note) {
        UUID card = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-12T00:00:00Z").plusSeconds(sequence++);
        repository.insert(new PlaybookService.Card(card, UUID.randomUUID(), project, category, 1,
                "Context-specific review", "ANY_SCOPED_ENDPOINT", "Review the applicable context.",
                "Record what was observed.", "MANUAL_ONLY", "APPROVED", "LESSON", null, null,
                null, null, null, null, null, true, now, now));
        return new PlaybookService.Result(UUID.randomUUID(), endpoint, card, "Context-specific review", 1,
                category, outcome, note, List.of(evidence), now);
    }

    private void insertHistorical(PlaybookService.Result result) {
        sql.update("""
                insert into playbook_result(id, project_id, endpoint_id, card_id, outcome, tester_note, recorded_at)
                values (?, ?, ?, ?, ?, ?, ?)
                """, result.id(), project, result.endpointId(), result.cardId(), result.outcome(), result.note(),
                result.recordedAt().atOffset(ZoneOffset.UTC));
    }
}
