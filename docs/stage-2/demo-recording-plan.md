# Stage 2 Feature Demonstration Recording Plan

The existing `browser-demo.mp4` and `cli-demo.mp4` demonstrate the original F01-F10 workbench. Record the two supplemental videos below so the submitted evidence also covers the current memory-driven active-testing implementation.

Use only the fictional Harbor Desk application on `127.0.0.1`. Record the running software rather than slides. Hide notifications, browser autofill, private notes, terminal history, cookies, tokens, and unrelated local paths. Say the feature ID and name at the start of each segment, and show the invocation, input, running behavior, output, AI role, and one useful alternative or error path when appropriate.

## One-time preparation

From the repository root:

```sh
mvn clean verify
java -jar target/huntassist.jar lab serve --port 8787
```

In a separate terminal, prepare an isolated demonstration store:

```sh
java -jar target/huntassist.jar --store local-data/stage2-demo memory import samples/memory/xss.json
java -jar target/huntassist.jar --store local-data/stage2-demo project create --name "Stage 2 Harbor Desk" --include 127.0.0.1
```

If the local model will be shown, start Ollama on loopback and use `qwen3:4b`. Keep the Harbor Desk terminal running while recording. Do not run the GUI and standalone CLI against the same store at the same time.

## D01 - GUI, memory, and active XSS

Start the GUI with an isolated store:

```sh
HUNTASSIST_OLLAMA_MODEL=qwen3:4b java -jar target/huntassist.jar --store local-data/stage2-demo serve
```

Recommended segment order:

| Planned time | Feature IDs | What the recording must visibly prove |
|---|---|---|
| 0:00 | F18 | Open/reset Harbor Desk at `http://127.0.0.1:8787/practice/`; identify it as a loopback synthetic target. |
| 0:30 | F04, F16 | Open XSS memory; show preserved source/method provenance, retrieve context, create a lesson, approve or retire it, and explain that drafts are not trusted automatically. |
| 2:00 | F14 | Paste only the `/practice/` URL into Quick XSS scan; show bounded exact-origin discovery of query, fragment, and eligible POST inputs. |
| 4:30 | F05, F06, F13 | Show the active XSS module/executor pair; open a plan and run; show cited memory, `MODEL_COMPILED` or the explicit fallback status, trusted payload preview, recipe fingerprint, execution proof, reflection-only result, and a safe control. |
| 6:30 | F17 | Import a synthetic Burp/HAR capture and select one scoped request and parameter without importing live credential values. |
| 7:30 | F12 | Review `samples/source-review/announcement.html`; show rule ID, line, column, and suggested fix. |
| 8:30 | F08, F11 | Draft and approve a playbook card, match it to evidence, record an outcome, and show that its reusable lesson remains behind an approval gate. |
| 10:00 | F10, F15 | Complete a Harbor Desk sign-in in the private window, reuse the ephemeral session for a scan, clear it, and state that password/form values and browser state are not persisted. |

Before stopping, show one bounded limitation or refusal, such as an out-of-scope link, excluded form, or coverage note. Do not expose the content of session values.

## D02 - conversational CLI

Close the GUI first, then start the terminal conversation against either the same demonstration store or a fresh store chosen for the scope-follow-up demonstration:

```sh
HUNTASSIST_OLLAMA_MODEL=qwen3:4b java -jar target/huntassist.jar --store local-data/stage2-chat-demo
```

Recommended segment order:

| Planned time | Feature IDs | What the recording must visibly prove |
|---|---|---|
| 0:00 | F01, F09 | Say `Test http://127.0.0.1:8787/practice/ for XSS`; show the out-of-scope refusal, say `add it to the scope`, show the exact-host workspace, and show automatic resume. |
| 0:45 | F14 | Show that the scan begins from one URL without parameter, context, plan, or run identifiers. |
| 1:30 | F09, F13 | Say `show the last result`, then `show payloads`; show exact witness payloads and distinguish execution, reflection, incomplete, and unobserved results. |
| 2:30 | F09, F10 | Show `help`; enter a shell-like or unsupported phrase and show that it is not executed; clear any captured session and exit. |

## Final video index

Fill this table with actual links and timestamps after editing. A single visible segment may support several features, but every feature must have a row or an explicit cross-reference.

| Feature | Name | Video URL | Start-end | Interface | AI role | Alternative/error shown |
|---|---|---|---|---|---|---|
| F01 | Workspace and scope |  |  | CLI/GUI | Deterministic |  |
| F02 | Traffic ingestion |  |  | CLI/GUI | Deterministic |  |
| F03 | Surface inventory |  |  | CLI/GUI | Deterministic |  |
| F04 | Methodology memory |  |  | GUI | Hybrid |  |
| F05 | Modular analysis |  |  | CLI/GUI | Hybrid architecture |  |
| F06 | Grounded planning |  |  | GUI | Hybrid |  |
| F07 | Profile comparison |  |  | CLI/GUI | Deterministic |  |
| F08 | Coverage and outcomes |  |  | GUI | Deterministic |  |
| F09 | Natural-language investigation |  |  | CLI | Hybrid delivery |  |
| F10 | Privacy and provenance |  |  | CLI/GUI | Deterministic |  |
| F11 | Reviewed playbook |  |  | GUI | Deterministic |  |
| F12 | Source-template review |  |  | GUI | Deterministic |  |
| F13 | Active XSS plan and execution |  |  | GUI/CLI | Hybrid |  |
| F14 | One-URL discovery |  |  | GUI/CLI | Hybrid orchestration |  |
| F15 | Ephemeral authentication |  |  | GUI | Deterministic |  |
| F16 | Reviewed memory learning |  |  | GUI | Deterministic |  |
| F17 | Captured-request selection |  |  | GUI | Deterministic |  |
| F18 | Harbor Desk lab |  |  | Browser/CLI | Deterministic |  |

## Publication and report checks

- Prefer a video host whose timestamp links seek reliably and open without login or an access request.
- Verify every direct link in a signed-out/private browser.
- Confirm text and audio are legible and the visible target is loopback-only.
- Replace the planned times with actual edit times.
- Update every Section 2 feature entry and Section 7 of `report.md`.
- Regenerate the PDF with `python3 scripts/render_stage2_report.py --final` and click all links in the PDF.

