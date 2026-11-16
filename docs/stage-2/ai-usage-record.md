# AI Usage Record for Stage 2

This record distinguishes verified project evidence from information that is not available in the repository. It does not infer token totals or allocate a subscription charge to this project. Account billing history has not been independently checked.

| Tool/platform | Model | Project tasks | Verified token total | Verified money cost | Evidence/date checked |
|---|---|---|---:|---:|---|
| OpenAI Codex | Exact historical per-session model not verified | Requirements, design, implementation, debugging, tests, documentation | Unavailable: no verified project-wide aggregate in repository | Unavailable: no project-specific invoice or reliable subscription allocation | Repository and report reviewed 16 November 2026; account/session ledger not verified |
| Ollama | `qwen3:4b` | Constrained XSS recipe planning, optional memory interpretation and review ranking | Unavailable: not persisted by HuntAssist | $0 API cost; electricity and hardware costs not measured | Earlier local verification in `docs/stage-3/active-xss-verification.md`; actual 16 November D03 commands/output in `model-cli-transcript.json` |

The final D03 capture uses `qwen3:4b` and the verified `b40a0ec` JAR (SHA-256 `5920630b2f41f116fb07584af152a0b7f442a1565caf9e611ad07c0645588237`). Its first planning request takes 74.003 seconds and returns `MODEL_PARTIAL`, retaining one cited `MODEL_COMPILED` `IMG_ERROR` recipe with a validated fingerprint. Java rejects a duplicate executable recipe and preserves two returned unsupported-technique records as `OUT_OF_SCOPE` warnings. The saved run is `COMPLETED`: its harmless baseline is reflection-only (HTTP 200, one request, no execution), and the retained model-origin probe produces `EXECUTION_OBSERVED` with a unique nonce (HTTP 200, two requests). The transcript includes the linked saved plan/run records, runtime preflight, and JAR provenance. The [earlier D03 transcript](https://github.com/arian-lrd/EECS3311-project/blob/4beba949517c06b131599ec7ddc73ca46331471c/docs/stage-2/model-cli-transcript.json) preserves the original unsuccessful planning request and incomplete browser run; the follow-up does not rewrite that history.

## Representative interactions to retain in the report

- The user clarified that XSS is the prototype vulnerability family, which led to separate category-neutral memory, `TestingModule`, and `TestingExecutor` contracts.
- The user asked for one-URL testing rather than parameter-heavy commands, which led to `XssAutoScanService` and the conversational CLI.
- Local Harbor Desk testing exposed missing scope follow-up and payload visibility, which led to pending-scan resume and `show payloads`.
- Model output is accepted only as constrained recipe data. Java validates citations and context, renders the nonce-bound proof, fingerprints the recipe, recompiles it, executes it in a contained browser, and qualifies the saved evidence.

## Updating verified usage

If account records or future demonstration logs provide verified totals, update Section 5 of `docs/stage-2/report.md`, regenerate `stage2-report.pdf`, and keep this record consistent with that evidence. Until then, retain the explicit unavailable/not-recorded statements.
