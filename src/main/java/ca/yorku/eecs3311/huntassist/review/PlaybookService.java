package ca.yorku.eecs3311.huntassist.review;

import ca.yorku.eecs3311.huntassist.application.AppException;
import ca.yorku.eecs3311.huntassist.application.ProjectService;
import ca.yorku.eecs3311.huntassist.evidence.EvidenceService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class PlaybookService {
    private static final int MAX_EVIDENCE_REFERENCES = 5;
    private static final String MANUAL_ONLY = "MANUAL_ONLY";
    private static final String DEFAULT_EXPECTATION =
            "Record what you observed and whether the behavior needs follow-up.";

    public record Option(String id, String label, String description) {}

    public record Card(UUID id, UUID familyId, UUID projectId, String module, int revision,
                       String title, String applicability, String guidance, String expectedObservation,
                       String executionMode, String state, String origin, UUID sourceSectionId,
                       String sourceKey, UUID sourceResultId, UUID supersedesId, String source, Integer sourceVersion,
                       String sourceHeading, boolean sourceCurrent, Instant createdAt, Instant reviewedAt) {}

    public record DraftResult(int created, int skipped, List<Card> cards) {}

    public record Match(Card card, String reason, List<UUID> evidenceIds) {}

    public record Checklist(UUID endpointId, String module, String status, List<Match> matches,
                            Instant generatedAt) {}

    public record Result(UUID id, UUID endpointId, UUID cardId, String cardTitle, int cardRevision,
                         String module, String outcome, String note, List<UUID> evidenceIds,
                         Instant recordedAt) {}

    private enum CardState { DRAFT, APPROVED, REJECTED, RETIRED }

    private enum Outcome {
        IN_REVIEW("In review"),
        NO_ISSUE_OBSERVED("No issue observed"),
        POSSIBLE_FINDING("Possible finding"),
        BLOCKED("Blocked"),
        NOT_APPLICABLE("Not applicable");

        final String label;
        Outcome(String label) { this.label = label; }
    }

    private enum Applicability {
        ANY_SCOPED_ENDPOINT("Any captured endpoint", "Use for every captured endpoint in the selected module."),
        HTML_RESPONSE_OBSERVED("HTML response observed", "Use when captured metadata contains an HTML response."),
        JSON_RESPONSE_OBSERVED("JSON response observed", "Use when captured metadata contains a JSON response."),
        MISSING_CSP("CSP not observed", "Use when an HTML response did not include Content-Security-Policy."),
        MISSING_NOSNIFF("Nosniff not observed", "Use when X-Content-Type-Options was not observed."),
        MULTIPLE_PROFILES("Multiple profiles observed", "Use when the endpoint was captured under multiple profiles.");

        final String label;
        final String description;

        Applicability(String label, String description) {
            this.label = label;
            this.description = description;
        }

        boolean matches(List<EvidenceService.Observation> observations) {
            return switch (this) {
                case ANY_SCOPED_ENDPOINT -> !observations.isEmpty();
                case HTML_RESPONSE_OBSERVED -> observations.stream().anyMatch(PlaybookService::isHtml);
                case JSON_RESPONSE_OBSERVED -> observations.stream().anyMatch(PlaybookService::isJson);
                case MISSING_CSP -> observations.stream().anyMatch(item -> isHtml(item)
                        && !item.contentSecurityPolicy());
                case MISSING_NOSNIFF -> observations.stream().anyMatch(item -> !item.contentTypeOptions());
                case MULTIPLE_PROFILES -> observations.stream().map(EvidenceService.Observation::profile)
                        .distinct().limit(2).count() > 1;
            };
        }

        List<UUID> evidence(List<EvidenceService.Observation> observations) {
            return observations.stream().filter(item -> switch (this) {
                        case ANY_SCOPED_ENDPOINT -> true;
                        case HTML_RESPONSE_OBSERVED -> isHtml(item);
                        case JSON_RESPONSE_OBSERVED -> isJson(item);
                        case MISSING_CSP -> isHtml(item) && !item.contentSecurityPolicy();
                        case MISSING_NOSNIFF -> !item.contentTypeOptions();
                        case MULTIPLE_PROFILES -> true;
                    }).map(EvidenceService.Observation::id).limit(MAX_EVIDENCE_REFERENCES).toList();
        }
    }

    private final ProjectService projects;
    private final EvidenceService evidence;
    private final KnowledgeService knowledge;
    private final VulnerabilityModuleRegistry modules;
    private final PlaybookRepository repository;

    PlaybookService(ProjectService projects, EvidenceService evidence, KnowledgeService knowledge,
                    VulnerabilityModuleRegistry modules, PlaybookRepository repository) {
        this.projects = projects;
        this.evidence = evidence;
        this.knowledge = knowledge;
        this.modules = modules;
        this.repository = repository;
    }

    public List<Option> applicabilityOptions() {
        return java.util.Arrays.stream(Applicability.values())
                .map(value -> new Option(value.name(), value.label, value.description)).toList();
    }

    public List<Option> outcomeOptions() {
        return java.util.Arrays.stream(Outcome.values())
                .map(value -> new Option(value.name(), value.label, "Recorded by the tester; never inferred."))
                .toList();
    }

    public List<Card> cards(UUID projectId) {
        projects.require(projectId);
        return repository.cards(projectId);
    }

    public List<Result> results(UUID projectId) {
        projects.require(projectId);
        return repository.results(projectId);
    }

    @Transactional
    public DraftResult draftFromNote(UUID projectId, UUID documentId, String module, String applicability) {
        projects.require(projectId);
        String moduleId = modules.require(module).info().id();
        Applicability rule = applicability(applicability);
        repository.lockProject(projectId);
        List<KnowledgeService.SectionReference> sections = knowledge.sections(projectId, documentId);
        if (!sections.getFirst().current()) {
            throw AppException.conflict("Select the latest imported version of this note.");
        }
        List<Card> created = new ArrayList<>();
        Map<String, Integer> headingOccurrences = new HashMap<>();
        int skipped = 0;
        for (KnowledgeService.SectionReference section : sections) {
            String headingKey = section.heading().strip().toLowerCase(Locale.ROOT);
            int occurrence = headingOccurrences.merge(headingKey, 1, Integer::sum);
            String sourceKey = sourceKey(section.source(), headingKey, occurrence);
            if (repository.hasSourceCard(projectId, section.id(), moduleId)) {
                skipped++;
                continue;
            }
            Card previous = repository.latestBySourceKey(projectId, moduleId, sourceKey).orElse(null);
            Instant now = Instant.now();
            UUID cardId = UUID.randomUUID();
            UUID familyId = previous == null ? cardId : previous.familyId();
            int revision = previous == null ? 1 : repository.nextRevision(familyId);
            Card card = new Card(cardId, familyId, projectId, moduleId, revision,
                    text(section.heading(), 180, "The note section needs a title."), rule.name(),
                    text(section.body(), 2000, "The note section has no usable guidance."),
                    DEFAULT_EXPECTATION, MANUAL_ONLY, CardState.DRAFT.name(), "NOTE",
                    section.id(), sourceKey, null, previous == null ? null : previous.id(),
                    section.source(), section.version(), section.heading(),
                    section.current(), now, null);
            repository.insert(card);
            repository.event(projectId, card.id(), null, "CARD_DRAFTED",
                    "Drafted from " + section.source() + " version " + section.version(), utc(now));
            created.add(card);
        }
        return new DraftResult(created.size(), skipped, List.copyOf(created));
    }

    @Transactional
    public Card approve(UUID projectId, UUID cardId) {
        projects.require(projectId);
        repository.lockProject(projectId);
        Card card = requireCard(projectId, cardId);
        if (CardState.APPROVED.name().equals(card.state())) {
            return card;
        }
        if (!CardState.DRAFT.name().equals(card.state())) {
            throw AppException.conflict("Only a draft card can be approved.");
        }
        Instant now = Instant.now();
        OffsetDateTime timestamp = utc(now);
        List<Card> superseded = repository.approvedFamily(projectId, card.familyId()).stream()
                .filter(previous -> !previous.id().equals(card.id())).toList();
        repository.retireApprovedFamily(projectId, card.familyId(), card.id(), timestamp);
        for (Card previous : superseded) {
            repository.event(projectId, previous.id(), previous.sourceResultId(), "CARD_RETIRED",
                    "Superseded by approved revision " + card.revision(), timestamp);
        }
        repository.updateState(projectId, card.id(), CardState.APPROVED.name(), timestamp);
        repository.event(projectId, card.id(), card.sourceResultId(), "CARD_APPROVED",
                "Approved manual-only card revision " + card.revision(), timestamp);
        return requireCard(projectId, cardId);
    }

    @Transactional
    public Card retire(UUID projectId, UUID cardId) {
        return decide(projectId, cardId, CardState.RETIRED, "CARD_RETIRED");
    }

    @Transactional
    public Card reject(UUID projectId, UUID cardId) {
        return decide(projectId, cardId, CardState.REJECTED, "CARD_REJECTED");
    }

    public Checklist match(UUID projectId, UUID endpointId, String module) {
        projects.require(projectId);
        String moduleId = modules.require(module).info().id();
        List<EvidenceService.Observation> observations = evidence.evidence(projectId, endpointId);
        List<Card> approved = repository.approved(projectId, moduleId);
        List<Match> matches = approved.stream().map(card -> {
            Applicability rule = applicability(card.applicability());
            return rule.matches(observations)
                    ? new Match(card, rule.description, rule.evidence(observations)) : null;
        }).filter(java.util.Objects::nonNull).toList();
        String status = approved.isEmpty() ? "NO_APPROVED_CARDS"
                : matches.isEmpty() ? "NO_APPLICABLE_CARDS" : "READY";
        return new Checklist(endpointId, moduleId, status, matches, Instant.now());
    }

    @Transactional
    public Result recordResult(UUID projectId, UUID endpointId, UUID cardId, String outcome, String note) {
        projects.require(projectId);
        List<EvidenceService.Observation> observations = evidence.evidence(projectId, endpointId);
        Card card = requireCard(projectId, cardId);
        if (!CardState.APPROVED.name().equals(card.state())) {
            throw AppException.conflict("Results can only be recorded for an approved card revision.");
        }
        Applicability rule = applicability(card.applicability());
        if (!rule.matches(observations)) {
            throw AppException.conflict("This card does not match the recorded endpoint metadata.");
        }
        Outcome recorded = outcome(outcome);
        String comment = optionalText(note, 1000);
        Instant now = Instant.now();
        Result result = new Result(UUID.randomUUID(), endpointId, card.id(), card.title(),
                card.revision(), card.module(), recorded.name(), comment, rule.evidence(observations), now);
        repository.insertResult(projectId, result);
        repository.event(projectId, card.id(), result.id(), "RESULT_RECORDED",
                "Tester recorded " + recorded.name(), utc(now));
        return result;
    }

    @Transactional
    public Card draftLesson(UUID projectId, UUID resultId, String title, String guidance,
                            String expectedObservation) {
        projects.require(projectId);
        repository.lockProject(projectId);
        Card existing = repository.cardForResult(projectId, resultId).orElse(null);
        if (existing != null) {
            return existing;
        }
        Result result = repository.result(projectId, resultId)
                .orElseThrow(() -> AppException.notFound("The playbook result was not found in the project."));
        Card previous = requireCard(projectId, result.cardId());
        Instant now = Instant.now();
        Card lesson = new Card(UUID.randomUUID(), previous.familyId(), projectId, previous.module(),
                repository.nextRevision(previous.familyId()),
                requiredInput(title, 180, "Enter a lesson title."), previous.applicability(),
                requiredInput(guidance, 2000, "Enter the reusable lesson guidance."),
                requiredInput(expectedObservation, 1000, "Describe what the tester should record."),
                MANUAL_ONLY, CardState.DRAFT.name(), "LESSON", null, previous.sourceKey(),
                result.id(), previous.id(),
                null, null, null, true, now, null);
        repository.insert(lesson);
        repository.event(projectId, lesson.id(), result.id(), "LESSON_DRAFTED",
                "Drafted revision " + lesson.revision() + " from a tester-recorded result", utc(now));
        return lesson;
    }

    private Card decide(UUID projectId, UUID cardId, CardState next, String event) {
        projects.require(projectId);
        repository.lockProject(projectId);
        Card card = requireCard(projectId, cardId);
        if (next.name().equals(card.state())) {
            return card;
        }
        if (next == CardState.REJECTED && !CardState.DRAFT.name().equals(card.state())) {
            throw AppException.conflict("Only a draft card can be rejected.");
        }
        if (next == CardState.RETIRED && !(CardState.APPROVED.name().equals(card.state())
                || CardState.DRAFT.name().equals(card.state()))) {
            throw AppException.conflict("This card revision cannot be retired.");
        }
        Instant now = Instant.now();
        repository.updateState(projectId, card.id(), next.name(), utc(now));
        repository.event(projectId, card.id(), card.sourceResultId(), event,
                "Changed card revision " + card.revision() + " to " + next.name(), utc(now));
        return requireCard(projectId, cardId);
    }

    private Card requireCard(UUID projectId, UUID cardId) {
        if (cardId == null) {
            throw AppException.invalid("A playbook card is required.");
        }
        return repository.card(projectId, cardId)
                .orElseThrow(() -> AppException.notFound("The playbook card was not found in the project."));
    }

    private static Applicability applicability(String value) {
        try {
            return Applicability.valueOf(normalize(value));
        } catch (IllegalArgumentException failure) {
            throw AppException.invalid("Choose a supported playbook applicability rule.");
        }
    }

    private static Outcome outcome(String value) {
        try {
            return Outcome.valueOf(normalize(value));
        } catch (IllegalArgumentException failure) {
            throw AppException.invalid("Choose a supported tester outcome.");
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.strip().toUpperCase(Locale.ROOT).replace('-', '_');
    }

    private static String text(String value, int maximum, String emptyMessage) {
        String cleaned = value == null ? "" : NoteParser.clean(value).strip();
        if (cleaned.isEmpty()) {
            throw AppException.invalid(emptyMessage);
        }
        return NoteParser.abbreviate(cleaned, maximum);
    }

    private static String optionalText(String value, int maximum) {
        String cleaned = value == null ? "" : NoteParser.clean(value).strip();
        if (cleaned.length() > maximum) {
            throw AppException.invalid("Use up to " + maximum + " characters for the tester note.");
        }
        return cleaned;
    }

    private static String requiredInput(String value, int maximum, String emptyMessage) {
        String cleaned = value == null ? "" : NoteParser.clean(value).strip();
        if (cleaned.isEmpty()) {
            throw AppException.invalid(emptyMessage);
        }
        if (cleaned.length() > maximum) {
            throw AppException.invalid("Use up to " + maximum + " characters.");
        }
        return cleaned;
    }

    private static boolean isHtml(EvidenceService.Observation observation) {
        return Set.of("text/html", "application/xhtml+xml")
                .contains(observation.contentType().toLowerCase(Locale.ROOT));
    }

    private static boolean isJson(EvidenceService.Observation observation) {
        String type = observation.contentType().toLowerCase(Locale.ROOT);
        return "application/json".equals(type) || type.endsWith("+json");
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static String sourceKey(String source, String heading, int occurrence) {
        String value = source.strip().toLowerCase(Locale.ROOT) + "\n" + heading + "\n" + occurrence;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
