# AI Usage Record for Stage 2

Use this worksheet to capture only values that can be verified from the relevant account, application output, or recording. The report already explains when a total is not exposed; do not invent a number to fill a blank.

| Tool/platform | Model | Project tasks | Verified token total | Verified money cost | Evidence/date checked |
|---|---|---|---:|---:|---|
| OpenAI Codex | Confirm from account/session history | Requirements, design, implementation, debugging, tests, documentation |  |  |  |
| Ollama | `qwen3:4b` | Constrained XSS recipe planning, optional memory interpretation and review ranking | Not persisted by HuntAssist | $0 API cost | Local verification record; confirm final demo |

## Representative interactions to retain in the report

- The user clarified that XSS is the prototype vulnerability family, which led to separate category-neutral memory, `TestingModule`, and `TestingExecutor` contracts.
- The user asked for one-URL testing rather than parameter-heavy commands, which led to `XssAutoScanService` and the conversational CLI.
- Local Harbor Desk testing exposed missing scope follow-up and payload visibility, which led to pending-scan resume and `show payloads`.
- Model output is accepted only as constrained recipe data. Java validates citations and context, renders the nonce-bound proof, fingerprints the recipe, recompiles it, executes it in a contained browser, and qualifies the saved evidence.

## Final transfer into the report

After verifying any totals, update Section 5 of `docs/stage-2/report.md`, regenerate `stage2-report.pdf`, and ensure the values are consistent with the demonstration. If the platform does not expose an aggregate total, keep the explicit unavailable/not-recorded statement and identify what was checked.
