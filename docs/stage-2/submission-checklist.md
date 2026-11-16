# Stage 2 Submission Checklist

Status updated 16 November 2026. The completed evidence package was published and anonymously verified at [commit 4beba949](https://github.com/arian-lrd/EECS3311-project/commit/4beba949517c06b131599ec7ddc73ca46331471c). The user reports submitting the repository URL, but the course receipt has not been independently verified. The implementation snapshot and these later report/demo additions remain dated honestly.

## Implemented and locally verified

- [x] Java 21 source with GUI and CLI adapters sharing application services; 18 report feature entries mapped from Stage 1 to the implementation.
- [x] Bounded local Ollama integration, constrained XSS recipes, and explicit deterministic fallback states.
- [x] Five course pattern families documented with actual participants and methods: Strategy, Adapter, Command, Facade, and framework-supported Observer. Repository, Registry, and Specification are additional documented patterns.
- [x] Source-verified UML class, use-case, and active-XSS sequence diagrams in the report generator.
- [x] Maven build, migrations V1–V8, synthetic samples, `.gitignore`, `.env.example`, and README setup/launch/model instructions.
- [x] Retained browser-enabled verification: 37 suites, 182 tests executed, zero failures, zero errors, zero skips.
- [x] Fresh standard verification: 182 tests discovered, 157 executed, 25 skipped, zero failures and errors. Skipped browser cases are not counted as passed. Commands and evidence are recorded in `verification-summary.json`.
- [x] Original GUI and typed-CLI recordings retained for F01–F10.
- [x] D02 conversational recording, exact PTY transcript, and 125.3-second chapter index complete locally.
- [x] D03 actual model interaction retained in its transcript: the first planning request did not complete and used fallback, followed by `MODEL_PARTIAL` with a compiled recipe; browser run incomplete after baseline error, no execution witness.
- [x] AI usage record states unavailable historical per-session model, token totals, and project-specific monetary costs explicitly; it does not invent billing values.
- [x] User reports submitting <https://github.com/arian-lrd/EECS3311-project> to the course system.

## Evidence completion and limits

- [x] D01 GUI export and JSON index complete locally (308 seconds); full FFmpeg decode passed. The initial F14 navigation-timeout, continuation, and omitted final scope step remain explicit in the index.
- [x] D03 corrected MP4 replay and JSON index complete locally (228 seconds); full FFmpeg decode passed and the model/failure frames were inspected.
- [x] Every F01–F18 feature video row and report Section 7 use the actual completed video indexes; D01 chapter mappings match the final export.
- [x] Final PDF generated with `scripts/render_stage2_report.py --final`; all final-mode guards passed.
- [x] All 26 PDF pages visually inspected, including diagrams, headings, code blocks, and page numbers. All 58 unique source URLs match the 134 PDF link annotations; text and links remain within page bounds. Public access is a separate check below.

D01 F14 demonstrates saved partial progress while the overall scan is still running; it does not prove complete Harbor Desk coverage. D02 uses the bounded `/auto` and `/csp` fixtures. D01 F15 covers a synthetic one-run authorization header; D02 clears an empty session. Private interactive sign-in, MFA, and captured browser-session reuse are not demonstrated. The final D01 playbook lesson is verified by recorder assertions below the visible fold; the earlier memory chapter visibly shows draft approval. D03 demonstrates constrained model planning and an incomplete browser execution, not successful model-backed execution proof. All three supplements use captions or terminal labels without spoken narration.

## Publication verified; course receipt user-reported

- [x] Reviewed the final changed-file set and checked credential patterns: only intended documentation, scripts, and synthetic evidence are included; no local stores, real credentials, cookies, keys, `.env`, databases, or build output were added.
- [x] Committed the report, generator, guide, checklist, indexes, recordings, and supporting changes as `4beba949` with a meaningful message.
- [x] Pushed the authorized evidence changes to `origin/main`.
- [x] Verified local and remote evidence commits match; compared the published Git blob IDs of the README, report source/PDF, verification summary, five videos, and three indexes with the local files.
- [x] Verified anonymous HTTP access to the report, all five MP4s, and the indexes. PDF and text bytes match; MP4 headers are readable and published blob IDs match the locally decoded videos. Chapter times were checked locally; raw-video fragment seeking depends on the browser/player.

Course submission receipt: not independently checked. The user reports submitting the unchanged repository URL. This checklist-only publication record follows the verified evidence commit and does not alter the report or recordings.

The application source has not changed during the documentation/demo completion pass. Existing browser-enabled and fresh standard verification are retained; another full run is needed only if code changes or a new issue justifies it. Account-level AI billing is unavailable and is disclosed, rather than treated as a publication blocker.

## Historical gap that cannot be repaired retroactively

- Period 1, 20–26 October 2026: 0 of 5 required meaningful code commits.
- Period 2, 27 October–2 November 2026: 0 of 5 required meaningful code commits.
- Period 3, 3–9 November 2026: 0 of 5 required meaningful code commits.

The report records this honestly. Do not backdate commits or rewrite history. The Stage 2 instructions state that a deficiency in any of these periods produces one five-point deduction in total.
