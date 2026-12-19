# HuntAssist

HuntAssist is a local Java workbench that uses your vulnerability memory to find and test likely XSS inputs on scoped pages. In the normal workflow, give it one page URL: HuntAssist follows a bounded exact-origin crawl, finds supported GET and strictly filtered classic POST inputs—including controls rendered by exact-origin GET APIs—starts with harmless markers, infers the reflection context, applies relevant memory-backed techniques, and records browser evidence. Results become draft lessons that you can review and teach back to memory. The browser and conversational terminal use the same services.

Captured-traffic analysis, manual playbook checks, and local template review remain available as separate workflows. The active XSS prototype can compile a bounded set of parser-boundary recipes from cited memory. Java owns the executable grammar and proof function; the model cannot provide arbitrary payloads, browser actions, URLs, or headers. The architecture separates bug-type planning from execution so later modules can add other vulnerability families.

## Stage 1 deliverables

- [Complete GitHub-readable design report](docs/stage-1/README.md)
- [Submission-ready PDF](docs/stage-1/HuntAssist_Stage_1_Design_Report.pdf)
- [Editable DOCX](docs/stage-1/HuntAssist_Stage_1_Design_Report.docx)

![HuntAssist system context](docs/stage-1/assets/diagrams/01_system_context.png)

## Build and run

Install JDK 21 and Maven 3.9 or later. From the repository root:

```sh
mvn clean verify
java -jar target/huntassist.jar
```

With no arguments, HuntAssist opens a conversational terminal. Say something like `test https://authorized.example/search for XSS`, `show the last result`, `show payloads`, or `help`; no plan IDs or parameter commands are required. After a scan, `show payloads` reconstructs the exact run-specific canaries that produced browser execution witnesses from their saved trusted templates and markers. It does not label reflection-only checks as confirmed payloads.

