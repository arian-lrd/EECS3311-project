# Active XSS workflow verification

Verified on 2026-11-12 with JDK 21, the packaged HuntAssist jar, installed Google Chrome, and synthetic loopback-only fixtures. This is an implementation addendum; earlier Stage 2 demonstrations describe the earlier review workflow.

## Automated build

`mvn -Dhuntassist.browser.tests=true verify` completed successfully: **89 tests, zero failures, zero errors, zero skips**. The runnable artifact is `target/huntassist.jar`.

Coverage includes real browser witnesses, escaped and CSP controls, authenticated versus unauthenticated access, blocked redirects/resources/POSTs/frames/WebSockets, raw and common encoded session-value redaction, capture selection, GUI CSRF and escaped rendering, CLI adapters, persisted outcomes, interrupted-run lesson recovery, changed-memory rejection, draft/approved/retired lesson behavior, and rejected model-generated IDs.

## Packaged CLI demonstration

A separate ignored verification store received a copy of the existing XSS memory import: **8 original Notion source pages and 5 structured methods**. The normal user store was not modified by these runs. The CLI prepared and executed each plan using this memory:

| Fixture | Context | Observed result |
| --- | --- | --- |
| `/reflect?q=hello` | HTML | Script and event probes executed; baseline reflected only |
| `/escaped?q=hello` | HTML | Both probes reflected only; no execution witness |
| `/csp?q=hello` | HTML | Both probes reflected only; CSP remained enabled |
| `/dom#hello` | DOM fragment | Event probe executed in the main page |
| `/attribute?q=hello` | Quoted attribute | Double-quote probe executed; single-quote probe reflected only |
| `/script?q=hello` | Single-quoted JavaScript string | Script-string probe executed |
| `/template?q=hello` | Template literal | Template-expression probe executed |

All seven runs completed and saved their evidence plus a draft lesson. All seven lessons remained drafts. A separate packaged `test requests` check retained the synthetic capture's exact URL and both query names without executing it.

The demonstrated planner status was `MEMORY_RULES_MODEL_DISABLED`. Optional local-model selection was verified with a local response stub for valid selection, invented IDs, duplicate IDs, and invalid shapes. A live Ollama model was not used; these checks do not establish model reasoning quality.

## GUI demonstration

The rebuilt workbench ran on a separate port and used the verification store. Through the GUI, a synthetic HAR was uploaded, the `q` input was selected, the complete URL was carried into the form, and a plan was prepared from the imported memory. Planning left the run count unchanged.

Selecting **Run these tests** produced a completed run with a reflection-only baseline and two browser execution witnesses. The unrelated `view=compact` query value remained unchanged. Response evidence rendered as escaped text. Following **Review it in memory** showed the eighth draft lesson, linked to the new plan and run, with accept/reject controls.

Temporary lab and GUI servers were stopped after verification. Reopening the store through the CLI confirmed that the GUI run, its two execution witnesses, and all eight draft lessons persisted. Local evidence and JSON outputs remain under the ignored `target/xss-verification/` directory; a clean build removes this directory. Private source notes are not copied into this report.

![GUI distinguishes the reflection-only baseline from a browser execution witness](assets/active-xss-result.jpg)

## Constrained recipe engine verification — 2026-11-14

After replacing fixed-ID model selection with the constrained recipe compiler, a clean `mvn -Dhuntassist.browser.tests=true clean verify` completed successfully: **97 tests, zero failures, zero errors, zero skips**. The runnable artifact was rebuilt at `target/huntassist.jar`.

The added checks establish that:

- a model response can describe select/option, RCDATA, raw-text, comment, attribute, script-string, template, HTML, and DOM HTML techniques only through the documented enum grammar;
- unknown fields such as raw payload or command data, unknown citations, duplicate recipes, incompatible parser/carrier choices, wrong locations, malformed JSON, duplicate keys, and trailing data are rejected;
- unsupported stored, interaction-dependent, out-of-scope, insufficient-evidence, and unsupported-context techniques remain visible with their memory provenance;
- Java renders the fixed nonce-bound proof, persists a canonical specification and SHA-256 fingerprint, and independently recompiles the specification before execution;
- changed previews, specifications, fingerprints, contexts, locations, origins, or memory references are refused before the browser is called;
- bounded original-note excerpts reach the local planning-model request while the target URL and query value do not; and
- a recipe compiled for the select/option boundary produced a real Chrome execution witness on the synthetic `/select` fixture, while escaped and CSP fixtures remained reflection-only controls.

