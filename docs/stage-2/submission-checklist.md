# Stage 2 Submission Checklist

Status updated 16 November 2026. The follow-up scan fixes, successful replacement D03 video, and final report were published and anonymously verified at [commit c7e4218](https://github.com/arian-lrd/EECS3311-project/commit/c7e42184e5ec0fc563111bd114312a671f9523c8). The original evidence package remains available at [commit 4beba949](https://github.com/arian-lrd/EECS3311-project/commit/4beba949517c06b131599ec7ddc73ca46331471c). The user reports submitting the repository URL, but the course receipt has not been independently verified. The implementation snapshot and these later report/demo additions remain dated honestly.

## Implemented and locally verified

- [x] Java 21 source with GUI and CLI adapters sharing application services; 18 report feature entries mapped from Stage 1 to the implementation.
- [x] Bounded local Ollama integration, constrained XSS recipes, and explicit deterministic fallback states.
- [x] Five course pattern families documented with actual participants and methods: Strategy, Adapter, Command, Facade, and framework-supported Observer. Repository, Registry, and Specification are additional documented patterns.
- [x] Source-verified UML class, use-case, and active-XSS sequence diagrams in the report generator.
- [x] Maven build, migrations V1–V8, synthetic samples, `.gitignore`, `.env.example`, and README setup/launch/model instructions.
- [x] Browser-enabled backend verification before the final HTML refresh correction: 38 suites, 191 tests executed, zero failures, errors, or skips; `BUILD SUCCESS` at 01:58:53 Toronto on 16 November. `verification-summary.json` records the exact command, source commit `5ddfdfe`, source/sample/JAR hashes, and per-suite results.
- [x] Intermediate `b40a0ec` standard verification: 191 discovered, 165 executed, 26 browser-gated skips, zero failures/errors, `BUILD SUCCESS` at 02:10:03 Toronto. Only the refresh HTML control and its MVC assertion changed after the full browser run; Java backend and sample memory are unchanged.
- [x] Historical evidence retained at the original publication commit: browser-enabled 182 tests with no skips; standard 182 discovered/157 executed/25 skipped. The intermediate 188 discovered/163 executed/25 skipped standard run preceded the final focused-mode and shutdown-race tests and is not final-source verification.
- [x] Original GUI and typed-CLI recordings retained for F01–F10.
- [x] D02 conversational recording, exact PTY transcript, and 125.3-second chapter index complete locally.
- [x] Original D03 interaction preserved at commit `4beba949`: unsuccessful first planning request, partial model plan, then incomplete browser run with no execution witness.
- [x] AI usage record states unavailable historical per-session model, token totals, and project-specific monetary costs explicitly; it does not invent billing values.
- [x] User reports submitting <https://github.com/arian-lrd/EECS3311-project> to the course system.

## Original evidence completion and limits (4beba949)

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

The preceding publication checks describe the earlier evidence commit. A subsequent 16 November implementation pass changes GUI scan scheduling, browser failure diagnostics, synthetic memory, and the lab's optional focused navigation. Its fresh verification, replacement media, report/PDF QA, and publication must be checked independently. Account-level AI billing remains unavailable and is disclosed.

## Follow-up implementation and replacement evidence

- [x] Verify the changed implementation: the 191-test browser-enabled run at `5ddfdfe` executed every test and packaged successfully; the intermediate `b40a0ec` HTML-control/MVC standard run separately passed 165 executed tests with 26 skips. Earlier standard runs remain separately identified as historical.
- [x] Final D03 capture on the verified `b40a0ec` JAR verified against saved plan/run records: one model planning call, `MODEL_PARTIAL`, retained cited `MODEL_COMPILED` recipe, `COMPLETED` browser run, harmless non-executing baseline, and unique model-origin execution witness. Exact tested-JAR hash and runtime preflight are recorded.
- [x] The b40a0ec standard verification passed; the retained successful D03 JAR SHA-256 is `5920630b2f41f116fb07584af152a0b7f442a1565caf9e611ad07c0645588237`.
- [x] Verify/build final `a141bbe`: 165 executed, 26 skipped, zero failures/errors; JAR hash and two-click real-browser refresh check retained in verification-summary.json.
- [x] Retain historical D01 with explicit coverage limits and integrate successful D03 on `b40a0ec`; no new videos recorded, per user instruction. Unsuccessful replacement GUI attempts are not published as completion evidence.
- [x] Update report/README evidence claims and every affected timestamp from the replacement indexes, preserving links to the original published evidence.
- [x] Regenerated the 28-page final PDF; inspected rendered pages and verified every Markdown HTTPS link is present in the PDF. Replacement D03 fully decoded with FFmpeg; timestamps match its index.
- [x] Rechecked the final source tree, synthetic memory, and packaged JAR against their saved verification hashes; reran the Chrome refresh regression without recording video. Both corrected-form clicks fetched a new response.
- [x] Corrected the report's orphaned headings, regenerated with `--final`, and visually inspected all 28 pages. All 64 distinct Markdown HTTPS links are present in the PDF, and text stays within page bounds. All five MP4s passed a full FFmpeg decode and remain byte-for-byte unchanged during this finalization.
- [x] Published the follow-up package through `c7e4218` to `origin/main`. The remote branch matched the local commit. Anonymous HTTP reads returned 200 and matched the local size and SHA-256 for all 19 checked artifacts: README, report renderer, and every Stage 2 document, video, index, transcript, snapshot, and verification summary.

The follow-up publication checks above describe `c7e4218`. This checklist-only completion record follows that verified commit; it does not change the implementation, report, or recordings.

## Historical gap that cannot be repaired retroactively

- Period 1, 20–26 October 2026: 0 of 5 required meaningful code commits.
- Period 2, 27 October–2 November 2026: 0 of 5 required meaningful code commits.
- Period 3, 3–9 November 2026: 0 of 5 required meaningful code commits.

The report records this honestly. Do not backdate commits or rewrite history. The Stage 2 instructions state that a deficiency in any of these periods produces one five-point deduction in total.
