# HuntAssist Stage 2 Implementation Report

EECS 3311 Software Design · Fall 2026 · Initial implementation snapshot: 15 November 2026 · Follow-up implementation, report, and demonstration updates: 16 November 2026

## Report scope and evidence

This report covers the implementation snapshot of 15 November and follow-up implementation, report, and demonstration updates on 16 November 2026. The original recordings cover F01-F10; D01-D03 add the published GUI, conversational CLI, and real local-model planning evidence. The published broad GUI scan is shown while still RUNNING. The D03 local-model capture on `b40a0ec` records a completed run with an execution witness from a retained model-compiled probe; its edited video and indexed timeline are included. Private interactive sign-in is not recorded. These limits are distinguished from the retained automated verification. AI token and project-specific development-cost totals remain unavailable where no verifiable aggregate exists.

## 1. Project overview and implementation status

HuntAssist is a local Java 21 application for an authorized bug bounty hunter or penetration tester. It combines deterministic scope enforcement, traffic processing, evidence and knowledge retrieval, reviewed memory, bounded browser tools, and local large-language-model planning. A Spring MVC and Thymeleaf GUI and a Picocli/conversational CLI call the same application services.

The current implementation supports two related workflows. The passive workflow imports synthetic or authorized Burp XML and HAR captures, builds a minimized route inventory, compares controlled profiles, retrieves methodology, produces evidence-grounded defensive reviews, and records coverage. The active XSS workflow begins with one authorized page URL, crawls a bounded exact origin, discovers supported query, fragment, GET/API-rendered, search POST, and simple stored-content inputs, begins with harmless markers, classifies the parser context, retrieves relevant bug-type memory, prepares constrained XSS recipes, executes them in an isolated browser, and saves reflection and unique execution evidence.

The meaningful AI behavior is planning, retrieval, and constrained decision making. With local Ollama enabled, `XssTestingModule` sends a small set of relevant memory references and a context-specific JSON schema to `qwen3:4b`. The model may express a technique only through the allowed recipe vocabulary. `XssRecipeCompiler` validates citations and syntax, renders the fixed nonce-bound proof, fingerprints the canonical recipe, and recompiles it before execution. The model never supplies an arbitrary URL, header, browser action, JavaScript body, or shell command. When Ollama is disabled, unavailable, slow, or invalid, an explicit Java-built fallback remains available.

The browser-enabled verification of the 16 November backend follow-up (`5ddfdfe`) passed all 191 tests across 38 suites, with zero failures, errors, or skips. Later refresh-control corrections change only the HTML template and its MVC regression assertions; their standard verification is recorded separately, and skipped cases are not counted as passes. The browser-enabled run includes real Chrome tests, background scan lifecycle regressions, and both full-site and focused Harbor Desk scans that find all seven synthetic XSS exercises without classifying the controls as execution findings. The focused scan additionally completes with zero omitted candidates. Section 6 separates this final result from earlier test runs. The active production module is XSS; the architecture is modular for future IDOR and other categories.

Important limitations are stated throughout this report. HuntAssist does not prove that an unobserved input is safe, does not autonomously attack arbitrary sites, and does not execute note text verbatim. It has no live Notion synchronization, no general LLM tool loop, no active IDOR module, no arbitrary AJAX or credential-entry automation, and no encryption-at-rest or project-retention controls. The automatic crawler and POST support are deliberately bounded.

## 2. Feature-to-implementation mapping

All paths below are relative to `src/main/java/ca/yorku/eecs3311/huntassist/`. The first ten entries account for every Stage 1 major feature. F11-F18 are new Stage 2 features. The video references identify the actual demonstrated behavior and its coverage limits.

### F01 · Program workspace and scope guard · Deterministic

**Stage 1 feature/reference:** Program workspace and scope guard; FR-01, FR-02, UC-01.

**Status or change:** Implemented and extended.

**Implemented classes/files and responsibilities:** `application.ProjectService` creates and retrieves workspaces; `domain.project.ProgramScope` normalizes exact and wildcard host rules and gives exclusions precedence; `application.ProjectRepository` and `adapter.persistence.JdbcProjectRepository` persist the aggregate. `WorkbenchController` and `HuntAssistCommand` provide GUI and CLI access. `ChatSession` can create a separate exact-host workspace only after an explicit scope-follow-up phrase.

**Key methods:** `ProjectService.create`, `classify`, `isInScope`; `ProgramScope.classify`; `JdbcProjectRepository.insert`, `find`, `list`; `ChatSession.addPendingScope`.

**Design patterns:** Repository, Specification, Adapter, Facade.

**Collaboration:** The controller, typed command, or chat intent passes validated fields to `ProjectService`. `ProgramScope` owns the rule semantics, and the repository persists the result. Traffic import, capture selection, crawling, and every active request call the same service before accepting a host.

**Video link/timestamp:** [Original CLI 0:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=0) and [original GUI 0:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=0). Exact-host scope addition and automatic resume: [D02 CLI 0:18.1](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=18.1).

### F02 · Traffic ingestion and normalization · Deterministic

**Stage 1 feature/reference:** Traffic ingestion and normalization; FR-02 to FR-04, UC-02.

**Status or change:** Implemented with minimized storage in place of the proposed raw evidence vault.

**Implemented classes/files and responsibilities:** `EvidenceService` coordinates import, scope checks, digest deduplication, persistence, and history. `TrafficImporter` is implemented by `BurpXmlTrafficImporter` and `HarTrafficImporter`. `EvidenceNormalizer` produces canonical route and safe metadata.

**Key methods:** `EvidenceService.importTraffic`, `imports`; `TrafficImporter.supports`, `parse`; `EvidenceNormalizer.route`.

**Design patterns:** Strategy, Facade, Adapter.

**Collaboration:** `EvidenceService` selects an importer from actual content, parses a common exchange record, asks `ProjectService` for scope, discards bodies and credential values, and stores route, status, media, profile, header-presence, and source-index metadata. A repeated digest in the same profile returns the existing batch.

**Video link/timestamp:** [Original CLI 0:06](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=6) and [original GUI 0:04](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=4).

### F03 · Attack-surface and evidence inventory · Deterministic

**Stage 1 feature/reference:** Attack-surface map; FR-05, FR-06, UC-04.

**Status or change:** Modified and partially implemented.

**Implemented classes/files and responsibilities:** `EvidenceService.inventory` groups canonical host, method, and path records; `EvidenceService.evidence` resolves the retained observations; GUI inventory views and CLI `surface list/evidence` expose them.

**Key methods:** `EvidenceService.inventory`, `evidence`, `correspondsToGetEndpoint`; `EvidenceNormalizer.route`.

**Design patterns:** Facade, Adapter.

**Collaboration:** A presentation adapter requests a project inventory. The service queries only retained in-scope observations and groups them into stable endpoint records. Selecting one endpoint resolves its import and source indexes without exposing captured bodies or secrets.

**Video link/timestamp:** [Original CLI 0:18](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=18) and [original GUI 0:08](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=8).

### F04 · Methodology and bug-type memory · Hybrid

**Stage 1 feature/reference:** Methodology memory; FR-07, FR-08, UC-03.

**Status or change:** Implemented and substantially expanded.

**Implemented classes/files and responsibilities:** `KnowledgeService` versions and searches project Markdown, HTML, and plain-text notes. `MemoryService` maintains a separate versioned library per bug type with immutable source snapshots, SHA-256 hashes, structured methods, and reviewed lessons. `MemoryInterpreter` optionally uses local Ollama to propose structured methods while retaining source coverage and incomplete-run status. `MemoryController` and CLI `memory` commands expose the workflows.

**Key methods:** `KnowledgeService.importNote`, `search`, `sections`; `MemoryService.importBundle`, `read`, `context`, `teach`, `decideLesson`; `MemoryInterpreter.interpret`.

**Design patterns:** Adapter, Facade, Repository-style file store.

**Collaboration:** Imports preserve original source text before deterministic indexing. Retrieval ranks structured methods and accepted lessons for a bug-type query. Optional interpretation can add reviewed structure, but original sources remain authoritative and no draft lesson becomes trusted automatically.

The bundled synthetic XSS sample contains five source records and six methods, including textarea RCDATA boundaries and stored-content verification on a subsequent GET. The added source and methods extend the example methodology; they do not substitute for observed execution evidence.

**Video link/timestamp:** [Original CLI 0:30](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=30) and [original GUI 0:20](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=20). Expanded bug-type memory, retrieval, and explicit lesson approval: [D01 GUI 0:08](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=8).

### F05 · Modular vulnerability analysis · Hybrid architecture

**Stage 1 feature/reference:** Modular vulnerability analysis; FR-20, UC-06.

**Status or change:** Implemented and expanded into passive and active module contracts.

**Implemented classes/files and responsibilities:** Passive analysis uses `VulnerabilityModule`, `VulnerabilityModuleRegistry`, `XssMitigationModule`, and `ReviewService.analyze`. Active testing uses `TestingModule`, `TestingExecutor`, `XssTestingModule`, `XssProbeExecutor`, and `TestingService` registration maps.