The planning-model contract was verified with a loopback response stub for complete, partial, unsupported, code-bearing, unknown-reference, and invalid responses. That establishes the application boundary, not the reasoning quality of a particular live model. Live-model setup and evaluation should be recorded separately when a local Ollama model is configured.

## Live local-model verification — 2026-11-14

Ollama 0.40.16 and `qwen3:4b` were installed locally. A temporary verification store received a copy of the existing XSS library; the normal user store and its source snapshots were not modified. Planning used only the loopback Ollama endpoint and did not send the target URL, query value, session data, or captured response to the model.

The first live evaluations exposed and then verified several fail-closed boundaries. Oversized or slow inference produced an explicitly labeled fallback, incompatible model recipes were rejected, guessed reference IDs were refused, duplicate executable recipes were discarded, and a limitation contradicting an accepted citation was not presented as authoritative. The final request used a context-specific JSON Schema that allowed only the exact input location, parser context and boundary, compatible proof carriers and syntax forms, standard encoding in the absence of transformation evidence, and the four memory IDs actually supplied to the model.

The final plan had status `MODEL_PARTIAL`: one constrained recipe was accepted and redundant model records were reported as rejected. The accepted recipe cited:

- `notion-xss-parser-boundaries` — *Match encoding and syntax to the actual parser*; and
- `notion-xss-context-map` — *Map every reflection before choosing a technique*.

Java compiled the model data to a `SELECT_OPTION` / `CLOSE_SELECT` / `IMG_ERROR` / `STANDARD` recipe and saved its canonical specification and fingerprint. The exact Java-rendered preview began with `</select><img ...>` and contained only the nonce-bound HuntAssist proof call.

The saved plan was then executed with installed Chrome against the loopback-only `/select?q=hello` fixture:

| Probe | Observed result | HTTP | Reflected | Executed |
| --- | --- | ---: | --- | --- |
| Harmless marker baseline | `REFLECTION_ONLY` | 200 | yes | no |
| Model-compiled select-boundary recipe | `EXECUTION_OBSERVED` | 200 | yes | yes |

The run completed normally, made no third-party request, and created a draft lesson for review. This demonstrates that the live model can retrieve a technique from the imported notes, express it through the finite recipe grammar, pass deterministic validation, and drive a real browser witness on the synthetic vulnerable page. It does not establish accuracy or completeness on arbitrary sites.

After the live-model refinements, a final clean build with real browser tests completed successfully: **103 tests, zero failures, zero errors, zero skips**. The verified runnable artifact is `target/huntassist.jar`.

## Initial one-page automatic scan and conversational CLI — 2026-11-14

At that checkpoint, the normal workflow was reduced to one page URL. `BrowserPageInspector` discovered a maximum of eight direct-query, fragment, same-origin GET-form, and query-link inputs from the supplied rendered page without submitting or crawling. It blocked redirects, POSTs, frames, popups, WebSockets, downloads, service workers, and off-origin requests. Harmless marker observations were classified into exact supported HTML/JavaScript contexts before the existing memory planner was called. At most six reflected candidate/context attempts received active memory-backed tests. Aggregate scan state was persisted while the detailed plan and run records remained the authoritative evidence.

The GUI exposes **Quick XSS scan** as a one-URL form and keeps request/parameter/context controls under **Advanced testing controls**. A no-argument packaged launch opens a bounded terminal conversation by default. Supported language includes ordinary requests to test, scan, check, assess, hunt, or search a URL for XSS; workspace listing/selection; private session-file selection and clearing; `show the last result`; help; and exit. The finite parser produces only typed HuntAssist intents and never shell commands or arbitrary code.

A clean Chrome-enabled `mvn -Dhuntassist.browser.tests=true clean verify` completed successfully: **130 tests, zero failures, zero errors, zero skips**. Added coverage includes DOM discovery/filtering and containment, every supported context classifier output, scan persistence and session non-persistence, scan orchestration that skips non-reflections and error pages, GUI CSRF/escaping and one-field delegation, conversational parsing/scope/session/recovery behavior, and the complete real-browser chain from page discovery through execution evidence.

