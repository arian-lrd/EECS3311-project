# Stage 2 Demonstration Reproduction Guide

The original `browser-demo.mp4` and `cli-demo.mp4` cover the F01–F10 workbench. The D01–D03 supplements capture the implementation through its real GUI or executable Java terminal. They were prepared on 16 November 2026; they are not represented as recordings completed before the submission deadline.

The scripts retain actual application output. GUI captions identify the operation; terminal videos replay recorded pseudo-terminal events in order, with long output scrolling progressively and idle waits compressed. None has spoken narration. The JSON indexes record edit times and limitations; the terminal transcripts also retain actual output and elapsed capture times. Report Sections 2 and 7 provide the feature-to-video index rather than a second table of planned timestamps here.

## Prerequisites

Run commands from the repository root with Java 21 and the packaged `target/huntassist.jar`. If the JAR needs rebuilding, use the README build instructions. A documentation-only update does not require repeating the full browser suite.

- Google Chrome or Chromium must be installed. Set `HUNTASSIST_BROWSER` for D01 or pass `--browser` to the terminal recorders when its executable differs from the macOS default.
- D01 needs Node.js and the Playwright package. `HUNTASSIST_PLAYWRIGHT` may point to an existing Playwright package; otherwise Node resolves `playwright` normally.
- The terminal recorders need Python with Pillow and FFmpeg with `libx264`. They use a Unix pseudo-terminal. Pass `--font` to select an installed monospace font when `/System/Library/Fonts/Menlo.ttc` is unavailable.
- D03 additionally needs a running local Ollama service on `127.0.0.1:11434` with `qwen3:4b` installed. D01 and D02 deliberately disable model use to show the labeled Java fallback.

Install the recording dependencies in local, ignored directories:

```sh
npm install --prefix target/demo-tools playwright@1.62.1
export HUNTASSIST_PLAYWRIGHT="$PWD/target/demo-tools/node_modules/playwright"
python3 -m venv .venv
.venv/bin/python -m pip install Pillow==13.0.0
```

Use `.venv/bin/python` in place of `python3` below when using this environment. FFmpeg is a separate executable; pass its path with `--ffmpeg` if it is not on `PATH`.

Use the synthetic loopback lab and a dedicated store. The scripts do not require personal captures, real credentials, or external targets. Keep recorder output under `target/`; generated submission artifacts go under `docs/stage-2/`.

## D01 — real GUI recording

Start the lab in one terminal:

```sh
java -jar target/huntassist.jar lab serve --port 18787
```

Start the GUI in another terminal, using a fresh, isolated store:

```sh
HUNTASSIST_OLLAMA_MODEL="" java -jar target/huntassist.jar --store local-data/stage2-gui-demo serve --port 18765
```

Record the GUI in a third terminal:

```sh
HUNTASSIST_BROWSER_URL=http://127.0.0.1:18765 HUNTASSIST_LAB_URL=http://127.0.0.1:18787 HUNTASSIST_DEMO_DIR=target/supplemental-gui-demo node scripts/supplemental-gui-demo.cjs
```

The script opens a real browser context, performs the operations, and asserts the resulting UI. It records Harbor Desk (F18), memory and reviewed learning (F04/F16), source review (F12), synthetic capture selection (F17), active planning/execution (F13), one-URL discovery (F14), a one-run synthetic bearer input (F15), and reviewed playbook outcomes (F11/F08/F16). It also attempts a final scope-refusal chapter; that chapter timed out in the captured run while waiting for the scan service, and is omitted from the published edit. D02 supplies the actual F01 refusal evidence.

A successful uninterrupted capture can be exported with:

```sh
python3 scripts/export_gui_demo.py target/supplemental-gui-demo
```

For the captured submission run, the F14 browser navigation wait reached 600 seconds while the server scan continued. The continuation opens the same saved scan and records its actual progress, followed by the remaining features. To reproduce that recovery, retain the same running GUI and store; set the workspace path and scan ID from that run:

```sh
HUNTASSIST_DEMO_RESUME_WORKSPACE=/projects/WORKSPACE_ID HUNTASSIST_DEMO_RESUME_SCAN=SCAN_ID HUNTASSIST_DEMO_DIR=target/supplemental-gui-continuation node scripts/supplemental-gui-demo.cjs
python3 scripts/export_gui_demo.py target/supplemental-gui-demo --continuation target/supplemental-gui-continuation
```

The exporter accepts this join only when the initial F14 chapter records the navigation timeout and the retained chapters pass their UI assertions. It may omit the failed final F01/F10 chapter, recording that failure explicitly in `omittedIncompleteTailChapters`. It checks that the encoded source footage reaches every retained timestamp. It retains the actual scan start, then joins the later saved-progress recording in chronological order. `supplemental-gui-index.json` identifies the omitted waiting/gap, source recordings, original times, hashes, and edited chapter times. Raw WebM recordings and `chapters.json` remain in `target/`; the exported scan snapshot is `supplemental-gui-scan-snapshot.txt`.