**Key methods:** `VulnerabilityModule.assess`; `VulnerabilityModuleRegistry.require`; `TestingModule.propose`; `TestingExecutor.validate`, `execute`; `TestingService.modules`.

**Design patterns:** Strategy, Registry, Facade.

**Collaboration:** The registry resolves a category-neutral passive module for captured observations. The active service separately resolves a planning module and matching executor by bug-type ID, rejecting duplicate or incomplete registrations at startup. XSS is the first active family; later families can supply both strategies without changing the orchestration services.

**Video link/timestamp:** [Original CLI 0:42](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=42) and [original GUI 0:24](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=24). Active XSS strategy and validated fallback execution: [D01 GUI 0:44](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=44).

### F06 · Evidence-grounded review and constrained planning · Hybrid

**Stage 1 feature/reference:** Evidence-grounded hunt planner; FR-10 to FR-12 and FR-19, UC-05 and UC-06.

**Status or change:** Replaced and expanded. The proposed general LLM tool loop became two narrower fail-closed model boundaries.

**Implemented classes/files and responsibilities:** `ReviewService.plan` selects eligible defensive actions and `OllamaRanker` may only return their validated order. `TestingService.plan/planForm` retrieves memory and delegates to `XssTestingModule`. `XssRecipeCompiler` accepts only a finite recipe schema, validates citations and context, renders the fixed proof, and fingerprints and recompiles the canonical record.

**Key methods:** `ReviewService.plan`; `OllamaRanker.rank`; `TestingService.plan`, `planForm`; `XssTestingModule.propose`; `XssRecipeCompiler.compileResponse`, `compile`, `recompile`.

**Design patterns:** Adapter, Strategy, Facade.

**Collaboration:** Java first determines the allowed evidence, memory references, input location, and parser context. The local model may order known actions or describe a technique using enumerated recipe fields. Java rejects invented references, incompatible syntax, unknown fields, duplicates, and changed fingerprints before any browser request. A visible deterministic fallback covers unavailable or invalid model output.

**Video link/timestamp:** [Original CLI 0:48](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=48) and [original GUI 0:28](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=28). Java fallback planning: [D01 GUI 0:44](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=44); real qwen3:4b proposal and partial validation: [D03 local model 2:23.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=143.667). D03 execution completes with a unique model-origin witness.

### F07 · Controlled profile comparison · Deterministic

**Stage 1 feature/reference:** Account and role comparison; FR-09, UC-07.

**Status or change:** Implemented in a narrower form.

**Implemented classes/files and responsibilities:** `EvidenceService.compare` groups in-scope observations by normalized route and compares counts and status sets between two imported profile labels. GUI and CLI render factual differences.

**Key methods:** `EvidenceService.compare`.

**Design patterns:** Facade, Adapter.

**Collaboration:** The hunter labels two controlled captures. The service aligns their route keys and returns observed counts and status sets. The interfaces qualify the result as evidence to investigate rather than an IDOR finding.

**Video link/timestamp:** [Original CLI 0:24](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=24) and [original GUI 0:16](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=16).

### F08 · Coverage, outcomes, and reviewed feedback · Deterministic

**Stage 1 feature/reference:** Coverage and outcome tracking; FR-13, FR-14, UC-08.

**Status or change:** Implemented and expanded.

**Implemented classes/files and responsibilities:** `ReviewService` and `ReviewRepository` persist endpoint/module coverage and history. `PlaybookService` records manual results and drafts revised guidance. `MemoryLearningService` transfers completed playbook observations through `memory_learning_outbox`. `TestingService` persists active runs and evidence, and separately retries active-run lessons through `testing_run.memory_pending`.

**Key methods:** `ReviewService.recordCoverage`; `ReviewRepository.saveCoverage`; `PlaybookService.recordResult`, `draftLesson`; `MemoryLearningService.drain`; `TestingService.run`, `result`, `retryLessons`.

**Design patterns:** Repository, Facade, framework-supported Observer for startup notification, transactional outbox/retry infrastructure.

**Collaboration:** Endpoint coverage remains a deterministic state/history record. A completed playbook observation and its outbox row are committed together; `MemoryLearningService` delivers that row. An active test instead sets `testing_run.memory_pending`, and `TestingService.retryLessons` performs its delivery. Startup-event and scheduled retries recover either path. Approval or retirement remains a separate human decision.

**Video link/timestamp:** [Original CLI 1:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=60) and [original GUI 0:37](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=37). Playbook outcome and draft memory delivery: [D01 GUI 3:22](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=202).

### F09 · Natural-language and conversational investigation · Hybrid delivery

**Stage 1 feature/reference:** Natural-language investigation; FR-15, UC-09 and UC-10.

**Status or change:** Implemented in a narrower evidence-review form and extended with a bounded conversational CLI.

**Implemented classes/files and responsibilities:** `ReviewService.ask` recognizes supported defensive topics, retrieves citations, and may apply model ordering. `ChatIntentParser` converts ordinary phrases into typed intents only. `ChatSession` selects a scoped workspace, runs an automatic scan, reopens its result, and reconstructs execution-witness payloads.

**Key methods:** `ReviewService.ask`; `ChatIntentParser.parse`; `ChatSession.run`, `handle`, `runScan`, `showLastResult`, `showLastPayloads`.

**Design patterns:** Command, Adapter, Facade.

**Collaboration:** The review question is handled over stored project facts. The chat path never executes arbitrary text: its finite grammar creates a HuntAssist command record, and the selected service performs the real work. Shell-like or unsupported input is rejected with help text.

**Video link/timestamp:** [Original CLI 0:54](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=54) and [original GUI 0:33](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=33). Conversational scope refusal: [D02 CLI 0:10.4](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=10.4); saved result: [D02 CLI 0:39.3](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=39.3); exact witness payload: [D02 CLI 0:54.9](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=54.9).

### F10 · Privacy, provenance, and audit controls · Deterministic

**Stage 1 feature/reference:** Privacy and provenance controls; FR-11, FR-12, FR-16 to FR-19.

**Status or change:** Implemented and strengthened locally; the proposed per-project remote policy was replaced by a loopback-only model boundary.

**Implemented classes/files and responsibilities:** `EvidenceNormalizer` minimizes capture data. `ProjectStoreLock` enforces single-owner storage. Knowledge, memory, plans, and runs preserve source versions, hashes, and IDs. `EphemeralBrowserSession` and `EphemeralSessionRegistry` hold only bounded in-memory session state. `XssRecipeCompiler` preserves canonical recipe identity.

**Key methods:** `ProjectStoreLock.acquire`; `MemoryService.importBundle`; `TestingService.plan`, `run`; `InteractiveLoginService.capture`; `EphemeralBrowserSession.fromStorageState`; `EphemeralSessionRegistry.put`, `get`, `clear`; `XssRecipeCompiler.recompile`.

**Design patterns:** Adapter, Repository, Specification, Facade.

**Collaboration:** Captured bodies and credentials are not imported for active execution. Model prompts omit target URLs, session values, and responses. Plans save the exact memory snapshot and recipe fingerprint. Session values exist only in the running process. The CLI clears its current session on workspace change; GUI entries remain bound to their own workspace and are removed by explicit clear, expiry/eviction, or shutdown.

**Video link/timestamp:** [Original CLI 1:06](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=66) and [original GUI 0:12](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=12). One-run header redaction: [D01 GUI 1:27](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=87); shell-like input refusal: [D02 CLI 1:45.5](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=105.5).

### F11 · Reviewed test-playbook lifecycle · Deterministic · New

**Stage 1 feature/reference:** New feature derived from FR-07, FR-08, FR-13 and UC-03/08.

**Status or change:** Implemented.

**Implemented classes/files and responsibilities:** `PlaybookService` drafts cards from note sections, manages approval/rejection/retirement, matches approved cards to evidence, records outcomes, and drafts revised cards. `PlaybookRepository` isolates persistence. GUI and CLI expose each step.

**Key methods:** `draftFromNote`, `approve`, `reject`, `retire`, `match`, `recordResult`, `draftLesson`.

**Design patterns:** Repository, Facade, Command.

**Collaboration:** An imported note section becomes a reviewable draft card. Only approved cards can match scoped evidence. The tester records an outcome and may draft a new immutable revision. Approval remains explicit, so observations do not silently overwrite methodology.

**Video link/timestamp:** [D01 GUI 3:22](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=202) shows draft cards, approval, matching, and a manual outcome. Recorder assertions verify delivery of the memory draft in the rendered page; that specific draft is below the visible fold.

### F12 · Local source-template review · Deterministic · New

**Stage 1 feature/reference:** New feature supporting the original XSS module and defensive review need.

**Status or change:** Implemented.

**Implemented classes/files and responsibilities:** `TemplateSourceReviewService` reads one bounded local Thymeleaf template, detects supported unescaped output forms, and returns line/column findings and remediations. GUI Source Review and CLI `source review` are adapters.