The packaged jar was then exercised end to end against a new loopback-only `/auto` fixture containing one GET search form. A temporary store imported the synthetic XSS memory, the local `qwen3:4b` planner was enabled, and the user entered only:

```text
Please test http://127.0.0.1:8793/auto for XSS
```

HuntAssist discovered one `q` input, observed one harmless reflection, inferred the HTML text context, ran one memory-backed plan, and recorded one unique browser execution witness. `show me the last result` reopened the same persisted aggregate result. The lab, chat process, and temporary store were stopped or removed afterward. This proves the simplified orchestration on the synthetic fixture; it does not establish completeness on arbitrary applications.

## Bounded crawl, filtered POST, API rendering, and sign-in — 2026-11-15

The one-URL interface was retained while discovery expanded into a sequential exact-origin crawl. One scan now attempts at most 12 pages, to depth two. It stops starting new pages after a 60-second crawl-admission budget; an in-flight page retains its smaller page timeout. Queryless links on the start origin can enter the crawl; external linked origins and other subdomains are not followed automatically. Exact-origin GET XHR/fetch calls may complete so SPA code can render additional inputs, while non-GET, cross-origin, and state-changing-looking API calls remain blocked. Caps, failed linked pages, and rendering restrictions are reported as incomplete coverage rather than an exhaustive site assessment.

Automatic POST support is intentionally smaller than the GET workflow. Discovery accepts only classic URL-encoded, exact-origin, search-like forms with one eligible text/search/URL/textarea control and no risky semantics. One such form may be submitted per automatic scan, only one reflected context proceeds to active testing, and its plan contains at most two active probes in addition to the plain-marker baseline. HuntAssist reloads and revalidates the form for each submission, preserves eligible anti-CSRF hidden values transiently, and inspects only the immediate response. It does not cover AJAX forms, stored XSS, uploads, authentication forms, or later retrieval steps, and it does not persist form bodies.

The GUI and conversational CLI also support user-assisted sign-in. HuntAssist opens a visible private browser; the user completes login, MFA, or SSO directly with the target and closes the sign-in windows. Only in-scope cookies and site storage are captured, retained in memory for the same workspace, and applied to later discovery and probes. Passwords and other sign-in fields are not collected, and captured browser state is not written to the database.

A clean Chrome-enabled `mvn -Dhuntassist.browser.tests=true clean verify` completed on 2026-11-15 with **143 tests, zero failures, zero errors, and zero skips**. The added coverage includes crawl caps and denied-page gating, delayed GET-API rendering, classic POST discovery/revalidation/redaction, authenticated storage-state reuse, workspace-bound GUI/CLI sessions, and the end-to-end automatic POST workflow.

## Final implementation snapshot — 15 November 2026

The final implementation raises the exact-origin crawl bounds to 24 pages, depth three, 64 discovered candidates, and a 90-second admission budget. It permits at most three eligible classic POST forms, with one active context per POST form and at most two active probes per plan. Simple single-textarea content forms can use a later, payload-free GET of the original form page as a separate readback. Immediate POST execution is not treated as stored XSS, and arbitrary detail pages or multi-step retrieval remain unsupported.

The retained browser-enabled Surefire reports contain 182 tests with zero failures, errors, or skips. A fresh standard offline Maven verification completed at 23:55:57 Toronto time with 157 executed tests passing and 25 browser-gated tests skipped. The implementation source tree is identical across these verification records and the subsequent documentation commits. [Per-suite results and source-tree identity](../stage-2/verification-summary.json).

## Interpretation limits

These demonstrations establish the implemented local workflow. They do not establish exhaustive XSS coverage or accuracy on arbitrary applications. The current module compiles only techniques expressible through its finite GET query/DOM-fragment/classic-POST recipe grammar; it does not execute arbitrary imported payloads, test arbitrary stored workflows or AJAX forms, automate credential entry, or perform interaction-dependent exploit sequences. Crawl, request, form, context, probe, and observation limits deliberately leave incomplete coverage. See the [workflow guide](../testing-workflow.md) for the full behavior and extension contract.