For the graphical interface, run `java -jar target/huntassist.jar serve` and open [the local workbench](http://127.0.0.1:8765/). HuntAssist uses port 8765 so Burp Suite can keep its proxy on 8080. Use `serve --port PORT` for a different port. The default store is `./local-data`. Use `--store DIRECTORY` with either interface for another store. The GUI and standalone terminal cannot open the same store simultaneously, so close one before starting the other.

### Run a one-URL XSS scan

Install Google Chrome for browser execution, or set `HUNTASSIST_BROWSER` to an installed Chromium executable. Planning, memory management, and offline review work without a browser. Ollama is optional.

Start the synthetic, loopback-only lab in one terminal:

```sh
java -jar target/huntassist.jar lab serve --port 8787
```

Open [Harbor Desk](http://127.0.0.1:8787/practice/) for a complete fictional customer portal with reflected, DOM, POST, and stored XSS; invoice IDOR; mass assignment; CSRF; SQL injection; and virtual path traversal. The site includes two accounts, fixed comparison routes, and a reset button. See the [practice website guide](docs/practice-lab.md) for credentials and exercises. HuntAssist currently automates XSS; the other bug families are available for manual/Burp testing and future modules.

For an XSS-focused exercise, start the lab with `lab serve --port 8787 --focus-xss` and scan `http://127.0.0.1:8787/practice/xss`. The visible **FOCUSED XSS NAVIGATION** label identifies this mode: only shared navigation changes, while the same vulnerable/control handlers and all other routes remain available. It does not represent complete coverage of the full practice site, whose scan can remain incomplete under the crawler's bounds.

For everyday terminal use, start HuntAssist and talk to it:

```sh
java -jar target/huntassist.jar
```

For the first local demonstration only, import the synthetic memory and create its workspace once:

```sh
java -jar target/huntassist.jar --store local-data/xss-demo memory import samples/memory/xss.json
java -jar target/huntassist.jar --store local-data/xss-demo project create --name "Local XSS lab" --include 127.0.0.1
HUNTASSIST_OLLAMA_MODEL=qwen3:4b java -jar target/huntassist.jar --store local-data/xss-demo
```

Then talk to it:

```text
huntassist> Please test http://127.0.0.1:8787/auto for XSS
huntassist> show me the last result
huntassist> exit
```

If the page's host is not in any workspace, HuntAssist keeps the refused request. Say `add it to the scope` to create a dedicated workspace containing only that exact host and automatically resume the scan. It never infers a wildcard, and it reminds you that workspace scope does not replace the target program's authorization.

The `/auto` fixture contains a GET form; the scan discovers its input, checks marker reflections, infers parser contexts, and runs cited techniques from memory. For the full practice website, give it `http://127.0.0.1:8787/practice/`. Discovery attempts at most 24 exact-origin pages to depth three within a 90-second admission budget. Linked fragments and same-origin GET APIs are inspected. Duplicate inputs are merged, and a confirmed input stops consuming additional context attempts. Reflection alone does not prove XSS; an absent witness does not prove safety.

To remember the local model across GUI and terminal launches, put `ollama.model=qwen3:4b` in your store's `settings.properties`. `HUNTASSIST_OLLAMA_MODEL` overrides this preference; explicitly setting it empty disables model use. Ollama remains optional, and saved plans identify model use or the reason for fallback. Successful note-based plans are reused only while the executable memory and input context remain unchanged.

For the GUI, run `java -jar target/huntassist.jar --store local-data/xss-demo serve`, open the workspace, and choose **Test a page**. Paste `http://127.0.0.1:8787/auto` into **Quick XSS scan** and select **Scan this site for XSS**. The page returns immediately with saved `RUNNING` progress while one background worker performs the scan. Select the **Refresh scan progress** button to submit a GET form without an action fragment and fetch its current state; you may leave and reopen the page. A second scan is refused while one is active, and scope is checked before that busy check. The CLI scan remains synchronous. Parameter, context, plan, and run selection are automatic. Exact capture selection and manual plan controls remain under **Advanced testing controls** for cases where a tester needs them.

Browser failures identify the stage: automation runtime, browser launch, context creation, page creation, bounded operation, or resource closure. They do not retain the underlying exception text, which can contain target or session data. A browser error is incomplete execution, not evidence that an input is safe.

The [active testing guide](docs/testing-workflow.md) covers bounded crawling, GET and filtered POST inputs, API-rendered controls, user-assisted sign-in, capture selection, fragment inputs, memory selection, outcomes, learning, restrictions, and module extensions.

### Captured-traffic and manual-review walkthrough

Create a demo project and copy its displayed ID into `PROJECT_ID`. Use the endpoint ID for `/catalog` from `surface list` as `ENDPOINT_ID`.

```sh
java -jar target/huntassist.jar project create --name "Course demo" --include shop.example.test
java -jar target/huntassist.jar traffic import --project PROJECT_ID --profile guest samples/traffic/guest.xml
java -jar target/huntassist.jar traffic import --project PROJECT_ID --profile member samples/traffic/member.json
java -jar target/huntassist.jar traffic history --project PROJECT_ID
java -jar target/huntassist.jar surface list --project PROJECT_ID --format json
java -jar target/huntassist.jar surface evidence --project PROJECT_ID --endpoint ENDPOINT_ID
java -jar target/huntassist.jar compare --project PROJECT_ID --first guest --second member
java -jar target/huntassist.jar knowledge import --project PROJECT_ID samples/knowledge/defensive-xss.md
java -jar target/huntassist.jar knowledge search --project PROJECT_ID "output encoding"
java -jar target/huntassist.jar knowledge list --project PROJECT_ID --format json
java -jar target/huntassist.jar playbook draft-note --project PROJECT_ID --note NOTE_ID --module xss --applicability HTML_RESPONSE_OBSERVED
java -jar target/huntassist.jar playbook list --project PROJECT_ID --format json
java -jar target/huntassist.jar playbook approve --project PROJECT_ID --card CARD_ID
java -jar target/huntassist.jar playbook match --project PROJECT_ID --endpoint ENDPOINT_ID --module xss
java -jar target/huntassist.jar playbook result --project PROJECT_ID --endpoint ENDPOINT_ID --card CARD_ID --outcome POSSIBLE_FINDING --note "Needs manual confirmation"
java -jar target/huntassist.jar playbook lesson --project PROJECT_ID --result RESULT_ID --title "Refined check" --guidance "Reviewed reusable guidance" --expected "Record the context and reviewer decision"
java -jar target/huntassist.jar modules list
java -jar target/huntassist.jar analyze --project PROJECT_ID --endpoint ENDPOINT_ID --module xss
java -jar target/huntassist.jar plan generate --project PROJECT_ID --endpoint ENDPOINT_ID
java -jar target/huntassist.jar ask --project PROJECT_ID --endpoint ENDPOINT_ID "How should I review output encoding?"
java -jar target/huntassist.jar coverage record --project PROJECT_ID --endpoint ENDPOINT_ID --state IN_REVIEW
java -jar target/huntassist.jar plan history --project PROJECT_ID
```

`--format json` emits a versioned result envelope. Progress and diagnostics go to stderr. Exit codes are `0` success, `2` invalid input, `3` missing resource, `4` refusal, `5` unavailable dependency, `6` store or port in use, `7` controlled failure, `10` unexpected failure, and `130` interruption. A valid `NOT_APPLICABLE` review is a successful result. A missing or invalid model response produces a labeled deterministic fallback.

### Keep and teach your bug-type memory

Open **Bug-type memory** from the workspace list or sidebar. Each category has its own `MEMORY.md`, structured state, original source snapshots, and revision history under the selected store's `memory/` directory. The library is shared across projects in that store. XSS, IDOR, and other categories remain separate.

The bundled `samples/memory/xss.json` contains five synthetic sources and six methods, including textarea RCDATA boundary handling and verification of stored content on a subsequent GET. Imported methodology remains reviewable and separate from execution evidence.

- Original imported text, including code blocks, is preserved alongside source links and content fingerprints. Structured methods explain applicability, prerequisites, steps, observations, and limitations.
- Use **Teach a lesson** to add a technique or correction. Accept a draft to make it available in context retrieval. Retire an accepted lesson when it becomes outdated, then teach its replacement.
- Nonempty final playbook observations and completed active probe observations produce draft lessons. Pending deliveries are retried at startup and while the server runs. A saved observation never becomes accepted guidance automatically.
- Endpoint reviews include the matching category's reference methods and accepted lessons. Generated review plans save that reference snapshot for traceability.
- Optional local-model interpretation can turn original notes into additional structured methods, with explicit source coverage and incomplete-run reporting.

```sh
java -jar target/huntassist.jar memory list
java -jar target/huntassist.jar memory show --type xss
java -jar target/huntassist.jar memory context --type idor "nested object ownership"
java -jar target/huntassist.jar memory teach --type xss --title "A new observation" --text "Context, technique, observed result, and limitations"
java -jar target/huntassist.jar memory approve --type xss --lesson LESSON_ID
java -jar target/huntassist.jar memory retire --type xss --lesson LESSON_ID
java -jar target/huntassist.jar memory import samples/memory/xss.json
```

Read the [memory library guide](docs/memory-library.md) for storage, importing, model interpretation, and coverage limits. Personal Notion imports belong in `local-data/` and are excluded from Git. This is persistent retrieval memory; it does not retrain the model. `test modules` lists active testing modules; `modules list` lists the older defensive review modules. A knowledge category alone does not install an executable tester.

### Use project notes as an approved test playbook

Open **Remediation notes** and import a Markdown, HTML, or text export from Notion. Then open **Test playbook**:

1. Choose the latest note version, vulnerability module, and an applicability rule. HuntAssist creates one draft card per indexed prose section.
2. Review each card and approve only the knowledge you want active. Imported text and draft lessons never become active automatically.
3. Choose a captured endpoint. HuntAssist matches approved cards to facts already present in the scoped capture, such as an HTML response or a missing defensive header.
4. The authorized tester follows the manual guidance and records an outcome. HuntAssist does not send the note content or payloads to the site.
5. Draft a reusable lesson from the outcome. It becomes a new immutable card revision, and only replaces the previous revision after explicit approval.

These project-specific cards coexist with the bug-type library. The older note index extracts prose sections and omits fenced code; use memory bundles for complete original source retention. A manually drafted playbook lesson refines a card; the automatic memory draft preserves the tester observation for review and possible reuse across projects. Neither treats an observation as a confirmed vulnerability. Use `playbook --help` to see the equivalent terminal commands.

### Review the template for a page

Open the workspace’s **Source review** tab and upload the Thymeleaf template your application uses to render the page. The check accepts one UTF-8 `.html` or `.htm` file up to 512 KiB. You can try the [synthetic announcement template](samples/source-review/announcement.html) before using your own code.

Run the same check from the terminal with your workspace ID.

```sh
java -jar target/huntassist.jar source review --project PROJECT_ID samples/source-review/announcement.html
java -jar target/huntassist.jar source review --project PROJECT_ID samples/source-review/announcement.html --format json
```

The check flags dynamic `th:utext` and `data-th-utext` attributes and unescaped `[(...)]` expressions. Each finding includes a source line, column, and suggested fix. Follow the value back to its source to determine whether users can influence it or whether it is intentionally sanitized HTML. An empty report means these checks found no matching patterns in that file.

The review is deterministic. HuntAssist reads the file locally, discards its contents after analysis, and keeps them out of the model and database.

### Enable the local model

The deterministic workflows run without model setup. For model-backed planning or review, install [Ollama](https://ollama.com/download) and configure a compatible local model. The application connects only to `127.0.0.1:11434`. Active XSS planning supplies at most four relevant, bounded memory references, but not the target URL, session values, or captured responses. Exact-context requests give the model a JSON Schema narrowed to that parser boundary, compatible proof carriers and syntax forms, the selected input location, and the reference IDs actually supplied. Java still rejects every incompatible or contradictory record, renders the fixed proof call, fingerprints the canonical recipe, and recompiles it before every run. Note text and model text are never used as executable payloads.

Planner status is explicit. `MODEL_COMPILED` means all returned records used by the plan passed validation. `MODEL_PARTIAL` means usable recipes were retained while unsupported or invalid records were reported. Disabled, unavailable, or invalid model output produces an explicitly labeled Java-built fallback plan. Stored/multi-step, interaction-dependent, and otherwise unsupported notes remain visible as limitations rather than being silently executed.

The older endpoint ranker sends action codes and boolean observations and can reorder eligible recommendations. The separate **Interpret original notes** operation sends original note chunks to that local model and validates the structured result and its source references. A model suitable for short ranking tasks may be too weak for accurate long-note interpretation; inspect its output.

```sh
# Terminal 1
OLLAMA_HOST=127.0.0.1:11434 OLLAMA_NO_CLOUD=1 ollama serve

# Terminal 2
ollama pull qwen3:4b
HUNTASSIST_OLLAMA_MODEL=qwen3:4b java -jar target/huntassist.jar serve
```

`.env.example` lists the optional settings. If you use a shell environment file, copy it to `.env` and export its values before launching. HuntAssist requires no model API key.

## Implementation and testing

Final `a141bbe` standard verification passed 165 tests with 26 browser-gated skips and no failures or errors on 16 November at 02:32:28 Toronto. A separate real-Chrome check confirmed that each of two successive fragment-free refresh clicks fetched a new GET response; the old fragment-bearing action fetched neither. No new video was recorded. The full browser suite was not rerun after this template-only correction.

The browser-enabled verification of backend implementation commit `5ddfdfe` passed **191 tests across 38 suites**, with zero failures, errors, or skips, on 16 November 2026 at 01:58:53 Toronto time. The verification summary records the exact command and source/sample/JAR hashes. The intermediate `b40a0ec` standard build passed **165 tests with 26 browser-gated skips**, zero failures and errors, at 02:10:03 Toronto. Only the refresh HTML control and its MVC assertion changed after the full browser run; the Java backend and sample memory are identical. The browser suite was not rerun after that control-only correction, and skipped tests are not counted as passes. Earlier 182-test and intermediate 188-test runs remain historical evidence.

- [Stage 2 implementation report](docs/stage-2/stage2-report.pdf) and [editable report source](docs/stage-2/report.md)
- [Stage 2 submission checklist](docs/stage-2/submission-checklist.md) and [per-suite verification summary](docs/stage-2/verification-summary.json)
- [Demonstration recording and reproduction guide](docs/stage-2/demo-recording-plan.md)
- [AI usage record worksheet](docs/stage-2/ai-usage-record.md)
- [Browser demonstration](docs/stage-2/browser-demo.mp4) and [CLI demonstration](docs/stage-2/cli-demo.mp4)
- [Supplemental GUI demonstration](docs/stage-2/supplemental-gui-demo.mp4) and [chapter/provenance index](docs/stage-2/supplemental-gui-index.json)
- [Conversational CLI demonstration](docs/stage-2/supplemental-cli-demo.mp4) and [chapter index](docs/stage-2/supplemental-cli-index.json)
- [Real local-model planning demonstration](docs/stage-2/model-cli-demo.mp4) and [chapter/outcome index](docs/stage-2/model-cli-index.json)

The supplemental recordings use synthetic loopback fixtures. D01/D02 demonstrate the explicit Java fallback. The D03 capture on `b40a0ec` retains an actual `qwen3:4b` proposal with `MODEL_PARTIAL` and completes a browser run with a unique execution witness from that cited `MODEL_COMPILED` probe; Java rejects duplicate or unsupported records. The replacement 285.33-second video and index are included; the original incomplete run remains in the published history. The broad GUI scan is shown at saved `RUNNING` progress; its complete coverage is not claimed. Authentication footage covers a one-run synthetic bearer header, not private interactive sign-in. The report and indexes state these limits and disclose idle-time editing.
- [Stage 3 behavior and verification notes](docs/stage-3/README.md)
- [Stage 3 testing and validation report](docs/stage-3/stage3-report.pdf) and [editable source](docs/stage-3/final-report.md)
- [Course KUMA runner, profile, and Docker setup](evaluation/course-demo/README-HUNTASSIST.md)
- [Active XSS workflow verification](docs/stage-3/active-xss-verification.md)
- [KUMA evaluation instructions](evaluation/)
- [Synthetic walkthrough fixtures](samples/)

## Rebuild the implementation report

The report source is `docs/stage-2/report.md`. Its PDF renderer has a separate small Python environment:

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r scripts/requirements-report.txt
.venv/bin/python scripts/render_stage2_report.py
```

Add `--final` to reject unresolved demonstration placeholders. The generated file is `docs/stage-2/stage2-report.pdf`.

## Security and repository hygiene

Use captures, source code, and test targets you are authorized to assess. The offline traffic importer stores scoped route metadata, statuses, normalized media types, selected header-presence flags, and source indexes; it discards bodies and credential values. Playbook cards remain `MANUAL_ONLY`. Active requests occur only after an explicit **Scan this site for XSS**, conversational test request, or advanced `test run` action.

Automatic discovery attempts at most 24 pages to depth three and admits no new page after 90 seconds; an in-flight page retains its per-page bound. It prioritizes pages within the starting directory and never crawls external origins. Exact-origin GET APIs may render SPA inputs. Frames, popups, sockets, service workers, third-party dependencies, and unapproved page-initiated writes remain blocked. CSP stays enabled.

At most three eligible classic URL-encoded POST forms are tested per scan, with one context and two active probes per form. Search forms use immediate-response evidence. Simple single-textarea comment/message forms use a separate, payload-free GET of the original form page; a 302/303 is accepted only when it returns there. Immediate POST execution never counts as stored XSS. Canary entries may persist until removed. AJAX, authentication, uploads, payments, profile changes, detail-page readbacks, and arbitrary multi-step workflows are excluded. Exact URLs and bounded evidence are saved, but form bodies and live tokens are not.

Optional Cookie and Authorization headers exist only for the run. Alternatively, user-assisted sign-in opens a private browser so you can complete login, MFA, or SSO yourself; HuntAssist retains only in-scope cookies and site storage in memory for the same workspace. It does not collect passwords or form-field values, and captured browser state is not written to the database. Recognized session values are removed from saved excerpts on a best-effort basis. Keep captures, private notes, credentials, and local database files outside source control. The fixtures in `samples/` are synthetic.

Scope rules accept exact hosts and `*.domain` rules. Wildcards cover subdomains, and exclusions take precedence. The imported observations and XSS mitigation checks support a defensive review. A missing header or a difference between profiles is an observation to interpret in context.