**Key methods:** `TemplateSourceReviewService.review`.

**Design patterns:** Facade, Command, Adapter.

**Collaboration:** The presentation adapter streams one allowed HTML file into the service. The deterministic rules report `th:utext`, `data-th-utext`, and unescaped inline expressions without saving the source or sending it to a model.

**Video link/timestamp:** [D01 GUI 0:26](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=26) shows real template findings with source coordinates and remediation.

### F13 · Memory-backed active XSS plan and browser execution · Hybrid · New

**Stage 1 feature/reference:** New active implementation of the XSS-first design in FR-08, FR-10 to FR-12, and FR-20.

**Status or change:** Implemented.

**Implemented classes/files and responsibilities:** `TestingService` inspects reflections, creates and persists plans, executes probes, saves runs, and exposes history. `XssProbeExecutor` recompiles trusted recipes and mutates only the selected input. `BrowserProbeExecutor` applies scope/routing containment and records HTTP, reflection, DOM, block, and unique execution evidence. `XssContextClassifier` maps marker evidence to supported parser contexts. `BrowserFailureDiagnostics` distinguishes runtime startup, browser launch, context creation, page creation, probe operation, and resource closure failures without retaining exception text that may contain target or session data.

**Key methods:** `TestingService.inspect`, `plan`, `planForm`, `run`, `result`; `XssProbeExecutor.execute`; `BrowserProbeExecutor.probe`, `probeForm`; `XssContextClassifier.classify`.

**Design patterns:** Strategy, Facade, Adapter.

**Collaboration:** A harmless marker is observed first. The classifier identifies the parser boundary. Planning retrieves relevant memory and optionally asks Ollama for a constrained recipe. Java validates and previews the plan before the executor substitutes a fresh nonce, performs the contained browser request, and stores evidence. Reflection and execution remain distinct outcomes.

**Video link/timestamp:** [D01 GUI 0:44](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=44) shows a fallback plan, recipe identity, and unique browser witness; [D02 CLI 0:54.9](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=54.9) reconstructs its CLI counterpart. [D03 local model 2:23.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=143.667) separately shows real model proposal/validation, followed by a completed browser run with a unique model-origin witness.

### F14 · One-URL automatic XSS discovery · Hybrid orchestration · New

**Stage 1 feature/reference:** New usability layer over FR-01/02/08/10/20 and UC-05/06/10.

**Status or change:** Implemented.

**Implemented classes/files and responsibilities:** `XssAutoScanService` coordinates bounded crawl, candidate admission, marker inspection, context promotion, active plans, and aggregate evidence. Its `start` entry point reserves one active scan and launches a background worker for the GUI; `scan` executes synchronously for the CLI. `TestingController.scan` redirects immediately to the saved scan, and the page offers manual progress refresh. `BrowserPageInspector` discovers supported links, query controls, fragments, GET/API-rendered controls, and eligible forms. `ClassicFormPolicy` specifies which POST forms are safe enough for automatic testing.

**Key members and methods:** `XssAutoScanService.start`, `scan`, `reserve`, `execute`, `show`, `history`, `stopWorker`; `TestingController.scan`; `BrowserPageInspector.discover`; `ClassicFormPolicy.INSPECT`; `BrowserProbeExecutor.formActionScript`.

**Design patterns:** Facade, Specification, Strategy.

**Collaboration:** The user provides one URL. Scope validation runs before the single-active-scan gate, so an excluded target is refused promptly even while another scan runs. GUI `start` saves and returns the initial `RUNNING` record; the worker updates progress independently of the HTTP request. The user selects the refresh button, whose GET form uses an action without a fragment to submit the saved scan ID and fetch current progress without client-side scripting or a CSP change. CLI `scan` waits for the same bounded pipeline. The service crawls only the exact origin within page, depth, time, candidate, POST, and request bounds. Candidate inputs receive harmless markers first, and only reflected, classifiable cases proceed to memory-backed probes. Coverage warnings describe blocked, omitted, or unfinished work; shutdown marks active work `INTERRUPTED` and interrupts its worker.

**Video link/timestamp:** [D01 GUI 1:06](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=66) shows the broad scan start and saved RUNNING progress, with incomplete/error cases; [D02 CLI 0:18.1](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=18.1) shows a completed one-page scan, and [D02 CLI 1:05.8](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=65.8) shows the CSP control.

### F15 · Ephemeral authenticated testing · Deterministic security feature · New

**Stage 1 feature/reference:** New feature supporting authorized workflows and NFR-01 to NFR-03.

**Status or change:** Implemented.

**Implemented classes/files and responsibilities:** `InteractiveLoginService` opens a visible private browser for user-controlled login. `EphemeralBrowserSession` filters cookies and storage to the workspace scope. `EphemeralSessionRegistry` binds a short-lived GUI session to one workspace; `ChatSession` holds equivalent state for one process. `TestingController` also accepts Cookie or Authorization headers for one explicitly requested scan or run.

**Key methods:** `InteractiveLoginService.capture`; `EphemeralBrowserSession.fromStorageState`; `EphemeralSessionRegistry.put`, `get`, `clear`; `TestingController.run`, `scan`, `sessionHeaders`.

**Design patterns:** Adapter, Facade.

**Collaboration:** The user enters credentials directly into the target. HuntAssist does not inspect login form values. After the user closes the sign-in windows, only in-scope browser state is retained in memory and reused for that workspace's later crawl and probes. It is never written to the database. Alternatively, the controller passes an explicitly supplied header to one operation without persisting its value in the saved plan or result. The recorded GUI demonstration covers this one-run header path; private interactive sign-in and MFA are not shown.

**Video link/timestamp:** [D01 GUI 1:27](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=87) shows an authenticated synthetic one-run bearer test, cleared input, and omitted session value. Private interactive sign-in/MFA is not recorded. [D02 CLI 1:52.9](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=112.9) clears an empty CLI session only.

### F16 · Continuous reviewed memory learning · Deterministic · New

**Stage 1 feature/reference:** New feature extending coverage and feedback in FR-13, FR-14 and FR-17.

**Status or change:** Implemented.

**Implemented classes/files and responsibilities:** `MemoryLearningService` uses an H2 outbox for reliable delivery of completed playbook observations. `TestingService` independently uses `testing_run.memory_pending` for active-test observations. `MemoryService.teach` creates a draft lesson and `decideLesson` accepts, rejects, or retires it. Startup-event and scheduled retry methods recover pending delivery.

**Key methods:** `MemoryLearningService.status`, `onStartup`, `drain`, `processPending`; `TestingService.retryLessons`; `MemoryService.teach`, `decideLesson`.

**Design patterns:** Repository, Facade, framework-supported Observer for startup notification, transactional outbox/retry infrastructure.

**Collaboration:** The playbook workflow commits its observation and outbox record together; the active-test workflow marks its own completed run as memory-pending. Their retry methods create the memory draft and mark delivery. Retrieval excludes the draft until the hunter approves it, preventing automatic self-reinforcement from one test result.

**Video link/timestamp:** [D01 GUI 0:08](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=8) shows explicit approval of a draft; [D01 GUI 3:22](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=202) shows playbook outcomes and draft lesson states; recorder assertions verify the new playbook lesson in the rendered page below the visible fold.

### F17 · Captured-request selection for active testing · Deterministic · New

**Stage 1 feature/reference:** New bridge between FR-03/04 and active XSS planning.

**Status or change:** Implemented.

**Implemented classes/files and responsibilities:** `CapturedRequestService` reuses installed import strategies to list bounded, scoped GET request choices and their query parameters without importing bodies or sessions. `TestingController` and CLI `test requests` expose the selection.

**Key methods:** `CapturedRequestService.list`.

**Design patterns:** Strategy, Facade, Adapter.

**Collaboration:** A capture upload is parsed transiently. The service rejects invalid, unsupported, cross-scope, credential-bearing, and non-GET choices, then returns exact URLs and parameter names for the advanced planner. Headers and bodies are never carried into execution.

**Video link/timestamp:** [D01 GUI 0:33](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=33) shows synthetic HAR request and parameter selection into the planner.

### F18 · Harbor Desk synthetic practice environment · Deterministic support feature · New

**Stage 1 feature/reference:** New verification and demonstration environment.

**Status or change:** Implemented as loopback-only supporting software.

**Implemented classes/files and responsibilities:** `XssLab` owns and starts the HTTP server from its constructor or `main`; `PracticeSite` routes the fictional portal; `PracticeXss` supplies vulnerable and control XSS pages; `PracticeData` supplies fixed accounts and other training flaws; `LabWeb` provides bounded rendering helpers. CLI `lab serve` starts the full site by default. Its optional `--focus-xss` mode changes the visibly labeled shared navigation to XSS exercises and comparison controls while retaining the same handlers and other routes.

**Key constructors and methods:** `XssLab(int)`, `XssLab(int, boolean)`, `XssLab.main`, `baseUri`; `PracticeSite(boolean)`, `handle`; `PracticeXss.handle`; `PracticeData.handle`, `reset`; `LabWeb.page`.

