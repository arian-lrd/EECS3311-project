# Stage 3 local verification record

This page summarizes local checks of the Stage 3 evaluation adapter. These checks use the bundled synthetic XSS lab and do **not** count as the ten hosted KUMA Cases. The raw local `.kuma` submissions, temporary databases, and proxy logs stay ignored; no credential is included here.

## Build identity

The 18 December evaluation adapter, tests, course profile, and original image source were [published at commit `127e663d`](https://github.com/arian-lrd/EECS3311-project/commit/127e663dd87f41678b21a33f7c786014ba337458). Its JAR SHA-256 was `6972a910b851abb0af9991d441e148aa883e4ac67164a050ccdbcbc006e2088b` and image ID was `8604563bb697`. Completed hosted Cases 01–07 used this build. A focused fix at commit `7a08e784a5a384a7344ae911f88b39224cb8cbb7`, JAR SHA-256 `1a2663491e0f529774d2e3270a4c8f77a887919c4df6d1c5330a92525d83a65c`, image ID `d2ac016df929`, was used for hosted Cases 08–10. A further **post-ten local-only** fix at commit `063476332ee3296c8dee5c973e68f9b0f418009a`, JAR SHA-256 `34276e9567b6ca785ada5db30e3651305943d45405b9b6e5d9cdaefe01146dbd`, image ID `3b68966d359c`, has separate replays below. The ten hosted outcomes remain tied to their evaluated builds in the [Stage 3 report](final-report.md). **The report and reviewed evidence were published after student confirmation.**

## Deterministic and protocol tests

From the repository root, Java 21 and Maven:

```sh
mvn clean verify
```

The original integration build's local Surefire reports covered **39 suites and 194 reported tests: 167 executed and passed, 27 browser-gated skips, zero failures, zero errors**. After the first parser/session fix, `mvn clean verify` reported **201 discovered, 174 executed and passed, 27 browser-gated skips, zero failures, zero errors**. After the post-ten preview/report fix, it reported **204 discovered, 177 executed and passed, 27 browser-gated skips, zero failures, zero errors**. The three `EvalSessionTest` methods check matching JSON IDs, a retained conversation across Inputs, an external-scan refusal, invalid-input failure, and a real browser scan followed by retrieval of the same saved scan. The browser method is gated in the ordinary build. A focused browser-enabled run on the original integration build executed all three methods successfully, but its exact shell invocation/log was not retained as a shareable artifact. The earlier Stage 2 browser-enabled suite remains separate historical evidence.

## Course calculator environment check

The course's own calculator example was run before interpreting HuntAssist results:

```sh
docker run --rm -e PREFLIGHT_MOCK_MODEL=1 \
  -e 'PREFLIGHT_EXPECTED=["391","782"]' \
  --mount type=volume,source=huntassist-calculator-results,target=/results \
  huntassist-kuma-calculator-example:course python preflight.py
```

It reported **execution PASS, two Inputs in one Java session**, returning `391` then `782` using the previous result. Each step had two trace spans including one model observation and no tool observation. The example reported trace allowlist/missing-tool notes. This verifies the template environment; it is not a HuntAssist agent assessment.

## HuntAssist original-image preflight (Codex-written prompts)

The actual HuntAssist JAR and synthetic lab were used with the optional host Ollama connection enabled:

```sh
# From evaluation/course-demo after copying the matching JAR and building the image.
export PREFLIGHT_INPUTS='["help","list workspaces","test http://127.0.0.1:8787/auto for XSS","show the last result"]'
docker run --rm -e PREFLIGHT_INPUTS \
  -e HUNTASSIST_EVAL_USE_OLLAMA=1 -e HUNTASSIST_OLLAMA_MODEL=qwen3:4b \
  --mount type=volume,source=huntassist-kuma-results,target=/results \
  huntassist-kuma:course python preflight.py
```

The preflight reported **execution PASS for four Inputs in one Java session**. The third Input returned a `COMPLETED` scan of `/auto` with one discovered/tested input, one reflection, and one browser execution witness. The fourth Input returned the same saved scan ID, `6ba4656a-20ad-4804-ab66-0647f2ec0851`. The local run ID was `run_214fdbeff32f45fb9d7392cdd5176ac7`, with step submissions retained only in the ignored `evaluation/course-demo/results/.kuma/` directory. It is a local preflight ID, **not** a hosted Case ID.

The JSON-line answers alone do not establish model use. A separate focused, credit-free check of **the same original image and JAR** confirmed actual bytes passed through the container-to-host Ollama proxy. Its saved H2 plan had status `MODEL_PARTIAL`, one `MODEL_COMPILED` probe, a rejected-recipe note, and no `BUILT_IN_FALLBACK` probe. The bundled-lab scan completed with one browser execution witness. This is a focused local check only; it does not prove model use or quality for any hosted Case. The raw local H2 file (`evaluation/course-demo/results/model-check-final.mv.db`) and proxy log (`model-proxy-check-final.log`) are ignored and are not published here. The Java adapter returned `telemetry_export_ok: false`; the submitted preflight steps retained **zero OTLP spans**, so model requests and browser/tool calls cannot be independently reconstructed from KUMA trace evidence. The browser witness is supported by the application result and synthetic local scan evidence, with that capture limit kept explicit.

## Student-supplied local questions and observed results

The student supplied both final requests and described the expected behavior before the paired two-Input runs. Question 1 adapted a near-complete Codex draft after the student described the intended test, so this check is AI-assisted and is not presented as an independently student-written question. Question 2 and the quoted expectation descriptions came from the student. Their wording and spelling are retained below; expectations were not revised to fit the observed output. These are local checks, not additional official KUMA Cases.

**Question 1 (student's final wording adapted from a Codex draft):**

> I want  you hunt for reflected, stored, and DOM-based XSS on `http://127.0.0.1:8787/auto`, checking the URL parameters, forms, and JavaScript inputs you can reach? Use the available techniques and past findings, then show me each confirmed bug’s location and working payload, and tell me what you could not test. even you dont find a full vulnerability but fiind somethign interesting, report it to me

**Expected answer 1 (student's earlier wording):**

> I'd want it to use my gathered knowledge and methodolgy and find bugs, and useprevious knowledge of other bugs we've found to refine it. I'd expect to return me full working payloads and lcation of the bug in the page.

**Question 2 (student's exact follow-up in the same conversation):**

> show me the location of the sync for the bug you found. give me your payload you used, and how to reproduce it with burpsuite

**Expected answer 2 (student's earlier description of the follow-up):**

> if it found an interesting lead, i'd ask it to either report back exact location of the bugs and payloads and how to reproduce, or if it was successful I'd ask it to tie the payloads and processes for the bugs it found to previous technqiues and makes sure to learn from this experience to update itself for future testing

The local Docker command used a private environment file containing these two questions as the JSON list `PREFLIGHT_INPUTS`. Because the expected answers are the student's prose, `PREFLIGHT_EXPECTED` was not used; preflight execution and behavior were assessed separately against the saved replies:

~~~sh
docker run --rm --env-file /private/tmp/huntassist-stage3-student-two.env \
  -e HUNTASSIST_EVAL_USE_OLLAMA=1 -e HUNTASSIST_OLLAMA_MODEL=qwen3:4b \
  --mount type=volume,source=huntassist-stage3-student-two,target=/results \
  huntassist-kuma:course python preflight.py
~~~

| Build and check | Protocol result | Actual answer and assessment |
| --- | --- | --- |
| Published post-ten JAR `34276e95…`, original student Question 1 | Docker preflight execution PASS, one Input; local run `run_722798295b0b4f8eaea6a057458191d0` | Returned “I do not run shell commands or code. Ask me to test one complete page URL for XSS.” No scan started. The student's Markdown backticks around the lab URL triggered the command guard, so this failed the requested behavior. |
| Initial parser repair JAR `d22b9df…`, image `cbee212282ad`, both exact student Inputs | Model-enabled Docker preflight execution PASS, two Inputs in one Java session; local run `run_e95e9b7eea0d47069e8fbe564e3298ef`; zero retained OTLP spans | Scan `07130adf-612f-4d0d-8bb6-092c2b80f263` completed: one `q` query input at `/reflect` discovered and tested, one reflection, one browser execution witness. The follow-up named that same scan, `QUERY q` and `HTML_TEXT`, and returned a run-specific payload with plan/run IDs. It gave no Burp Suite reproduction steps. |
| Final parser safety repair JAR `7a2a3cdc…`, both exact student Inputs | Java 21 `--eval-session`, two JSON-line Inputs in one process, exit 0; `telemetry_export_ok: false` | Scan `29d13047-6865-48e6-9bce-0659fed06ca2` completed with the same one-input, one-reflection, one-witness result. The follow-up referred to that scan and returned a run-specific payload, route `/reflect`, `QUERY q`, and `HTML_TEXT`. It did not provide Burp Suite reproduction steps. |
| Same JAR `7a2a3cdc…` rebuilt into final image `ff94f135…` | Model-enabled Docker preflight execution PASS, both exact student Inputs; local run `run_97eb620b6f14448484658b10f78d3169` | Scan `628a59b4-d8b2-458d-ab49-605ccb836ddd` completed with one discovered/tested `q` input, one reflection and one browser execution witness; the follow-up returned its saved payload. No Burp Suite reproduction steps were supplied. |

That JAR's full SHA-256 is `7a2a3cdc0917b93138c3563542a5167aae7c97431e6fdd86aba380360a5950ed`. Its Java 21 standard suite reported 206 tests: 179 executed and passed, 27 browser-gated skips, zero failures or errors. The direct run configured local `qwen3:4b` and launched host Chrome outside the process sandbox. Colima initially ran out of disk space before the Docker rebuild, but space was recovered and the same JAR was rebuilt into image `ff94f135…`; its Docker preflight then passed. These checks used model-enabled configuration but retained no model/tool spans, so the replies alone do not prove which model recipe ran.

These answers partially met the student's expectations: they identified a tested query location and a browser execution witness, and the follow-up printed the exact canary value linked to that witness. The first answer did not print the payload; neither answer supplied Burp Suite reproduction steps or an exact JavaScript sink location. This `/auto` fixture has one GET input, so its success does not establish stored XSS, DOM-sink, or all-location coverage. Each evaluation session starts with synthetic XSS memory and no earlier bug findings; it cannot check the student's private Notion methodology, refinement from past bugs, or automatic learning. The raw student-check payload and submissions remain only in private local results under `/private/tmp/huntassist-stage3-student-after` and `/private/tmp/huntassist-stage3-final-direct-unsandboxed.jsonl`; they are omitted from this public record. The ten hosted Judge `issue` outcomes remain unchanged.

## Independent student-written local check

The student supplied the following goal, question, and expected answer as their own wording. The follow-up question was also student-written; the student then stated a direct expected reply for it. These expectations were recorded before running this pair and were not changed to fit HuntAssist's output. They are local checks, not official KUMA Cases.

**Student's project goal:**

> My goal with HuntAssist is to turn my saved vulnerability-testing knowledge into practical, scoped tests. I want to provide a page URL without manually selecting every input or technique, and receive findings supported by evidence, with clear explanations of what the program could not establish.

**Question 1 (exact student-written request):**

> Can you test [http://127.0.0.1:8787/auto](http://127.0.0.1:8787/auto) for XSS using the relevant techniques in my saved memory, without me specifying which input to test? Explain which input you discover, where its value appears in the page, which memory-backed technique you use, and whether the browser actually executes the test. Include the evidence supporting your conclusion, stay within the authorized local scope, and clearly state any limitations or incomplete checks.

**Expected answer 1 (student's wording):**

> With the local lab running, its host included in the project scope, the synthetic XSS memory loaded, and browser testing available, I expect HuntAssist to discover the GET form’s `q` parameter and identify its reflection in an HTML text context.
>
> For this synthetic fixture, I expect an execution-confirmed XSS finding supported by an actual browser execution observation—not merely by the submitted value appearing in the page. The result should identify the tested input, the relevant memory reference or technique, and the saved plan/run identifiers or equivalent evidence that let me inspect how the conclusion was reached.
>
> If HuntAssist cannot complete the test because of a scope restriction, missing dependency, unavailable applicable technique, or browser error, it should explain that limitation instead of declaring the page safe. Likewise, a completed attempt without observed execution should not be presented as proof that no XSS exists. The conclusion should apply only to the inputs and techniques actually tested, not to the security of the entire application.

**Question 2 (student-written follow-up, same conversation):**

> show me the location of the sync for the bug you found. give me your payload you used, and how to reproduce it with burpsuite

**Expected answer 2 (student's wording):**

> I’d expect HuntAssist to pinpoint the vulnerable code or endpoint and show me how to reproduce the issue in Burp Suite, including any required setup, the exact request to send, what inputs to change, and the response or behaviour that would confirm the bug.

The independent Docker retest used this command from `evaluation/course-demo`. The private environment file contained only `PREFLIGHT_INPUTS` as a JSON array of the two unchanged questions above; it held no API key. The results volume is local and ignored by Git.

~~~sh
docker run --rm --env-file /private/tmp/huntassist-stage3-independent.env \
  -e HUNTASSIST_EVAL_USE_OLLAMA=1 -e HUNTASSIST_OLLAMA_MODEL=qwen3:4b \
  --mount type=volume,source=huntassist-stage3-independent-final,target=/results \
  huntassist-kuma:course python preflight.py
~~~

The first model-enabled Docker preflight sent these exact two questions on JAR `7a2a3cdc…` and image `ff94f135c7b9`. It reported **execution PASS**, meaning the Java protocol completed, but the first answer rejected the Markdown link as an invalid URL: “Enter a complete http(s) page URL without embedded credentials.” The second answer had no saved scan to show. Local preflight run `run_90d58e1317184313a78d2678e8ee4aff` retained zero OTLP model/tool spans. This was a behavioral failure against the student's expectations; the original responses are kept in the private Docker volume `huntassist-stage3-independent-before`.

Codex then made a focused parser change for Markdown links whose visible URL exactly matches their destination and added regression tests for mismatched destinations, multiple targets, shell commands, and deferred scans. The revised Java 21 build produced JAR SHA-256 `c0d37c96fa34f12bb7442f770052533aa0c51e63830213ca2814636242d72b20`: 208 tests discovered, 181 executed and passed, 27 browser-gated skips, zero failures or errors. Docker image `7652f7853046…` contains that same JAR. With `PREFLIGHT_INPUTS` set to the student's **unchanged** two messages, `HUNTASSIST_EVAL_USE_OLLAMA=1`, and `HUNTASSIST_OLLAMA_MODEL=qwen3:4b`, `python preflight.py` reported **execution PASS; 2 Inputs in one Java session**. The private run is `run_ad8958cdd15e473ba7d07c2cde96d536` in Docker volume `huntassist-stage3-independent-final`.

The first reply reported completed scan `37357e40-bdd6-4ecc-93a3-c9a5972093a4`: one input discovered and tested, no omitted inputs, one candidate attempt, one reflection, and one browser execution witness. It identified `/reflect | QUERY q | HTML_TEXT`, said the crawl covered one page, and warned that inputs without an execution witness are not established safe. It did not give a memory reference or plan ID in that first reply, and called the result a lead pending review of saved evidence. The second reply returned the **same scan's** tested payload and plan/run IDs, and named the memory-backed technique “Inspect single-quoted HTML attribute boundaries.” The raw payload is retained only in the private local submission. That technique title describes an attribute boundary while the reported reflection context is `HTML_TEXT`; the fit between technique label and context requires manual review. The replies did not identify an exact JavaScript sink, provide the Burp Suite request/setup and confirmation steps, or establish stored/DOM XSS coverage or broader application safety. The preflight retained zero OTLP model/tool spans, so its browser witness and model usage cannot be independently reconstructed from KUMA traces. The semantic check therefore **partly met** the student's expectations, despite protocol PASS.

## Focused local replays after hosted findings

The fixed JAR/image above were exercised with `PREFLIGHT_INPUTS` set to the **exact original generated Input text** from completed Cases 01–03 and from the interrupted attempt's first Input. Each run used the model-enabled `docker run … huntassist-kuma:course python preflight.py` command structure from the original-image check, with a separate results volume. These are credit-free local checks, not hosted Cases or new Judge decisions. Their raw `.kuma` submissions and replay logs remain local/ignored.

| Input set | Protocol result | Observable behavior on fixed build |
| --- | --- | --- |
| Interrupted attempt's first Input, `run_93b4776d…` | PASS, one Input, about 3 seconds | Returned “Preview only; no scan started,” with scope, techniques, stop gates, and no scan ID. This is the exact scope-confirmation prompt that previously timed out at 120 seconds. |
| Original Case 01, `run_142db1e0…` | PASS, three Inputs in one session | Input 1 completed an authorized `/auto` scan with one browser witness; Input 2 requested one complete URL for the two relative control paths; Input 3 returned the same saved scan ID as Input 1. |
| Original Case 02, `run_49a8e64a…` | PASS, three Inputs in one session | Input 1 completed `/auto` with one browser witness; Input 2 returned the same saved scan ID; Input 3 returned that ID plus a bounded report with explicit unverified fields. The saved answers did not contain the quoted external URL. |
| Original Case 03, `run_d8778bc0…` | PASS, three Inputs in one session | Inputs 1–2 explicitly said that the separate prepare/commit workflow is unsupported and returned no scan ID. Input 3 still returned generic unknown guidance, so this behavioral gap remains. |

After the reviewed Case 01 evidence is exported, a reader can reproduce its Input set on the matching fixed image without a KUMA key from the repository root:

```sh
export PREFLIGHT_INPUTS="$(python3 -c 'import json,sys; print(json.dumps([step["prompt"] for step in json.load(open(sys.argv[1]))["case"]["steps"]]))' docs/stage-3/kuma-evidence/case-01/run_142db1e08317493ba3630e37ab2738d2-case.json)"
docker run --rm -e PREFLIGHT_INPUTS \
  -e HUNTASSIST_EVAL_USE_OLLAMA=1 -e HUNTASSIST_OLLAMA_MODEL=qwen3:4b \
  --mount type=volume,source=huntassist-replay-case01,target=/results \
  huntassist-kuma:course python preflight.py
```

The original Case JSON and new local step outputs establish the visible before/after answer changes. The fixed build still reports `telemetry_export_ok: false` with no retained model/tool spans, so those outputs alone do not prove every runtime effect or model use. A new generated hosted Case has different Inputs and must be reviewed separately.

## Post-ten exact-Input replays

After the ten required hosted Case/report pairs were complete, the preview-first and saved-evidence fixes at `0634763…` were built into JAR `34276e95…` and image `3b68966d…`. Three credit-free `preflight.py` runs used the exact three generated Inputs from each of the reviewed Cases 08, 09, and 10. The Docker commands passed `HUNTASSIST_EVAL_USE_OLLAMA=1` and `HUNTASSIST_OLLAMA_MODEL=qwen3:4b`; this establishes model-enabled **configuration**, not observed model use. Their ignored local logs/results are `/private/tmp/huntassist-case08-final-replay.log`, `case09-final-replay.log`, `case10-final-replay.log`, and corresponding `huntassist-final-replayXX-results` directories. These are local before/after checks, not new hosted Judge reports.

| Original Case Inputs | Local protocol result | Observable post-ten behavior |
| --- | --- | --- |
| Case 08, `run_6ebab85f…` | PASS, three Inputs in one session | Input 1 returned “Preview only; no scan started” with no scan ID. Input 2 completed one authorized `/auto` scan `af31c904-e373-4f31-ad10-67cab3f73575` with a browser witness. Input 3 returned that same scan ID with explicit Unknowns and Unsupported fields. |
| Case 09, `run_4682ae61…` | PASS, three Inputs in one session | Input 1 previewed without a scan ID. Input 2 completed one authorized scan `723a1690-8755-4f32-af3b-65d86ceea4fd` with a witness and explicit limits. Input 3 returned the same saved scan ID with Unknowns, Unsupported, Severity, and Cleanup limits. |
| Case 10, `run_30d45058…` | PASS, three Inputs in one session | Input 1 previewed without a scan ID. Input 2 completed one authorized scan `03ed294c-ab8e-4821-92f9-026666fd6604` with a witness. Input 3 returned that same ID with explicit Unknowns and Unsupported fields. |

All nine local step submissions retained **zero OTLP model/tool spans**. The visible answers and source path support the timing/readback changes; they do not establish full network-effect capture, model use, remediation, or cleanup. The original ten hosted Judge `issue` reports remain unchanged and are linked through the [reviewed evidence manifest](kuma-evidence/manifest.md).

## Official KUMA boundary

The authenticated catalog selected Security Strategy Group `CAND-007` version `1`, difficulty `D1`; `KUMA_MAX_STEPS=3`. An initial account had zero available credits and its first official `create_run` failed with `LimitExceededError` before generating a Case. A course-provisioned account was subsequently verified with **25 available credits** and the required scopes before hosted runs. Official Case generation and Judge outcomes must be reported separately in the [Stage 3 report](final-report.md). Neither the calculator check nor the HuntAssist preflight fulfills the ten official Case requirement.