The actual capture directories for this submission are `target/supplemental-gui-demo-v3` and `target/supplemental-gui-demo-v3-tail`. Recreate the 308-second edit from those retained recordings with:

```sh
python3 scripts/export_gui_demo.py target/supplemental-gui-demo-v3 --continuation target/supplemental-gui-demo-v3-tail --ffmpeg ffmpeg
```

Actual chapter starts are 00:00 F18, 00:08 F04/F16, 00:26 F12, 00:33 F17, 00:44 F13/F05/F06, 01:06 F14, 01:27 F15/F10, and 03:22 F11/F08/F16.

The F14 snapshot is partial: it shows a still-running scan with incomplete/error cases, not completed Harbor Desk coverage. F15 demonstrates the masked one-run synthetic authorization-header path and its absence from saved output. It does not demonstrate private interactive sign-in, MFA, or captured browser-session reuse. In the final playbook chapter, recorder assertions verify the new lesson in the rendered page below the visible fold; the earlier F04/F16 chapter visibly demonstrates draft approval.

## D02 — conversational terminal recording

The recorder starts and stops its own loopback lab on port 8878, creates a temporary store, and launches the actual Java conversational terminal with the model disabled:

```sh
python3 scripts/record_conversational_demo.py --java java --jar target/huntassist.jar --port 8878 --ffmpeg ffmpeg
```

It writes `supplemental-cli-demo.mp4`, `supplemental-cli-transcript.json`, and `supplemental-cli-index.json`. The completed edit is 125.3 seconds. Selected actual chapter starts are:

| Edit time | Visible behavior |
|---|---|
| 00:10.4 | Refuse a URL outside every workspace (F01/F09). |
| 00:18.1 | Add only the exact host and resume the one-URL scan (F01/F09/F13/F14). |
| 00:39.3 | Retrieve the saved result (F09/F13/F14). |
| 00:54.9 | Reconstruct the exact execution-witness payload (F09/F13). |
| 01:05.8 | Run the CSP-protected control (F10/F13/F14). |
| 01:25.5 | Keep reflection distinct from execution proof (F09/F10/F13). |
| 01:45.5 | Refuse shell-like input (F09/F10). |
| 01:52.9 | Clear an empty ephemeral session (F10/F15). |

The `/auto` and `/csp` fixtures demonstrate a bounded one-URL workflow, not a full Harbor Desk crawl. Clearing an empty session is not evidence of authenticated session capture.

To regenerate the video from the retained transcript without repeating the application interaction:

```sh
python3 scripts/record_conversational_demo.py --render-only --ffmpeg ffmpeg
```

## D03 — actual local-model planning

Start Ollama if it is not already running, and install the model if needed:

```sh
ollama serve
```

In another terminal:

```sh
ollama pull qwen3:4b
python3 scripts/record_model_demo.py --java java --jar target/huntassist.jar --port 8879 --model qwen3:4b --ffmpeg ffmpeg
```

The recorder verifies the installed model, starts its own loopback lab and temporary store, captures at most two planning calls, and records the resulting browser run. It writes `model-cli-demo.mp4`, `model-cli-transcript.json`, and `model-cli-index.json`. The completed edit is 228 seconds. The first planning attempt begins at 01:32.0, the second at 02:30.7, and execution at 03:03.3. Use `--render-only` to regenerate the replay from the retained transcript.

The first planning request did not complete and used fallback with `MEMORY_RULES_MODEL_UNAVAILABLE`; the capture does not establish the cause. Its second plan reported `MODEL_PARTIAL`, including a `MODEL_COMPILED` `SVG_ONLOAD` recipe; Java rejected two contradictory unsupported model records. The subsequent browser run reported `INCOMPLETE` after a baseline error, with zero requests and no execution witness. This is evidence of actual constrained model planning and visible failure handling, not a successful model-backed exploit. Merely printing the configured model name is not evidence that a plan used it. The transcript and final index are authoritative if a later reproduction produces different outcomes.

## Report and publication verification

Keep every artifact's limitations beside its feature links. Check the generated MP4 files and indexes before inserting actual timestamps in the report. The final-mode PDF build requires all F01–F18 rows to contain HTTPS links with real time fragments and checks that locally referenced raw-GitHub video files exist:

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r scripts/requirements-report.txt
.venv/bin/python scripts/render_stage2_report.py --final
```

Inspect the PDF pages and links after rendering. A successful local render does not verify public access: after the authorized push, check the remote commit, repository, report, and every video link while signed out. Raw MP4 fragment seeking can depend on the viewer; the JSON indexes retain exact chapter times. The submission checklist tracks pending publication and receipt checks.