**Design patterns:** Facade and Adapter.

**Collaboration:** The lab runs only on loopback and provides reproducible vulnerable and safe controls. It supplies real pages for browser tests, demonstration, and manual practice without interacting with an external target. The active implementation automates XSS only; the other flaws are future module targets. Focused navigation makes the bounded XSS exercise set explicit; a scan in that mode is not evidence of complete coverage of the full multi-feature site. The default full site's handlers and navigation remain available, and its bounded scan may remain incomplete.

**Video link/timestamp:** [D01 GUI 0:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=0) shows the actual Harbor Desk home and lab guide, used as the target for subsequent tests.

## 3. Implemented design patterns

The course-pattern mapping covers Strategy, Adapter, Command, Facade, and Observer through Spring application events. Repository, Registry, and Specification provide additional architectural structure.

### 3.1 Strategy

**Problem:** Parsing formats, vulnerability behavior, model ranking, and active test execution must vary without placing category or provider logic in the services.

**Participants and roles:** `TrafficImporter` is the strategy implemented by `BurpXmlTrafficImporter` and `HarTrafficImporter`; `VulnerabilityModule` is implemented by `XssMitigationModule`; `TestingModule` and `TestingExecutor` are implemented by `XssTestingModule` and `XssProbeExecutor`; `LocalRanker` is implemented by `OllamaRanker`.

**Relevant source files:** `evidence/TrafficImporter.java`, `evidence/BurpXmlTrafficImporter.java`, `evidence/HarTrafficImporter.java`, `review/VulnerabilityModule.java`, `review/XssMitigationModule.java`, `testing/TestingModule.java`, `testing/TestingExecutor.java`, `testing/XssTestingModule.java`, `testing/XssProbeExecutor.java`, `review/LocalRanker.java`, and `review/OllamaRanker.java`.

**Relevant methods:** `supports`, `parse`, `assess`, `propose`, `validate`, `execute`, and `rank`.

**Implementation and usefulness:** Callers depend on the small interfaces and receive immutable results. Adding another import format or vulnerability family does not require changing the workflow contract.

**Stage 1 comparison:** Matches the planned Strategy design and expands it by separating active planning from execution.

### 3.2 Adapter

**Problem:** Browser forms, typed terminal commands, conversational input, Ollama HTTP, and storage APIs have different shapes from the application services.

**Participants and roles:** `WorkbenchController`, `MemoryController`, and `TestingController` are browser inbound adapters. `HuntAssistCommand` and `ChatSession` are CLI inbound adapters. `OllamaRanker`, `MemoryInterpreter`, and the local-model client in `XssTestingModule` are outbound adapters.

**Relevant source files:** `presentation/web/WorkbenchController.java`, `presentation/web/MemoryController.java`, `presentation/web/TestingController.java`, `presentation/cli/HuntAssistCommand.java`, `presentation/cli/ChatSession.java`, `review/OllamaRanker.java`, `memory/MemoryInterpreter.java`, and `testing/XssTestingModule.java`.

**Relevant methods:** Controller request mappings, Picocli command methods, `ChatIntentParser.parse`, `OllamaRanker.rank`, and `MemoryInterpreter.interpret`.

**Implementation and usefulness:** The adapters validate and translate external data while shared services own scope, persistence, retrieval, and execution. This preserves GUI/CLI parity and isolates provider changes.

**Stage 1 comparison:** Matches the planned ports-and-adapters architecture; the implemented provider is deliberately loopback-only rather than a general cloud gateway.

### 3.3 Repository

**Problem:** Services need stable domain-oriented persistence without embedding SQL or H2 details in the domain rules.

**Participants and roles:** `ProjectRepository` is the abstraction, `JdbcProjectRepository` is the implementation, and `ProjectService` is the client. `ReviewRepository` and `PlaybookRepository` are additional persistence gateways for audit, coverage, cards, and outcomes.

**Relevant source files:** `application/ProjectRepository.java`, `adapter/persistence/JdbcProjectRepository.java`, `application/ProjectService.java`, `review/ReviewRepository.java`, and `review/PlaybookRepository.java`.

**Relevant methods:** `insert`, `find`, `list`, `saveRun`, `saveCoverage`, and playbook save/query methods.

**Implementation and usefulness:** Repository boundaries localize SQL, transactions, and record reconstruction. Services can be tested with mocks or temporary databases.

**Stage 1 comparison:** Matches Stage 1, with explicit JDBC/H2 in place of the larger planned repository and evidence-vault set.

### 3.4 Registry

**Problem:** A bug-type ID must resolve to exactly one compatible implementation, and duplicate registrations must fail at startup.

**Participants and roles:** `VulnerabilityModuleRegistry` constructs the passive module map and exposes `list/require`. `TestingService` builds matching `TestingModule` and `TestingExecutor` maps and verifies every installed testing module has an executor.

**Relevant source files:** `review/VulnerabilityModuleRegistry.java`, `review/VulnerabilityModule.java`, `testing/TestingService.java`, `testing/TestingModule.java`, and `testing/TestingExecutor.java`.

**Relevant methods:** `VulnerabilityModuleRegistry.require`, `TestingService.modules`, and the `TestingService` constructor.

**Implementation and usefulness:** Registration centralizes extension selection while keeping callers category-neutral. Invalid composition is detected before a request is handled.

**Stage 1 comparison:** Matches the planned vulnerability registry and extends the idea to active planning/execution pairs. The planned Factory aspect was not required because Spring injects already-created module instances; the registry resolves them rather than constructing them.

### 3.5 Command

**Problem:** Terminal and conversational actions must be typed, auditable, bounded, and unable to become arbitrary shell or model commands.

**Participants and roles:** Nested Picocli command classes in `HuntAssistCommand` represent project, traffic, memory, playbook, review, test, lab, and other operations. `ChatIntentParser.Intent` records and `ChatSession.handle` form a second bounded dispatch path.

**Relevant source files:** `presentation/cli/HuntAssistCommand.java`, `presentation/cli/ChatIntentParser.java`, and `presentation/cli/ChatSession.java`.

**Relevant methods:** Picocli-annotated command methods, `ChatIntentParser.parse`, and `ChatSession.handle`.

**Implementation and usefulness:** Each command binds validated input to one service operation and stable output/exit semantics. Chat text is parsed into the same small set of operations and is never evaluated as code.

**Stage 1 comparison:** The user-facing Command pattern remains. The planned model-issued `AgentTool` commands were removed because the model now proposes only constrained recipes.

### 3.6 Facade / Application Service

**Problem:** The interfaces need one coherent operation without learning the details of scope, retrieval, module selection, browser containment, evidence, learning, and persistence.

**Participants and roles:** `ReviewService` coordinates passive review; `TestingService` coordinates inspection, planning, execution, and run persistence; `XssAutoScanService` coordinates the complete one-URL crawl and test workflow.

**Relevant source files:** `review/ReviewService.java`, `testing/TestingService.java`, and `testing/XssAutoScanService.java`.

**Relevant methods:** `ReviewService.plan/ask`, `TestingService.inspect/plan/run`, and `XssAutoScanService.scan`.

**Implementation and usefulness:** Each facade composes smaller deterministic or model-backed collaborators and returns one immutable result to both interfaces. This avoids duplicating orchestration in controllers and commands.

**Stage 1 comparison:** Makes the Stage 1 application-service boundary explicit and adds a higher-level active-scan facade.

### 3.7 Specification

**Problem:** Scope and automatic POST eligibility are policy decisions that must be testable independently of controllers and browsers.

**Participants and roles:** `ProgramScope` is the scope specification for include/exclude host matching. `ClassicFormPolicy.INSPECT` is a smaller embedded browser policy used by `BrowserPageInspector` to admit only supported classic forms.

**Relevant source files and members:** `domain/project/ProgramScope.java` method `classify`; `testing/browser/ClassicFormPolicy.java` constant `INSPECT`; `testing/browser/BrowserPageInspector.java` method `discover`; and `testing/browser/BrowserProbeExecutor.java` form-action validation.

**Implementation and usefulness:** Immutable values are evaluated with deterministic precedence. The automatic scanner asks the policy rather than scattering risk checks through its crawl loop.

**Stage 1 comparison:** Preserves the scope Specification while simplifying the planned `AssetRule` objects; the form policy is new.

### 3.8 Observer through Spring application events

**Problem:** Pending lesson delivery and interrupted-scan recovery must start after the application is ready, without the launcher directly knowing every recovery service.

**Participants and roles:** Spring's application-context event infrastructure supplies the subject/dispatcher and listener registration. `ApplicationReadyEvent` is the notification. HuntAssist supplies three concrete observers: `MemoryLearningService.onStartup`, `TestingService.retryLessons`, and `XssAutoScanService.recoverInterruptedScans`. Each callback declares `@EventListener(ApplicationReadyEvent.class)`.

