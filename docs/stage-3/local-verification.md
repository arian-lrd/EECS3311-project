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

## HuntAssist original-image preflight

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

## Focused local replays after hosted findings

The fixed JAR/image above were exercised with `PREFLIGHT_INPUTS` set to the **exact original generated Input text** from completed Cases 01–03 and from the interrupted attempt's first Input. Each run used the same model-enabled `docker run … huntassist-kuma:course python preflight.py` command shown above, with a separate results volume. These are credit-free local checks, not hosted Cases or new Judge decisions. Their raw `.kuma` submissions and replay logs remain local/ignored.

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
