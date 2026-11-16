# Stage 2 Submission Checklist

This checklist separates what is already verifiable in the repository from the items that still require the account holder or a final release pass. Do not mark a pending item complete without checking the actual artifact.

## Ready in the repository

- [x] Java 21 source with shared GUI and CLI application services.
- [x] Local Ollama integration for bounded ranking, interpretation, and constrained XSS recipe proposals.
- [x] More than ten meaningful features mapped from Stage 1 through the current implementation.
- [x] Seven implemented design patterns documented with participants, methods, rationale, and Stage 1 comparison.
- [x] Updated class, use-case, and active-XSS sequence diagrams in the report generator.
- [x] Maven build, migrations V1-V8, safe sample data, `.gitignore`, and `.env.example`.
- [x] README prerequisites, build instructions, GUI/CLI launch steps, Ollama configuration, examples, restrictions, and security notes.
- [x] Current full verification record: 182 tests, zero failures, zero errors, and zero skips.
- [x] Existing GUI and typed-CLI recordings for the original F01-F10 workbench.
- [x] No real API keys or credentials found in the tracked configuration or sample data.
- [x] GitHub repository URL: <https://github.com/arian-lrd/EECS3311-project>.

## Pending account-holder action

- [ ] Record supplemental video D01 using the GUI and loopback Harbor Desk lab.
- [ ] Record supplemental video D02 using the conversational CLI.
- [ ] Publish both recordings at URLs that open without an access request.
- [ ] Replace every `Supplemental segment ... required` entry in `report.md` with the final video URL and exact timestamp.
- [ ] Replace the D01/D02 planning text in Section 7 with the final direct links and actual timestamps.
- [ ] Check the Codex account or billing history for an exact development-model name, total token use, and project-relevant cost. Add only values that can be verified; otherwise retain the report's explicit unavailable/not-recorded explanation.
- [ ] If desired, capture Ollama prompt/evaluation token counts during the final model-backed demonstration; the current application does not persist them.

## Final release pass

- [ ] Run `python3 scripts/render_stage2_report.py --final`. The final-mode guard must succeed; it rejects unresolved recording language.
- [ ] Open every page of `docs/stage-2/stage2-report.pdf` and confirm that headings, diagrams, links, page numbers, and code blocks are legible.
- [ ] Run `mvn -Dhuntassist.browser.tests=true clean verify` with Chrome available and confirm the final test total and failures.
- [ ] Confirm `git status` contains only intended Stage 2 artifacts and no `local-data`, captures, cookies, tokens, keys, `.env`, database, or build output.
- [ ] Commit the report, checklist, recording plan, videos or video links, and README changes using a meaningful message.
- [ ] Push local commit `951c224` and the final Stage 2 commit to `origin/main`.
- [ ] Confirm `origin/main` and local `HEAD` match.
- [ ] Open the repository, PDF, every commit link, and every video link in a logged-out/private browser.
- [ ] Submit <https://github.com/arian-lrd/EECS3311-project> through the course submission system and verify the receipt.

## Historical gap that cannot be repaired retroactively

- Period 1, 20-26 October 2026: 0 of 5 required meaningful code commits.
- Period 2, 27 October-2 November 2026: 0 of 5 required meaningful code commits.
- Period 3, 3-9 November 2026: 0 of 5 required meaningful code commits.

The report records this honestly. Do not backdate commits or rewrite history. The Stage 2 instructions state that a deficiency in any of these periods produces one five-point deduction in total.