**Relevant source files and methods:** `memory/MemoryLearningService.java` method `onStartup` delegates to `drain`; `testing/TestingService.java` method `retryLessons` delivers saved active-test observations into draft memory; `testing/XssAutoScanService.java` method `recoverInterruptedScans` marks unfinished scans for truthful recovery reporting.

**Implementation and usefulness:** When the application reaches its ready state, Spring notifies the registered observers independently. `HuntAssistLauncher` starts the application context without enumerating these callbacks. New startup observers can be added without changing the launcher. This is a framework-supported Observer implementation: HuntAssist implements the callbacks, while Spring implements subscription and dispatch. [Spring application-event documentation](https://docs.spring.io/spring-framework/reference/core/beans/context-introduction.html) describes this notification mechanism. The separate `@Scheduled` methods provide periodic retries.

**Stage 1 comparison:** This startup-recovery use of Observer is new. It complements the Repository and Facade responsibilities after persistent playbook observations, active runs, and automatic scans were introduced. Existing tests exercise recovery and delivery behavior; direct callback tests are not represented as an independent test of Spring's registration machinery.

### 3.9 Updated UML class diagram

{{DIAGRAM:CLASS}}

The diagram shows selected classes in the implemented active-testing collaboration. The GUI calls background `start`, while the conversational CLI calls synchronous `scan`. Compartments show source-verified fields and operations; solid associations show collaborators and dashed hollow-triangle arrows show interface realization. Unrelated classes and parameter lists are omitted.

### 3.10 Updated use-case view

{{DIAGRAM:USE_CASE}}

The significant Stage 1 change is the addition of reviewed memory and active browser testing while preserving the hunter as the authority for scope, execution, login, and lesson approval.

### 3.11 Updated active-XSS sequence

{{DIAGRAM:SCAN_SEQUENCE}}

The sequence shows the GUI returning saved `RUNNING` progress while one worker performs the bounded scan; the refresh button submits a GET form to an action without a fragment, fetching its saved state. The CLI instead calls synchronous `scan`. The model proposes bounded data, while Java owns scope, worker admission, discovery, recipe validation, execution, proof evaluation, persistence, and the approval gate.

## 4. Changes and rationale

- **Original design/reference:** F02/F03 proposed a raw evidence vault with parameters, GraphQL, authentication state, and workflows under FR-02 to FR-06 and UC-02/04. **Implemented change:** Store minimized route/status/media/header-presence metadata and use separate live discovery for active inputs. **Reason:** Reduce secret retention and deliver a reliable course implementation. **Impact:** `EvidenceService.importTraffic/inventory/evidence`, `TrafficImporter.parse`, and `EvidenceNormalizer.route` use Strategy, Adapter, and Facade roles; body-level passive analysis and workflow inference remain deferred.
- **Original design/reference:** F04 proposed live Notion/local adapters, folder ingestion, Lucene, and editable tags under FR-07/08 and UC-03. **Implemented change:** Use project-note versioning in H2 plus per-bug file memory containing original sources, structured methods, hashes, and reviewed lessons. **Reason:** Preserve methodology verbatim while giving planning a stable structured view. **Impact:** `KnowledgeService.importNote/search`, `MemoryService.importBundle/context`, and `MemoryInterpreter.interpret` use Adapter, Facade, and repository-style storage without live synchronization.
- **Original design/reference:** F06/F09 proposed a general bounded LLM tool loop under FR-10 to FR-12, FR-15/19, and UC-05/06/09. **Implemented change:** Use a local rank-only boundary for passive review and a constrained recipe boundary for active XSS. **Reason:** Prevent invented tools, payloads, URLs, or evidence and make influence testable. **Impact:** `OllamaRanker.rank`, `XssTestingModule.propose`, and `XssRecipeCompiler.compileResponse/recompile` use Adapter, Strategy, and Facade roles instead of the proposed `AgentLoop/ToolRegistry/PlanOutputValidator`.
- **Original design/reference:** F05 planned passive XSS as the first generic module under FR-20 and UC-06. **Implemented change:** Retain `VulnerabilityModule` and add separate `TestingModule` plus `TestingExecutor` contracts. **Reason:** Planning and active execution need different safety contracts. **Impact:** `VulnerabilityModuleRegistry.require`, `TestingModule.propose`, `TestingExecutor.validate/execute`, and `TestingService.modules` use Strategy and Registry roles; only XSS is installed today.
- **Original design/reference:** F07 proposed account/role request-and-response comparison under FR-09 and UC-07. **Implemented change:** Compare imported profiles by normalized route, counts, and status sets. **Reason:** Captured bodies are deliberately not retained. **Impact:** `EvidenceService.compare` uses Facade and Adapter roles and returns factual signals, but it does not detect IDOR automatically.
- **Original design/reference:** F08 proposed coverage by endpoint, category, account, and recommendation lifecycle under FR-13/14 and UC-08. **Implemented change:** Track endpoint/module coverage, playbook outcomes, active runs, and reviewed draft lessons. **Reason:** Match the records implemented in the local workbench while enabling learning. **Impact:** `ReviewService.recordCoverage`, `PlaybookService.recordResult`, `MemoryLearningService.drain`, and `TestingService.retryLessons` use Repository and Facade roles but omit the full account dimension.
- **Original design/reference:** F09 and the GUI/CLI delivery requirement proposed browser and typed Picocli commands under FR-15/21 and UC-09/10. **Implemented change:** Add a constrained conversational CLI that launches the same services. **Reason:** Let the tester supply one URL without memorizing identifiers. **Impact:** `ChatIntentParser.parse` and `ChatSession.handle/runScan/showLastPayloads` extend Command, Adapter, and Facade roles; arbitrary language and shell input remain unsupported.
- **Original design/reference:** F10 proposed a per-project remote-provider policy under FR-16/19. **Implemented change:** Support only loopback Ollama and omit target/session/response data from active prompts. **Reason:** Local execution better protects private methodology and captured evidence. **Impact:** `OllamaRanker.rank`, `MemoryInterpreter.interpret`, and `XssTestingModule.propose` remain behind Adapter and Facade boundaries rather than a configurable remote policy.
- **Original design/reference:** F11 is new over FR-07/08/13 and UC-03/08. **Implemented change:** Add a reviewed project playbook with draft, approve, reject, retire, match, result, and lesson states. **Reason:** Turn project notes into auditable guidance without executing note text. **Impact:** `PlaybookService.draftFromNote/approve/match/recordResult/draftLesson` and `PlaybookRepository` add Repository and Facade roles plus an explicit lifecycle.
- **Original design/reference:** F12 is a new local developer aid. **Implemented change:** Add deterministic Thymeleaf source review for dynamic unescaped output. **Reason:** Give the hunter a precise source-side check when application code is available. **Impact:** `TemplateSourceReviewService.review`, `TestingController`, and CLI `source review` add Adapter and Facade behavior without sending source to the model.
- **Original design/reference:** F13 replaces the general active portion of FR-10/11/12/20 and UC-06. **Implemented change:** Add marker-first context classification, cited memory retrieval, constrained recipe planning, Java compilation, and isolated browser proof execution. **Reason:** Make model assistance useful while keeping executable syntax deterministic and reviewable. **Impact:** `TestingService.inspect/plan/run`, `XssTestingModule.propose`, `XssRecipeCompiler.compile/recompile`, and `XssProbeExecutor.execute` add Strategy, Adapter, Registry, and Facade roles.
- **Original design/reference:** F14 is a new usability layer over FR-01/02/08/10/20 and UC-05/06/10. **Implemented change:** Add a bounded exact-origin crawler that discovers query, fragment, GET/API-rendered, and policy-approved POST inputs from one URL, with background GUI execution and saved progress. **Reason:** Remove parameter, context, plan, and run-ID setup without holding the GUI request open for the scan. **Impact:** `XssAutoScanService.start/scan/show`, `BrowserPageInspector.discover`, and `ClassicFormPolicy.INSPECT` add Facade and Specification/policy roles, a single-active-scan lifecycle, and explicit coverage limits.
- **Original design/reference:** F15 is new support for authenticated authorized workflows and NFR-01 to NFR-03. **Implemented change:** Add user-controlled private login and workspace-bound in-memory browser state. **Reason:** Support MFA/SSO and logged-in pages without collecting credentials or persisting session state. **Impact:** `InteractiveLoginService.capture`, `EphemeralBrowserSession.fromStorageState`, and `EphemeralSessionRegistry.put/get/clear` extend the Adapter and Facade boundaries.
- **Original design/reference:** F16 extends Stage 1 feedback in FR-13/14/17. **Implemented change:** Add two reliable draft-lesson paths: `MemoryLearningService` drains the playbook transactional outbox, while `TestingService.retryLessons` drains active runs marked `memory_pending`; the hunter then approves, rejects, or retires the draft. **Reason:** Learn from results without allowing one observation to silently become trusted methodology. **Impact:** `MemoryService.teach/decideLesson` plus the two retry paths extend Repository and Facade behavior and add startup/scheduled recovery infrastructure.
- **Original design/reference:** F17 is a new bridge between captured traffic in FR-03/04 and active testing. **Implemented change:** List eligible in-scope captured GET requests and query names without copying bodies or credential values into an active run. **Reason:** Let a tester select a real observed request while preserving minimized storage. **Impact:** `CapturedRequestService.list`, `TestingController.capture/choose`, and CLI `test requests` extend Adapter and Facade behavior.
- **Original design/reference:** F18 is a new verification support application. **Implemented change:** Add the loopback-only Harbor Desk portal with vulnerable exercises and safe controls. **Reason:** Make browser, model, GUI, CLI, and evidence behavior reproducible without contacting a third-party target. **Impact:** `XssLab(int)`, `XssLab.main`, `PracticeSite.handle`, `PracticeXss.handle`, and CLI `lab serve` add a separate Adapter/Facade test environment; it does not expand production authorization.

- **Original design/reference:** No explicit startup-recovery observer was specified in Stage 1. **Implemented change:** Subscribe `MemoryLearningService.onStartup`, `TestingService.retryLessons`, and `XssAutoScanService.recoverInterruptedScans` to Spring's `ApplicationReadyEvent`. **Reason:** Recover persistent work once the application is ready without coupling the launcher to each service. **Impact:** Adds framework-supported Observer callbacks alongside existing Repository and Facade roles; periodic scheduled retry remains a separate mechanism.

## 5. AI tools and collaboration log

### OpenAI Codex

**Tool or platform:** OpenAI Codex desktop/CLI coding agent.

**LLM/model:** OpenAI Codex; the exact historical per-session model is unavailable. The repository does not contain a verified model ledger for every development interaction, so no specific historical model version is claimed.

**Tasks:** Requirements interpretation; Stage 1 traceability; Java architecture and implementation; GUI/CLI integration; security review; browser-containment and recipe validation; test creation and debugging; documentation; report and diagram preparation.

**Representative interactions:** (1) Human prompt: keep XSS as only the prototype family, not the whole architecture. AI contribution: proposed category-neutral memory plus separate `TestingModule` and `TestingExecutor` contracts. Human validation: reviewed the module boundaries and retained XSS as the only installed active implementation. (2) Human prompt: accept one page URL instead of parameter-heavy commands. AI contribution: proposed bounded discovery and conversational intents. Human validation: ran Harbor Desk scans and required exact-host scope confirmation, which produced `XssAutoScanService`, `ChatIntentParser`, and pending-scan resume. (3) Human observation: the result hid the payload that produced an execution witness. AI contribution: traced stored recipe/marker provenance and added reconstruction through `show payloads`. Human validation: reproduced the displayed payload manually in the browser and used browser/integration tests to distinguish execution, reflection, incomplete, and unobserved outcomes.

**Total token cost:** Unavailable. No verified project-wide aggregate is recorded in the repository, and account-level usage records have not been independently checked. No total is inferred.

**Money cost:** Unavailable as a project-specific amount. The repository contains no per-project invoice, and a subscription charge cannot be allocated reliably to this project.

### Local Ollama

**Tool or platform:** Ollama 0.40.16 on loopback only.

**LLM/model:** `qwen3:4b`.

**Tasks:** Live validation of memory-backed constrained XSS recipe planning; optional note interpretation; optional defensive action ordering. The final 16 November D03 capture uses the verified `b40a0ec` JAR and `qwen3:4b`. Its first planning call returns `MODEL_PARTIAL`: Java retains one cited, fingerprinted `MODEL_COMPILED` `IMG_ERROR` recipe, rejects a duplicate executable recipe, and preserves two returned unsupported-technique records as `OUT_OF_SCOPE` warnings. The saved plan then produces a `COMPLETED` browser run: the harmless baseline is reflection-only, while the retained model-origin probe produces a unique execution witness. This is observed model-assisted execution on the synthetic loopback fixture, with Java still owning the executable grammar. The [earlier D03 transcript](https://github.com/arian-lrd/EECS3311-project/blob/4beba949517c06b131599ec7ddc73ca46331471c/docs/stage-2/model-cli-transcript.json) preserves the prior fallback/partial-plan and incomplete-run evidence; it is not relabeled as successful.

**Total token cost:** Unavailable. HuntAssist and the verification record do not persist a project-wide Ollama token total.

**Money cost:** $0 API cost because the model runs locally; local electricity and hardware costs were not measured.

### Human review responsibility

The student selected the project direction, supplied the methodology and authorization requirements, reviewed the running behavior, reproduced findings manually, requested usability changes, and remains responsible for understanding and validating every submitted class. AI output was not accepted as evidence by itself. Java compilation, unit/integration tests, real-browser controls, manual local reproduction, and repository review were used to validate changes.

## 6. Development and verification summary

### 6.1 Weekly commit summary

The Stage 2 instruction requires five meaningful code commits in each Toronto-local reporting period. The actual repository history has no commits in any required window:

- **Period 1, 20-26 October 2026:** 0 of 5 qualifying commits; deficient.
- **Period 2, 27 October-2 November 2026:** 0 of 5 qualifying commits; deficient.
- **Period 3, 3-9 November 2026:** 0 of 5 qualifying commits; deficient.

The history begins on 11 November. It must not be rewritten or backdated. The instruction states that a deficiency in any period causes one five-point deduction in total.

Meaningful implementation work outside the required windows includes [initial Java workbench implementation, 0489ad68](https://github.com/arian-lrd/EECS3311-project/commit/0489ad68c21e62f8fecece4c9311e8d2ebf7dfc8) on 11 November and [memory-driven active XSS implementation, 951c224a](https://github.com/arian-lrd/EECS3311-project/commit/951c224a4a8a25c1b7f4be6ccc52ada60c667aa9) on 15 November. Both are published in the repository. These commits document actual work but do not satisfy the earlier weekly windows.

The [16 November follow-up implementation, 5ddfdfe](https://github.com/arian-lrd/EECS3311-project/commit/5ddfdfeb54c67940f1078606e5faeeeab57dd6a6), adds background GUI scan scheduling, progress refresh and shutdown handling, stage-specific browser diagnostics, the expanded synthetic methodology sample, and labeled focused lab navigation. It is subsequent work, not a backdated part of the 15 November snapshot. The [initial refresh-form correction, b40a0ec](https://github.com/arian-lrd/EECS3311-project/commit/b40a0ecafd493f3f3eba33261737b3cc50012dde), replaces a same-document anchor with a GET form/button and strengthens the MVC assertion; no Java production code changed between those commits. The [final fragment-free refresh correction, a141bbe](https://github.com/arian-lrd/EECS3311-project/commit/a141bbe7fbf8d7689d58f2981ca058360b83ce73), removes the form action fragment and checks that absence in the MVC regression. Its Java backend and memory remain identical to both earlier builds.

### 6.2 Verification performed

Final `a141bbe` standard verification passed 165 tests with 26 browser-gated skips and no failures or errors on 16 November at 02:32:28 Toronto. A separate real-Chrome check confirmed that each of two successive fragment-free refresh clicks fetched a new GET response; the old fragment-bearing action fetched neither. No new video was recorded. The full browser suite was not rerun after this template-only correction.

- **Browser-enabled backend verification (before the HTML refresh correction):** The browser-enabled Maven `verify` run completed on 16 November 2026 at 01:58:53 Toronto time with `BUILD SUCCESS`: 191 tests executed across 38 suites, zero failures, zero errors, and zero skips. It took 8 minutes 51 seconds and used Java 21, installed Google Chrome, offline Maven dependencies, `-Dhuntassist.browser.tests=true`, and alphabetical suite ordering. The [per-suite verification summary](https://github.com/arian-lrd/EECS3311-project/blob/main/docs/stage-2/verification-summary.json) retains the exact command, source commit `5ddfdfe`, source/sample hashes, log hash, and suite counts.
- **Intermediate refresh-form verification:** Standard offline Maven `verify` completed on 16 November 2026 at 02:10:03 Toronto time with `BUILD SUCCESS` in 41.310 seconds: 191 discovered across 38 suites, 165 executed, 26 browser-gated cases skipped, zero failures, and zero errors. This run covers `b40a0ec`, including the GET refresh form and MVC regression. Only `templates/testing.html` and `TestingControllerTest.java` changed after the full browser run; the Java backend and shipped memory are identical. The full browser suite was not rerun after this HTML-control correction.
- **D03 recorded JAR:** SHA-256 `5920630b2f41f116fb07584af152a0b7f442a1565caf9e611ad07c0645588237`, built from `b40a0ec`. D03 retains this actual model/browser capture; the retained GUI video predates the fix and shows historical RUNNING progress. The final `a141bbe` refresh behavior is verified separately, without recording new footage.
- **Historical verification:** The [original publication record](https://github.com/arian-lrd/EECS3311-project/blob/4beba949517c06b131599ec7ddc73ca46331471c/docs/stage-2/verification-summary.json) preserves the earlier browser-enabled 182-test run with no skips and the 15 November standard run with 157 executed and 25 skipped. An intermediate standard run discovered 188 tests, executed 163, and skipped 25; it preceded the final focused-mode and shutdown-race regressions and is not verification of the final source. Skips are never counted as passes.
- Deterministic tests cover scope normalization, repositories, migrations V1-V8, Burp/HAR parsing, minimized evidence, note versions, memory revisions, lesson decisions, playbook states, CLI output, browser CSRF/escaping, and model-response validation.
- Real Chrome tests cover page discovery, redirect and resource containment, GET/fragment/POST execution, stored-content readback rules, session redaction, private storage-state reuse, execution proofs, escaped/CSP controls, and form revalidation.
- `HarborDeskScanIntegrationTest` exercises both the default `/practice/` site and the labeled focused `/practice/xss` mode with the shipped memory bundle. Both find all seven synthetic XSS exercise paths and exclude safe/CSP controls from execution witnesses. The focused test additionally requires `COMPLETED`, zero omissions, and no error, incomplete, or skipped attempts. The full-site test does not assert whole-site completion.
- Background lifecycle regressions verify immediate readable progress, prompt scope/busy refusals, slot release after failed discovery, shutdown interruption, and preservation of the terminal state against a racing progress write. Browser diagnostics tests verify stage-specific messages without copying private exception text.
- The packaged conversational CLI was used to add an exact-host local workspace, resume a refused scan, display the saved result, and reconstruct run-specific payloads.
- Repository review confirmed `.env`, local data, captures, databases, keys, IDE output, and build artifacts are ignored; committed configuration contains placeholders only.

### 6.3 Important defects found and corrected

- Host scope originally accepted only exact hostname syntax without explaining wildcard placement. Validation and UI guidance now distinguish exact hosts and `*.domain` rules.
- The chat originally forgot a refused URL and could not understand “add it to the scope.” It now retains one pending scan, creates only an exact-host workspace after confirmation, and resumes safely.
- The automatic scan originally covered only direct query inputs. It now performs bounded exact-origin crawling, linked fragments, GET/API-rendered controls, filtered search POSTs, and simple stored-content readback while reporting omissions.
- Browser submission containment was tightened so POST bodies and hidden tokens are revalidated and page-initiated off-policy writes are blocked.
- Model output once selected fixed recipe IDs. The constrained compiler now accepts only context-compatible recipe data, validates citations, fingerprints the canonical specification, and recompiles before execution.
- Scan summaries originally hid the successful payload. The conversational `show payloads` command reconstructs only active probes linked to execution witnesses and does not display baseline or reflection-only values.
- Generated filename conflicts in the build output caused invalid duplicate migrations and classes. The build now removes such target artifacts before tests.
- The GUI formerly held its scan request open for the synchronous pipeline, causing the recorded navigation timeout. `TestingController` now starts a single background scan and redirects to saved progress; scope checks happen before the busy gate, and manual refresh preserves the existing CSP.
- A refresh anchor pointed to the current document and could leave the displayed progress stale even after the saved scan completed. The initial GET form retained the fragment and reproduced the same issue. Removing the fragment from the form action makes the submit button issue a fresh GET with the saved scan ID. A minimal Chromium reproduction observed zero new requests for the fragment form and one request per click without the fragment; the MVC regression checks the method, fragment-free target, scan ID, button, and unchanged CSP.
- A progress write racing with shutdown could overwrite an interrupted scan state. The scan lifecycle now preserves the terminal state, with a dedicated regression test.
- Generic browser errors obscured which operation failed. The inspector and executor now classify runtime, launch, context, page, probe, and close failures while omitting the exception text.
- The public synthetic memory omitted explicit textarea RCDATA and stored-readback methodology. Those example methods are now shipped, and focused lab navigation exposes a labeled exercise set without changing the vulnerable handlers or the default site's navigation.

### 6.4 Remaining limitations

- Active testing supports XSS only; IDOR, CSRF, SQL injection, mass assignment, and traversal in Harbor Desk are manual/future module exercises.
- The crawler is exact-origin and bounded by pages, depth, time, input count, context attempts, POST forms, probes, and requests. Frames, popups, WebSockets, service workers, downloads, third-party dependencies, arbitrary AJAX writes, and interaction-dependent workflows remain outside automatic coverage.
- Search POST evidence covers the immediate response. Stored-content evidence uses only a later GET of the known source page. Arbitrary detail pages and multi-step retrieval are refused.
- User-assisted sign-in captures in-scope cookies/storage only after the user closes the private windows. HuntAssist does not enter credentials or automate MFA.
- Direct Notion synchronization is not implemented. Exported or bundled notes can be imported, and originals remain in the local memory store.
- The passive route inventory does not retain bodies, parameter values, GraphQL operation names, workflow inference, or complete authentication state.
- Profile comparison does not establish authorization vulnerabilities.
- Encryption at rest, deletion, retention rules, and simultaneous GUI/standalone CLI access are not implemented.
- A reflection is only a lead. No execution witness does not establish that an input is safe.

## 7. Demonstration index

All recordings use running HuntAssist and synthetic loopback fixtures. Captions identify the feature and AI role; there is no spoken narration. Direct MP4 links may download in some browsers; the printed times remain usable in a local player. The JSON indexes retain capture/edit provenance, and the CLI JSON transcripts preserve actual process output and wall timing. See the [reproduction guide](https://github.com/arian-lrd/EECS3311-project/blob/main/docs/stage-2/demo-recording-plan.md).

### 7.1 Original GUI and typed CLI

- [Original browser demonstration](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4): F01-F10, approximately 0:00-0:40.
- [Original typed CLI demonstration](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4): F01-F10, approximately 0:00-1:12.

The per-feature links in Section 2 give the original starting timestamps.

### 7.2 D01 · GUI memory, active testing, and reviewed feedback

D01 retains the original footage; it is historical evidence and does not demonstrate the later GUI fix. No new footage was recorded for this finalization. The local model is explicitly disabled in D01, so plans visibly use Java fallback. The initial broad-scan browser navigation timed out after 600 seconds while the server continued. The edit retains its actual start, then joins a later recording of saved RUNNING progress and the remaining interactions. Waiting and the gap between recordings are omitted; application outputs are not replaced. The complete scan is not claimed. [D01 provenance and chapter index](https://github.com/arian-lrd/EECS3311-project/blob/main/docs/stage-2/supplemental-gui-index.json).

- **F18 Harbor Desk synthetic practice website:** [D01 0:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=0)-0:07.
- **F04 / F16 Bug-type memory and reviewed lessons:** [D01 0:08](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=8)-0:26.
- **F12 Local source-template review:** [D01 0:26](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=26)-0:33.
- **F17 Select an exact captured request:** [D01 0:33](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=33)-0:44.
- **F13 / F05 / F06 Memory-backed plans and browser evidence:** [D01 0:44](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=44)-1:06.
- **F14 Saved automatic-scan progress:** [D01 1:06](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=66)-1:27.
- **F15 / F10 Ephemeral session for one run:** [D01 1:27](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=87)-3:11.
- **F11 / F08 / F16 Reviewed playbook and result learning:** [D01 3:22](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=202)-5:08.

The playbook recording asserts that the rendered lesson list contains the new manual observation, but that particular draft is below the visible fold. The earlier F04/F16 chapter visibly demonstrates the draft-to-approval lifecycle. F15 demonstrates one-run synthetic bearer authentication and redaction; private-window sign-in and MFA are not demonstrated. The broad-scan snapshot includes both positive execution evidence and unfinished/error cases. A successful assertion for a chapter means its stated UI behavior was observed, not that all inputs or workflows were covered.

### 7.3 D02 · Conversational CLI

D02 replays actual Java-process pseudo-terminal events in their original order, scrolling long output progressively, compressing idle waits to at most three seconds, and holding completed output for reading. No terminal output is synthesized. The model is explicitly disabled. The `/auto` fixture produces an execution witness; `/csp` produces reflection without a witness. [D02 chapter index](https://github.com/arian-lrd/EECS3311-project/blob/main/docs/stage-2/supplemental-cli-index.json) and [actual PTY transcript](https://github.com/arian-lrd/EECS3311-project/blob/main/docs/stage-2/supplemental-cli-transcript.json).

- **F09 Start the conversational terminal:** [D02 0:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=0)-0:10.4.
- **F01, F09 Refuse a page outside every workspace:** [D02 0:10.4](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=10.4)-0:18.1.
- **F01, F09, F13, F14 Add only the exact host and resume the one-URL scan:** [D02 0:18.1](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=18.1)-0:39.3.
- **F09, F13, F14 Retrieve the saved result:** [D02 0:39.3](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=39.3)-0:54.9.
- **F09, F13 Reconstruct the exact execution-witness payload:** [D02 0:54.9](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=54.9)-1:05.8.
- **F10, F13, F14 Run the CSP-protected synthetic control:** [D02 1:05.8](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=65.8)-1:25.5.
- **F09, F10, F13 Do not promote reflection to a confirmed payload:** [D02 1:25.5](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=85.5)-1:33.3.
- **F09, F10 Show the bounded conversation commands:** [D02 1:33.3](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=93.3)-1:45.5.
- **F09, F10 Refuse shell-like input without execution:** [D02 1:45.5](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=105.5)-1:52.9.
- **F10, F15 Clear the chat's ephemeral session:** [D02 1:52.9](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=112.9)-2:00.3.
- **F09 Exit the conversational terminal:** [D02 2:00.3](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=120.3)-2:05.3.

The clear-session command is exercised with an empty session; it does not establish successful login capture. D02 uses two bounded single-page fixtures, not a complete Harbor Desk crawl.

### 7.4 D03 · Real local-model proposal and validation

D03 uses the recorded `b40a0ec` JAR, actual typed CLI commands and local `qwen3:4b`, with the same disclosed PTY replay/idle-compression method. Java 21 and installed Chrome pass runtime preflight, and the transcript records the exact verified JAR hash. One model planning request takes 74.003 seconds of actual capture time and returns `MODEL_PARTIAL`: Java retains a cited, fingerprinted `IMG_ERROR` recipe with origin `MODEL_COMPILED`, rejects a duplicate recipe, and preserves two returned unsupported-technique records as `OUT_OF_SCOPE` warnings. The linked saved plan/run records establish a `COMPLETED` run. The harmless baseline has HTTP 200, one request, `REFLECTION_ONLY`, and no execution; the retained model probe has HTTP 200, two requests, and `EXECUTION_OBSERVED` with a unique nonce. The model-origin probe ID matches the saved plan, so this witness is not attributed to a fallback recipe. [Actual PTY transcript and saved plan/run evidence](https://github.com/arian-lrd/EECS3311-project/blob/main/docs/stage-2/model-cli-transcript.json).

The previous D03 video and index remain available at [the original evidence commit](https://github.com/arian-lrd/EECS3311-project/tree/4beba949517c06b131599ec7ddc73ca46331471c/docs/stage-2). That run was incomplete and produced no witness. The replacement edit is 285.33 seconds. The following times come from its retained chapter index.

- **F06, F13 Start an isolated local-model demonstration:** [D03 0:00.0](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=0.000)-0:06.7.
- **F06, F13 Verify the configured local model:** [D03 0:06.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=6.667)-0:20.7.
- **F13 Verify the Java runtime used by the recorded commands:** [D03 0:20.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=20.667)-0:30.7.
- **F13 Verify the browser executable used by HuntAssist:** [D03 0:30.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=30.667)-0:42.0.
- **F04, F13 Import only the repository's synthetic XSS memory:** [D03 0:42.0](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=42.000)-1:41.7.
- **F01, F13 Create an exact-loopback demonstration workspace:** [D03 1:41.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=101.667)-2:23.7.
- **F05, F06, F13 Ask qwen3:4b to propose a constrained recipe (attempt 1):** [D03 2:23.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=143.667)-3:38.7.
- **F06, F13 Execute the saved plan and check its unique browser proof:** [D03 3:38.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=218.667)-4:45.3.

### 7.5 Feature coverage

- **F01:** [Original CLI 0:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=0) and [original GUI 0:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=0). Exact-host scope addition and automatic resume: [D02 CLI 0:18.1](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=18.1).
- **F02:** [Original CLI 0:06](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=6) and [original GUI 0:04](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=4).
- **F03:** [Original CLI 0:18](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=18) and [original GUI 0:08](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=8).
- **F04:** [Original CLI 0:30](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=30) and [original GUI 0:20](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=20). Expanded bug-type memory, retrieval, and explicit lesson approval: [D01 GUI 0:08](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=8).
- **F05:** [Original CLI 0:42](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=42) and [original GUI 0:24](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=24). Active XSS strategy and validated fallback execution: [D01 GUI 0:44](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=44).
- **F06:** [Original CLI 0:48](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=48) and [original GUI 0:28](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=28). Java fallback planning: [D01 GUI 0:44](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=44); real qwen3:4b proposal and partial validation: [D03 local model 2:23.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=143.667). D03 execution completes with a unique model-origin witness.
- **F07:** [Original CLI 0:24](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=24) and [original GUI 0:16](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=16).
- **F08:** [Original CLI 1:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=60) and [original GUI 0:37](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=37). Playbook outcome and draft memory delivery: [D01 GUI 3:22](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=202).
- **F09:** [Original CLI 0:54](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=54) and [original GUI 0:33](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=33). Conversational scope refusal: [D02 CLI 0:10.4](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=10.4); saved result: [D02 CLI 0:39.3](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=39.3); exact witness payload: [D02 CLI 0:54.9](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=54.9).
- **F10:** [Original CLI 1:06](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/cli-demo.mp4#t=66) and [original GUI 0:12](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/browser-demo.mp4#t=12). One-run header redaction: [D01 GUI 1:27](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=87); shell-like input refusal: [D02 CLI 1:45.5](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=105.5).
- **F11:** [D01 GUI 3:22](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=202) shows draft cards, approval, matching, and a manual outcome. Recorder assertions verify delivery of the memory draft in the rendered page; that specific draft is below the visible fold.
- **F12:** [D01 GUI 0:26](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=26) shows real template findings with source coordinates and remediation.
- **F13:** [D01 GUI 0:44](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=44) shows a fallback plan, recipe identity, and unique browser witness; [D02 CLI 0:54.9](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=54.9) reconstructs its CLI counterpart. [D03 local model 2:23.7](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/model-cli-demo.mp4#t=143.667) separately shows real model proposal/validation, followed by a completed browser run with a unique model-origin witness.
- **F14:** [D01 GUI 1:06](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=66) shows the broad scan start and saved RUNNING progress, with incomplete/error cases; [D02 CLI 0:18.1](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=18.1) shows a completed one-page scan, and [D02 CLI 1:05.8](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=65.8) shows the CSP control.
- **F15:** [D01 GUI 1:27](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=87) shows an authenticated synthetic one-run bearer test, cleared input, and omitted session value. Private interactive sign-in/MFA is not recorded. [D02 CLI 1:52.9](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-cli-demo.mp4#t=112.9) clears an empty CLI session only.
- **F16:** [D01 GUI 0:08](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=8) shows explicit approval of a draft; [D01 GUI 3:22](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=202) shows playbook outcomes and draft lesson states; recorder assertions verify the new playbook lesson in the rendered page below the visible fold.
- **F17:** [D01 GUI 0:33](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=33) shows synthetic HAR request and parameter selection into the planner.
- **F18:** [D01 GUI 0:00](https://raw.githubusercontent.com/arian-lrd/EECS3311-project/main/docs/stage-2/supplemental-gui-demo.mp4#t=0) shows the actual Harbor Desk home and lab guide, used as the target for subsequent tests.

## Appendix A. Requirement traceability

- **FR-01/FR-02:** F01, `ProjectService`, `ProgramScope`, all import/discovery/testing services; implemented.
- **FR-03/FR-04:** F02 and F17, `TrafficImporter`, `EvidenceService`, `CapturedRequestService`; implemented with minimized provenance.
- **FR-05/FR-06:** F03 and F07; partially implemented because parameter, GraphQL, workflow, and full auth-state inventory are absent.
- **FR-07/FR-08:** F04, F11, F16; implemented with exported/bundled sources instead of live Notion.
- **FR-09:** F07; implemented as profile count/status comparison, not body-level authorization analysis.
- **FR-10/FR-11:** F06 and F13/F14; implemented through bounded local-model planning and saved evidence/reference IDs.
- **FR-12:** F06/F10/F13; implemented through recipe and output validation, scope checks, and qualified result language.
- **FR-13/FR-14:** F08/F11/F16; implemented without the full planned account-context dimension.
- **FR-15:** F09; implemented for supported evidence questions and bounded conversational workflows, not a general tool agent.
- **FR-16/FR-19:** F10; replaced by local-only model use and minimized prompts rather than a per-project remote-provider policy.
- **FR-17:** F02/F04/F06/F08/F10/F11/F13/F14/F16; implemented across import, version, plan, run, coverage, and lesson records.
- **FR-18:** All services and adapters; implemented through typed errors, fallback status, interrupted-run recovery, store locking, and bounded evidence.
- **FR-20:** F05/F13; implemented with passive and active XSS contracts.
- **FR-21:** GUI controllers, `HuntAssistCommand`, `CliOutput`, `ChatIntentParser`, and `ChatSession`; implemented.

## Appendix B. Repository artifact manifest

The repository package contains complete Java source, Maven configuration, safe fixtures, README instructions, `.gitignore`, `.env.example`, editable report source and its generated PDF, five demonstration MP4s, supplemental chapter/provenance indexes, two actual CLI transcripts, recording scripts, and the per-suite verification summary. The submission checklist records publication and receipt checks separately. Recording limits, unavailable usage totals, and the historical weekly-commit deficiency remain explicit in this report.
