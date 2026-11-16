# Memory-based XSS testing

HuntAssist can automatically discover and test likely XSS inputs from one scoped start URL. `XssAutoScanService` attempts a bounded exact-origin crawl, collects supported GET inputs and strictly filtered classic POST forms, sends harmless markers, classifies reflected parser contexts, and delegates promising inputs to `TestingService`. Exact-origin GET XHR/fetch calls may reveal controls rendered by an SPA. The normal service then reads current XSS methods, original note excerpts, and accepted lessons; a local model can express relevant techniques as constrained recipes. Java validates and renders those recipes, saves reviewable plans and runs, and records what an isolated browser observes. The GUI and conversational CLI call the same orchestration service.

This prototype supports GET parameters, linked DOM fragments, classic search POST responses, and simple stored-content forms with a later GET readback. It does not execute arbitrary Notion payloads or model-generated code. The finite recipe grammar and saved preview make coverage explicit. The store's `settings.properties` can retain `ollama.model=qwen3:4b`; an explicit `HUNTASSIST_OLLAMA_MODEL` overrides it for both interfaces.

## Choose the workflow

| Workflow | Inputs and behavior | Makes target requests? |
| --- | --- | --- |
| Traffic imports / `traffic import` | Retains scoped, normalized metadata from Burp XML or HAR | No |
| Defensive review / `analyze`, `plan generate`, `ask` | Interprets captured observations and reference knowledge | No |
| Test playbook / `playbook` | Matches approved manual guidance and records the tester's outcome | No |
| Source review / `source review` | Checks one local Thymeleaf template for supported unescaped output patterns | No |
| Quick XSS scan / conversational `chat` | Crawls a bounded exact-origin page set, discovers supported GET/API-rendered and filtered POST inputs, checks harmless markers, then applies memory-backed tests to reflections | Yes |
| Test a page / `test plan` | Reads memory and saves concrete, cited probes | No |
| Run these tests / `test run` | Opens an isolated browser for a baseline and each saved probe | Yes |

`test modules` lists active testing modules. `modules list` lists defensive review modules. XSS is the initial active module; a memory category such as IDOR can exist before its execution module is implemented.

## Prerequisites

- Build with JDK 21 and Maven using `mvn clean verify`.
- Install Google Chrome, or set `HUNTASSIST_BROWSER` to an installed Chromium executable. For example, `HUNTASSIST_BROWSER='/path/to/chromium' java -jar target/huntassist.jar serve` selects an explicit browser. HuntAssist does not install a browser during a run.
- Use a workspace whose included hosts cover the intended target. Exact hosts and `*.example.test` subdomain rules are supported; exclusions win. The apex domain needs its own exact rule.
- Import an XSS memory bundle with current source-backed methods, or approve a relevant lesson. The synthetic bundle at `samples/memory/xss.json` supports the demonstration below.

The model is optional. No target requests are made during memory import, capture selection, or planning. A local model request may occur during planning if configured.

Use a separate store such as `--store local-data/xss-demo` for the demonstration. A running GUI owns its store; stop it before issuing standalone commands against that same directory. `lab serve` has no database store and can run alongside either interface.

## GUI walkthrough with the local vulnerable app

Start the synthetic lab in one terminal:

```sh
java -jar target/huntassist.jar lab serve --port 8787
```

