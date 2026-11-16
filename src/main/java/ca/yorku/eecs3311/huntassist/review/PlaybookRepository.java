package ca.yorku.eecs3311.huntassist.review;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
class PlaybookRepository {
    private static final String CARD_SELECT = """
            select c.id, c.family_id, c.project_id, c.module_id, c.revision_no, c.title,
                c.applicability, c.guidance, c.expected_observation, c.execution_mode,
                c.state, c.origin, c.source_key, c.source_section_id, c.source_result_id, c.supersedes_id,
                c.created_at, c.reviewed_at, d.source, d.version as source_version,
                s.heading as source_heading,
                case when d.id is null then true when exists (
                    select 1 from note_document newer
                    where newer.project_id = d.project_id and newer.source = d.source
                        and newer.version > d.version
                ) then false else true end as source_current
            from playbook_card c
            left join note_section s on s.id = c.source_section_id
            left join note_document d on d.id = s.document_id
            """;

    private static final RowMapper<PlaybookService.Card> CARD_MAPPER = (row, index) -> {
        OffsetDateTime reviewed = row.getObject("reviewed_at", OffsetDateTime.class);
        Integer sourceVersion = row.getObject("source_version", Integer.class);
        return new PlaybookService.Card(
                row.getObject("id", UUID.class), row.getObject("family_id", UUID.class),
                row.getObject("project_id", UUID.class), row.getString("module_id"),
                row.getInt("revision_no"), row.getString("title"), row.getString("applicability"),
                row.getString("guidance"), row.getString("expected_observation"),
                row.getString("execution_mode"), row.getString("state"), row.getString("origin"),
                row.getObject("source_section_id", UUID.class), row.getString("source_key"),
                row.getObject("source_result_id", UUID.class),
                row.getObject("supersedes_id", UUID.class), row.getString("source"), sourceVersion,
                row.getString("source_heading"), row.getBoolean("source_current"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                reviewed == null ? null : reviewed.toInstant());
    };

    private static final RowMapper<PlaybookService.Result> RESULT_MAPPER = (row, index) ->
            new PlaybookService.Result(row.getObject("id", UUID.class),
                    row.getObject("endpoint_id", UUID.class), row.getObject("card_id", UUID.class),
                    row.getString("card_title"), row.getInt("revision_no"), row.getString("module_id"),
                    row.getString("outcome"), row.getString("tester_note"),
                    List.of(),
                    row.getObject("recorded_at", OffsetDateTime.class).toInstant());

    private final JdbcTemplate database;

    PlaybookRepository(JdbcTemplate database) {
        this.database = database;
    }

    void lockProject(UUID projectId) {
        database.queryForObject("select id from projects where id = ? for update", UUID.class, projectId);
    }

    Optional<PlaybookService.Card> card(UUID projectId, UUID cardId) {
        return database.query(CARD_SELECT + " where c.project_id = ? and c.id = ?", CARD_MAPPER,
                projectId, cardId).stream().findFirst();
    }

    List<PlaybookService.Card> cards(UUID projectId) {
        return database.query(CARD_SELECT + """
                 where c.project_id = ?
                 order by case c.state when 'DRAFT' then 0 when 'APPROVED' then 1 else 2 end,
                    c.created_at desc, c.id
                """, CARD_MAPPER, projectId);
    }

    List<PlaybookService.Card> approved(UUID projectId, String module) {
        return database.query(CARD_SELECT + """
                 where c.project_id = ? and c.module_id = ? and c.state = 'APPROVED'
                 order by c.title, c.family_id, c.revision_no desc
                """, CARD_MAPPER, projectId, module);
    }

    boolean hasSourceCard(UUID projectId, UUID sectionId, String module) {
        Integer count = database.queryForObject("""
                select count(*) from playbook_card
                where project_id = ? and source_section_id = ? and module_id = ?
                """, Integer.class, projectId, sectionId, module);
        return count != null && count > 0;
    }

    Optional<PlaybookService.Card> latestBySourceKey(UUID projectId, String module, String sourceKey) {
        return database.query(CARD_SELECT + """
                 where c.project_id = ? and c.module_id = ? and c.source_key = ?
                 order by c.revision_no desc
                 limit 1
                """, CARD_MAPPER, projectId, module, sourceKey).stream().findFirst();
    }

    List<PlaybookService.Card> approvedFamily(UUID projectId, UUID familyId) {
        return database.query(CARD_SELECT + """
                 where c.project_id = ? and c.family_id = ? and c.state = 'APPROVED'
                 order by c.revision_no
                """, CARD_MAPPER, projectId, familyId);
    }

    Optional<PlaybookService.Card> cardForResult(UUID projectId, UUID resultId) {
        return database.query(CARD_SELECT + """
                 where c.project_id = ? and c.source_result_id = ?
                    and c.state in ('DRAFT', 'APPROVED')
                 order by c.revision_no desc
                """,
                CARD_MAPPER, projectId, resultId).stream().findFirst();
    }

    int nextRevision(UUID familyId) {
        Integer revision = database.queryForObject(
                "select coalesce(max(revision_no), 0) + 1 from playbook_card where family_id = ?",
                Integer.class, familyId);
        return revision == null ? 1 : revision;
    }

    void insert(PlaybookService.Card card) {
        database.update("""
                insert into playbook_card
                (id, family_id, project_id, module_id, revision_no, title, applicability,
                 guidance, expected_observation, execution_mode, state, origin, source_key, source_section_id,
                 source_result_id, supersedes_id, created_at, reviewed_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, card.id(), card.familyId(), card.projectId(), card.module(), card.revision(),
                card.title(), card.applicability(), card.guidance(), card.expectedObservation(),
                card.executionMode(), card.state(), card.origin(), card.sourceKey(), card.sourceSectionId(),
                card.sourceResultId(), card.supersedesId(), card.createdAt().atOffset(ZoneOffset.UTC),
                card.reviewedAt() == null ? null : card.reviewedAt().atOffset(ZoneOffset.UTC));
    }

    void retireApprovedFamily(UUID projectId, UUID familyId, UUID except, OffsetDateTime timestamp) {
        database.update("""
                update playbook_card set state = 'RETIRED', reviewed_at = ?
                where project_id = ? and family_id = ? and state = 'APPROVED' and id <> ?
                """, timestamp, projectId, familyId, except);
    }

    void updateState(UUID projectId, UUID cardId, String state, OffsetDateTime timestamp) {
        database.update("""
                update playbook_card set state = ?, reviewed_at = ? where project_id = ? and id = ?
                """, state, timestamp, projectId, cardId);
    }

    void insertResult(UUID projectId, PlaybookService.Result result) {
        database.update("""
                insert into playbook_result
                (id, project_id, endpoint_id, card_id, outcome, tester_note, recorded_at)
                values (?, ?, ?, ?, ?, ?, ?)
                """, result.id(), projectId, result.endpointId(), result.cardId(), result.outcome(),
                result.note(), result.recordedAt().atOffset(ZoneOffset.UTC));
        for (UUID evidenceId : result.evidenceIds()) {
            database.update("""
                    insert into playbook_result_evidence (result_id, evidence_id) values (?, ?)
                    """, result.id(), evidenceId);
        }
        if (!"IN_REVIEW".equals(result.outcome()) && !result.note().isBlank()) {
            // recordResult's transaction commits the observation and its learning work together.
            database.update("""
                    insert into memory_learning_outbox (result_id, created_at) values (?, ?)
                    """, result.id(), result.recordedAt().atOffset(ZoneOffset.UTC));
        }
    }

    Optional<PlaybookService.Result> result(UUID projectId, UUID resultId) {
        return database.query("""
                select r.id, r.endpoint_id, r.card_id, c.title as card_title, c.revision_no,
                    c.module_id, r.outcome, r.tester_note, r.recorded_at
                from playbook_result r join playbook_card c on c.id = r.card_id
                where r.project_id = ? and r.id = ?
                """, RESULT_MAPPER, projectId, resultId).stream().findFirst().map(this::withEvidence);
    }

    List<PlaybookService.Result> results(UUID projectId) {
        return database.query("""
                select r.id, r.endpoint_id, r.card_id, c.title as card_title, c.revision_no,
                    c.module_id, r.outcome, r.tester_note, r.recorded_at
                from playbook_result r join playbook_card c on c.id = r.card_id
                where r.project_id = ? order by r.recorded_at desc, r.id limit 100
                """, RESULT_MAPPER, projectId).stream().map(this::withEvidence).toList();
    }

    private PlaybookService.Result withEvidence(PlaybookService.Result result) {
        List<UUID> evidenceIds = database.queryForList("""
                select evidence_id from playbook_result_evidence where result_id = ? order by evidence_id
                """, UUID.class, result.id());
        return new PlaybookService.Result(result.id(), result.endpointId(), result.cardId(), result.cardTitle(),
                result.cardRevision(), result.module(), result.outcome(), result.note(), evidenceIds,
                result.recordedAt());
    }

    void event(UUID projectId, UUID cardId, UUID resultId, String type, String detail,
               OffsetDateTime timestamp) {
        database.update("""
                insert into playbook_event
                (id, project_id, card_id, result_id, event_type, detail, created_at)
                values (?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), projectId, cardId, resultId, type, detail, timestamp);
    }
}
