package ca.yorku.eecs3311.huntassist.memory;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/** Delivers committed tester observations into reviewable memory drafts with retryable, at-least-once delivery. */
@Service
@EnableScheduling
public class MemoryLearningService {
    private static final int BATCH_SIZE = 100;

    public record QueueStatus(long pending, long delivered, long retrying) {}

    public record DeliveryResult(int delivered, int failed, long pending) {}

    private record Observation(UUID resultId, UUID projectId, UUID endpointId, UUID cardId,
                               String module, String title, int revision, String outcome,
                               String note, Instant recordedAt) {}

    private final JdbcTemplate database;
    private final MemoryService memory;

    public MemoryLearningService(JdbcTemplate database, MemoryService memory) {
        this.database = database;
        this.memory = memory;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        drain();
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 30000)
    public void processPending() {
        drain();
    }

    public QueueStatus status() {
        long pending = count("select count(*) from memory_learning_outbox where delivered_at is null");
        long delivered = count("select count(*) from memory_learning_outbox where delivered_at is not null");
        long retrying = count("""
                select count(*) from memory_learning_outbox
                where delivered_at is null and attempts > 0
                """);
        return new QueueStatus(pending, delivered, retrying);
    }

    /** File writes precede the delivery mark; an interrupted attempt is safely repeated on the next run. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public synchronized DeliveryResult drain() {
        List<Observation> observations = database.query("""
                select r.id, r.project_id, r.endpoint_id, r.card_id, r.outcome, r.tester_note,
                       r.recorded_at, c.module_id, c.title, c.revision_no
                from memory_learning_outbox o
                    join playbook_result r on r.id = o.result_id
                    join playbook_card c on c.id = r.card_id and c.project_id = r.project_id
                where o.delivered_at is null
                order by o.attempts, o.created_at, o.result_id
                limit ?
                """, (row, index) -> new Observation(row.getObject("id", UUID.class),
                row.getObject("project_id", UUID.class), row.getObject("endpoint_id", UUID.class),
                row.getObject("card_id", UUID.class), row.getString("module_id"), row.getString("title"),
                row.getInt("revision_no"), row.getString("outcome"), row.getString("tester_note"),
                row.getObject("recorded_at", OffsetDateTime.class).toInstant()), BATCH_SIZE);
        int delivered = 0;
        int failed = 0;
        for (Observation observation : observations) {
            if (Thread.currentThread().isInterrupted()) break;
            try {
                List<UUID> evidenceIds = database.queryForList("""
                        select evidence_id from playbook_result_evidence
                        where result_id = ? order by evidence_id
                        """, UUID.class, observation.resultId());
                memory.teach(observation.module(), "Testing observation: " + observation.title(),
                        lessonText(observation, evidenceIds), observation.projectId() + ":" + observation.resultId());
                OffsetDateTime now = Instant.now().atOffset(ZoneOffset.UTC);
                delivered += database.update("""
                        update memory_learning_outbox
                        set delivered_at = ?, attempts = attempts + 1, last_attempt_at = ?, last_error = null
                        where result_id = ? and delivered_at is null
                        """, now, now, observation.resultId());
            } catch (RuntimeException failure) {
                // Do not log private tester notes or filesystem/model error text.
                failed++;
                database.update("""
                        update memory_learning_outbox
                        set attempts = attempts + 1, last_attempt_at = ?, last_error = 'MEMORY_DELIVERY_FAILED'
                        where result_id = ? and delivered_at is null
                        """, Instant.now().atOffset(ZoneOffset.UTC), observation.resultId());
            }
        }
        return new DeliveryResult(delivered, failed,
                count("select count(*) from memory_learning_outbox where delivered_at is null"));
    }

    private long count(String sql) {
        Long value = database.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }

    private static String lessonText(Observation observation, List<UUID> evidenceIds) {
        return """
                Candidate lesson from a tester-recorded observation.
                This applies to the recorded project and test context. Review it before generalizing it
                into a reusable methodology; it does not by itself establish a confirmed vulnerability.

                Vulnerability type: %s
                Outcome recorded by tester: %s
                Project ID: %s
                Endpoint ID: %s
                Playbook card ID: %s
                Playbook card revision: %d
                Result ID: %s
                Recorded at: %s
                Evidence snapshot IDs: %s

                Tester observation:
                %s
                """.formatted(observation.module(), observation.outcome(), observation.projectId(),
                observation.endpointId(), observation.cardId(), observation.revision(), observation.resultId(),
                observation.recordedAt(), evidenceIds, observation.note());
    }
}