It listens only on `127.0.0.1` and contains deliberately vulnerable synthetic pages. Open its [fixture index](http://127.0.0.1:8787/) to see the examples. Stop it with Ctrl+C when finished.

Start the workbench in another terminal:

```sh
java -jar target/huntassist.jar --store local-data/xss-demo serve
```

1. Open [HuntAssist](http://127.0.0.1:8765/), open **Vulnerability memory**, and import `samples/memory/xss.json` using **Import memory bundle**.
2. Create a workspace named **Local XSS lab**, with `127.0.0.1` as an included host. Scope rules contain hosts, without a scheme or port.
3. Open that workspace's **Test a page** view. In **Quick XSS scan**, paste `http://127.0.0.1:8787/auto` and select **Scan this site for XSS**. Do not supply a parameter or context.
4. HuntAssist starts at that page, follows safe queryless links on the exact origin within its crawl limits, discovers the GET form and `q` input, replaces the input with a harmless marker, and records the reflection. It then classifies the response as HTML text, prepares relevant tests from memory, and executes their constrained browser witnesses.
5. Inspect the aggregate counts and each input attempt. Follow **Open its browser evidence** for response/DOM excerpts, request containment diagnostics, the unique execution witness, and the draft lesson.
6. Use **Automatic scan history** to reopen the aggregate result. Run history and saved plans retain the underlying detailed evidence.

The manual capture, parameter, context, plan, and run controls remain under **Advanced testing controls**. Use them when you need to select an exact request or deliberately override automatic discovery.

The **Captured endpoint** field is an optional association to existing metadata. It does not fill in a replayable request: the older inventory has discarded query values, session headers, and other request details. Supply the complete URL or select one from a fresh capture.

## Select an exact request from Burp or HAR

In **Test a page**, expand **Choose a request from Burp XML or HAR**, upload a fresh export, and select **Read request choices**. Choose an offered query parameter and select **Use this request**. Inspect the URL before preparing the plan.

The equivalent CLI operation is:

```sh
java -jar target/huntassist.jar --store local-data/xss-demo test requests --project PROJECT_ID /path/to/capture.xml --format json
```

This operation reads the file locally, returns up to 200 scoped GET choices, and reports unsupported, invalid, out-of-scope, and omitted entries. It accepts captures up to 16 MiB. It does not persist the uploaded body or session headers for execution. The URL shown may contain sensitive query values; inspect it before saving a plan or sharing terminal output.

In this advanced exact-request workflow, query tests require the selected decoded parameter name to occur exactly once in the URL. Duplicate parameter names are not offered as unambiguous choices. Other query parameters remain in the request. Use a new plan for each input you want to test. The quick scan can discover and test bounded inputs automatically; its crawl is intentionally capped rather than exhaustive.

## Conversational CLI walkthrough

With the lab running and the GUI stopped, start one conversational process. If you use the default `local-data` store, `java -jar target/huntassist.jar` is enough. The separate demo store uses an explicit name here:

```sh
HUNTASSIST_OLLAMA_MODEL=qwen3:4b java -jar target/huntassist.jar --store local-data/xss-demo chat
```

Then type ordinary requests:

```text
huntassist> Please test http://127.0.0.1:8787/auto for XSS
huntassist> show me the last result
huntassist> show payloads
huntassist> list workspaces
huntassist> exit
```

If there is one workspace, the chat selects it. With several workspaces, it selects the unique workspace whose scope covers the URL or asks you to say `use workspace NAME`. If no workspace covers a requested page, the chat retains that refused request; the explicit follow-up `add it to the scope` creates a dedicated exact-host workspace and resumes the scan. It never creates a wildcard from that phrase, and it does nothing when there is no pending page. Workspace scope is not proof of authorization, so the program's actual rules still apply. After a scan, `show payloads` prints only the run-specific payload values linked to saved browser execution witnesses, along with their plan and run IDs. For POST forms this is the exact tested field value; HuntAssist intentionally does not retain the complete form body, hidden live tokens, or ephemeral session values. The chat never turns text into shell commands or arbitrary code. The explicit request to test a URL starts the bounded active scan; unsupported or ambiguous language does nothing and asks for clarification.

For a page that needs your existing browser session, put only its Cookie and/or Authorization value in a private JSON file, then tell the conversation where it is. The value is used for scans in this conversation and is not printed or saved:

```text
huntassist> use session file /private/path/session.json
huntassist> Please test https://authorized.example/account for XSS
huntassist> clear session
```

You can also ask `sign in at https://authorized.example/login`. HuntAssist opens a visible private browser; complete the site's login, MFA, or SSO yourself, then close every sign-in window. It captures only in-scope cookies and site storage, keeps them in memory for the selected workspace, and reuses them automatically for later scans in that conversation. HuntAssist does not read or retain your password or other sign-in form values.

## Advanced command walkthrough

With the lab running and the GUI stopped, create the demo store and workspace. Replace `PROJECT_ID` with the UUID returned by `project create`:

```sh
java -jar target/huntassist.jar --store local-data/xss-demo memory import samples/memory/xss.json
java -jar target/huntassist.jar --store local-data/xss-demo project create --name "Local XSS lab" --include 127.0.0.1
java -jar target/huntassist.jar --store local-data/xss-demo test modules
java -jar target/huntassist.jar --store local-data/xss-demo test plan --project PROJECT_ID --url 'http://127.0.0.1:8787/reflect?q=hello' --parameter q --context HTML_TEXT
```

Replace `PLAN_ID` with the returned plan ID. Review it, run it, then replace `RUN_ID` with the result's run ID:

```sh
java -jar target/huntassist.jar --store local-data/xss-demo test show --project PROJECT_ID --plan PLAN_ID
java -jar target/huntassist.jar --store local-data/xss-demo test run --project PROJECT_ID --plan PLAN_ID
java -jar target/huntassist.jar --store local-data/xss-demo test result --project PROJECT_ID --run RUN_ID --format json
java -jar target/huntassist.jar --store local-data/xss-demo test plans --project PROJECT_ID
java -jar target/huntassist.jar --store local-data/xss-demo test history --project PROJECT_ID --format json
```

`--format json` returns the same versioned result envelope used by the other commands. Status messages go to stderr. A command exit code of zero means the operation returned a result; inspect the run status and each probe outcome to determine what completed and what was observed.

To test the lab's DOM fragment sink, leave the parameter empty and replace the whole fragment:

```sh
java -jar target/huntassist.jar --store local-data/xss-demo test plan --project PROJECT_ID --url 'http://127.0.0.1:8787/dom#hello' --location FRAGMENT --context DOM_HTML
```

The default input location is `QUERY`. Exact context options are `AUTO`, `HTML_TEXT`, the three `HTML_ATTRIBUTE_*` quote forms, `HTML_COMMENT`, `SELECT_OPTION`, `RCDATA_TEXTAREA`, `RCDATA_TITLE`, `RAWTEXT_STYLE`, `SCRIPT_DATA`, `JS_STRING_SINGLE`, `JS_STRING_DOUBLE`, `JS_TEMPLATE`, and `DOM_HTML`. In the manual `test plan` command, `AUTO` prepares supported hypotheses from memory without visiting the page. The one-click scanner instead visits the page with a harmless marker and passes its inferred exact context into planning. Fragment recipes are limited to `DOM_HTML` because the current fragment fixture writes the decoded fragment into an HTML DOM sink.

Useful synthetic comparisons:

| Lab URL | Input / context | Intended observation |
| --- | --- | --- |
| `/reflect?q=hello` | `q` / `HTML_TEXT` | Execution witness in reflected HTML |
| `/escaped?q=hello` | `q` / `HTML_TEXT` | Reflection without execution |
| `/attribute?q=hello` | `q` / `HTML_ATTRIBUTE_DOUBLE` | Double-quoted attribute boundary can execute |
| `/select?q=hello` | `q` / `SELECT_OPTION` | A cited `CLOSE_SELECT` recipe can leave option/select text and execute |
| `/textarea?q=hello` | `q` / `RCDATA_TEXTAREA` | A textarea boundary recipe can execute after leaving RCDATA |
| `/comment?q=hello` | `q` / `HTML_COMMENT` | A comment boundary recipe can return to HTML parsing |
| `/style?q=hello` | `q` / `RAWTEXT_STYLE` | A style boundary recipe can return to HTML parsing |
| `/script-data?q=hello` | `q` / `SCRIPT_DATA` | A script-data boundary recipe can return to HTML parsing |
| `/script?q=hello` | `q` / `JS_STRING_SINGLE` | Single-quoted script-string recipe can execute |
| `/script-double?q=hello` | `q` / `JS_STRING_DOUBLE` | Double-quoted script-string recipe can execute |
| `/template?q=hello` | `q` / `JS_TEMPLATE` | Template expression recipe can execute |
| `/dom#hello` | whole fragment / `DOM_HTML` | Event carrier executes through `innerHTML` |
| `/csp?q=hello` | `q` / `HTML_TEXT` | Reflection with CSP preventing inline execution |
| `/no-reflection?q=hello` | `q` / `HTML_TEXT` | No reflected marker or execution witness |
| `/redirect?q=hello` | `q` / `HTML_TEXT` | Redirect is blocked; the destination is not followed |

These are fixture expectations, not guarantees for arbitrary pages. Inspect the saved diagnostics and baseline alongside each result.

## What memory contributes

The planner reads current structured XSS methods, bounded excerpts from their original source pages, and approved lessons. It skips methods whose source fingerprints no longer match the current source version. Plans record the memory revision, cited method/lesson IDs, and source fingerprints. The target URL, captured response, and session headers are not sent to the planning model.

The model may return only enum-valued recipe data. Java owns the executable grammar:

| Recipe dimension | Supported values |
| --- | --- |
| Parser context | HTML text, select/option, textarea, title, style, script data, comment, quoted/unquoted attributes, JavaScript single/double/template strings, DOM HTML |
| Boundary | Direct HTML, close the relevant parser element/comment, break the selected attribute/string delimiter, or enter a template expression |
| Proof carrier | Script element, image error event, SVG load event, open-details toggle event, or direct proof expression in JavaScript |
| Syntax | Standard, slash-, tab-, or newline-separated attributes, and compatible mixed-case tag forms |
| Encoding | Standard or one pre-encoding pass for a suspected double URL-decoding path |
| Location | Query or DOM HTML fragment, with compatibility checks |

Every recipe must cite one to eight references already supplied from the current memory snapshot. The model prompt includes at most four relevance-ranked references and is capped as a complete serialized object, including titles and JSON overhead. Methods and accepted lessons are interleaved so one kind cannot silently starve the other. Duplicate identifiers across kinds are refused.

For an exact requested context, Ollama receives a JSON Schema narrowed to the matching target context, boundary, location, compatible carrier/syntax values, standard encoding, and only the supplied reference IDs. Double URL encoding remains part of the trusted compiler grammar but is not model-selectable until the planner has an explicit transformation-evidence input. Unknown fields—including raw payload, JavaScript, URL, header, and browser-action fields—are rejected. Java also rejects incompatible parser/boundary/carrier combinations, duplicate executable recipes, wrong locations, unavailable references, and a reference simultaneously labeled executable and unsupported. A model can label a cited technique `STORED_MULTI_STEP`, `INTERACTION_REQUIRED`, `UNSUPPORTED_CONTEXT`, `OUT_OF_SCOPE`, or `INSUFFICIENT_EVIDENCE`; the plan shows that limitation instead of pretending to execute it.

Java renders exactly one fixed `window.__huntassistProof('{{NONCE}}')` call into each accepted recipe. It saves the exact preview, a canonical data specification, and its SHA-256 fingerprint. Immediately before a browser run, the executor independently fingerprints and recompiles the canonical specification, checks its context, location, and memory references against the saved plan, and requires an exact byte-for-byte preview match. Legacy or tampered raw templates are refused before any browser request.

Every run also starts with a harmless unique-marker baseline. Each probe receives a fresh nonce. The proof binding records only that the current nonce executed in the main page; it does not collect page data or call an external server. Response and DOM reflection are recorded separately from execution.

Planner status is explicit: `MODEL_COMPILED` means all used model records were valid, and `MODEL_PARTIAL` means at least one unsupported or rejected record was reported while valid recipes remained. `MEMORY_RULES_MODEL_DISABLED`, `MEMORY_RULES_MODEL_UNAVAILABLE`, and `MEMORY_RULES_MODEL_INVALID` use a limited Java-built, memory-matched fallback set. Review the selected plan in every case. Valid structure does not establish that the model chose every useful technique.

## Evidence and limits

| Probe outcome | Meaning |
| --- | --- |
| `EXECUTION_OBSERVED` | The current nonce reached the proof binding in the main page |
| `REFLECTION_ONLY` | The nonce appeared in inspected response or DOM text, without a witness |
| `NO_SIGNAL` | Neither a witness nor reflection was observed within this check |
| `BLOCKED` | Containment blocked a request/browser action, or the page denied access with HTTP 401/403; inspect diagnostics |
| `ERROR` | Browser execution or inspection could not complete |

An execution witness confirms that particular canary in that browser context. Reflection alone is not XSS. No witness does not establish that the page is safe. `BLOCKED` can coexist with reflection, and a witnessed execution can coexist with blocked resource requests, so inspect all fields.

Run status is separate: `COMPLETED`, `INCOMPLETE`, or `INTERRUPTED`; a running operation is `RUNNING`. A completed run means the selected probes were processed, not that the target passed a security assessment. The service saves outcomes progressively, and startup marks unfinished prior runs interrupted. Failed browser execution can stop the remaining probes.

Blocked probe outcomes and main-page HTTP errors mark the run incomplete. An unexpected execution witness during the plain-marker baseline stops the run before interpreting further probes.

The initial boundaries are deliberate and visible:

- One URL starts a sequential crawl of at most 24 pages to depth three, with a 90-second admission budget. Pages within the starting directory are prioritized. Only safe queryless exact-origin links enter the crawl queue; linked query and fragment inputs are collected separately. Other origins are not crawled.
- Each page contributes at most eight candidates; the crawl retains at most 64 after merging duplicates with the same mutated input. At most 24 active context attempts run, and each input stops after a confirmed witness. Repeated parameter names, sensitive controls, cross-origin targets, and state-changing-looking links are excluded. Reaching a limit marks coverage incomplete.
- Discovery may allow exact-origin GET XHR/fetch calls so SPA code can render additional forms and links. Non-GET, cross-origin, or state-changing-looking API requests remain blocked. Slow rendering, blocked third-party scripts, long polling, and controls that require interaction can still be missed.
- At most three eligible classic URL-encoded POST forms are submitted. Shared discovery/execution rules allow single-input search forms and simple single-textarea message/comment/review content forms. Password, file, authentication, contact, profile, checkout, upload, and ambiguous forms are excluded.
- Each form receives one marker inspection and at most one promoted context. A saved plan has at most two active probes plus its own baseline: at most four submissions including the initial inspection. Each submission reloads and revalidates the form, preserves eligible hidden tokens, mutates one field, and requires an exact-origin action. Content entries may persist until the tester removes them.
- Search-form evidence covers the immediate response. Stored-form evidence requires a separate GET of the original form page without the payload. The POST body is replaced by an inert document; a 302/303 is accepted only when it points back to that pre-existing source request. Payload-bearing redirects, new detail-page destinations, and redirect chains are refused. Immediate POST execution does not establish storage. AJAX and arbitrary multi-step workflows remain unsupported. Form bodies and live tokens are not saved.
- Every discovery page and baseline/probe uses a contained browser context initialized from the current ephemeral session. Scope is checked before execution and for routed requests. Other in-scope subdomains are still different origins for crawling and probing.
- Redirects are blocked except the explicitly validated stored-form readback described above. Frames, popups, WebSockets, downloads, service workers, other writes, and third-party dependencies remain blocked. Pages depending on those features may render incompletely.
- CSP and normal HTTPS validation remain enabled. The runner does not bypass CSP or certificate errors. Login/error pages, script errors, missing assets, and CSP can explain an absent witness.
- Each GET/fragment browser probe permits at most 32 routed request attempts; a classic-form probe permits at most 48 because it first reloads the source page. The plan's upper allowance uses the matching per-probe cap. Displayed attempt counts also include blocked attempts; they are not a count of successful network requests.
- Navigation and observation use time budgets, with a 650 ms observation window after DOM readiness. Browser startup is separate. Delayed execution and interaction-dependent bugs can remain unobserved.
- Response/DOM evidence retains up to 16 parser-aware reflection fragments within 64 KiB per field. It prioritizes specific script/raw-text contexts so an early encoded input does not hide a later sink. Normalized DOM attribute quotes do not create extra source-context attempts; newly introduced DOM context families remain eligible. Response inspection is skipped when declared size is absent or exceeds 512 KiB; DOM source transfer is likewise bounded. This does not limit browser network download size.

The workspace's free-text restrictions appear in the plan for the tester to check. They are not an automatically compiled policy engine. Scope matching does not establish authorization; use the target program's actual permissions and constraints.

## Sessions and private evidence

For a page that needs a session, the GUI's quick scan and advanced run forms accept Cookie and Authorization headers in a collapsed optional section. The values are passed through discovery, harmless inspection, and active tests for that operation. The advanced CLI accepts a private JSON file with those same header names:

```sh
umask 077
cat > /tmp/huntassist-lab-session.json <<'JSON'
{"Authorization":"Bearer synthetic-lab-session"}
JSON

java -jar target/huntassist.jar --store local-data/xss-demo test plan --project PROJECT_ID --url 'http://127.0.0.1:8787/authenticated?q=hello' --parameter q --context HTML_TEXT
# Replace PLAN_ID with this newly returned plan ID.
java -jar target/huntassist.jar --store local-data/xss-demo test run --project PROJECT_ID --plan PLAN_ID --headers-file /tmp/huntassist-lab-session.json
rm /tmp/huntassist-lab-session.json
```

This token is synthetic and works only with the local fixture. For real sessions, protect the file and remove it when no longer needed; keep it outside Git. The CLI reads at most 32 KiB of JSON and accepts only unique Cookie/Authorization string fields. Each header value is limited to 4,096 characters, without control characters.

The supplied headers exist for the run and are not stored in the plan or reusable session configuration. The GUI does not prefill them, and the CLI does not print them. Exact supplied values, recognizable cookie/token values, and common HTML/URL-encoded echoes are removed from saved excerpts. This redaction is not a guarantee against arbitrary transformations, truncated secrets, or unrelated sensitive response content.

For multi-step login, MFA, or SSO, use **Sign in with a private browser** in the GUI or say `sign in at URL` in the conversational CLI. You enter credentials directly into the target site and close every sign-in window when finished. HuntAssist does not inspect or save password/form-field values. It filters the resulting browser state to in-scope cookies and site storage, binds it to the same workspace, and applies it automatically to later discovery and tests. GUI state lives only in a bounded in-memory registry for at most 30 minutes; chat state lives only for that chat process. **Clear captured session** or `clear session` removes it. Closing HuntAssist also discards it; it is never written to the HuntAssist database.

Exact target and mutated request URLs, evidence excerpts, and memory references are retained in the local store. Keep credentials and sensitive tokens out of query/fragment values before planning. Excerpts are escaped when displayed in the workbench and are never rendered as live target HTML.

## Review and refine the memory

After a run records a non-baseline probe, the service proposes a draft lesson with the run/plan IDs, context, memory revision, and outcome statuses. Detailed evidence remains in the run. The draft is reviewable rather than automatically trusted. If delivery fails, the persisted run supports retry at startup and every 30 seconds while the application is running.

Use the memory page to accept, reject, or retire a lesson. To write a more useful generalization, teach a new lesson that explains the applicability, observed technique, evidence, and limitations, then review it:

```sh
java -jar target/huntassist.jar --store local-data/xss-demo memory show --type xss --format json
java -jar target/huntassist.jar --store local-data/xss-demo memory teach --type xss --title "Reviewed context observation" --text "Record the exact rendering context, observed result, evidence reference, and limits." --result RUN_ID
java -jar target/huntassist.jar --store local-data/xss-demo memory approve --type xss --lesson LESSON_ID
java -jar target/huntassist.jar --store local-data/xss-demo memory reject --type xss --lesson OTHER_DRAFT_ID
java -jar target/huntassist.jar --store local-data/xss-demo memory retire --type xss --lesson OUTDATED_LESSON_ID
```

Draft, rejected, and retired lessons do not influence active test selection. Accepting or retiring a lesson, changing methods, or updating source versions changes the executable knowledge fingerprint; recreate saved plans before running them against the changed knowledge. Merely adding an unapproved draft does not invalidate a plan. Repeated runs can therefore compare observations while the approved knowledge is unchanged.

This is versioned knowledge and retrieval, not model retraining. The application does not continuously synchronize Notion. Import updated source bundles deliberately and review their coverage; see the [memory guide](memory-library.md).

## Extending the architecture

```mermaid
flowchart LR
    UI[One-field GUI and conversational CLI] --> Auto[XssAutoScanService]
    Auto --> Discovery[BrowserPageInspector]
    Discovery --> Context[XssContextClassifier]
    Auto --> Service[TestingService]
    Advanced[Advanced exact controls] --> Service
    Service --> Module[TestingModule]
    Module --> Memory[Bug-type memory]
    Service --> Executor[TestingExecutor]
    Executor --> Browser[XssProbeExecutor and BrowserProbeExecutor]
    Service --> Store[Saved plans and run evidence]
    Store --> Draft[Draft memory lesson]
    Draft --> Review[Tester review]
    Review --> Memory
```

`BrowserPageInspector` owns single-page discovery; `ClassicFormPolicy` shares form eligibility with execution. `XssAutoScanService` owns the bounded crawl, deduplication, context budgets, and aggregate progress. `InteractiveLoginService` captures user-controlled sign-in state. `XssContextClassifier` analyzes inert evidence. `XssTestingModule` retrieves memory and compiles optional model proposals, caching only successful proposals for unchanged executable knowledge/context/workflow. `XssRecipeCompiler` validates and renders the finite grammar. `XssProbeExecutor` verifies saved recipes and delegates GET, fragment, and classic-form observation to `BrowserProbeExecutor`. `TestingService` owns scope, persistence, memory integrity, and lesson delivery. GUI and CLI share this pipeline.

A future module such as IDOR supplies a matching planner and executor ID, its own constrained test definitions, suitable evidence interpretation, and verification fixtures. It can reuse the existing workspace, history, provenance, ephemeral sign-in, and lesson lifecycle. Importing IDOR notes alone does not provide identity switching or comparison semantics. Workflows needing multiple identities, arbitrary request bodies, or stateful sequences still need explicit input and policy extensions; they should not be hidden inside the narrowly bounded XSS executor.

## Reproduce the automated checks

```sh
mvn -Dhuntassist.browser.tests=true verify
```

The browser checks require installed Chrome or `HUNTASSIST_BROWSER` and start synthetic servers on loopback. Without this property, real-browser tests are skipped; the remaining unit and integration checks still run. See the [verification record](stage-3/active-xss-verification.md) for the completed local CLI and GUI demonstrations and the distinction between model-stub checks and actual model execution.
