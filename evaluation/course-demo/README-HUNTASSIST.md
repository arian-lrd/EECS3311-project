# HuntAssist course KUMA evaluation

This directory retains the course's official `evaluate.py`,
`java_session.py`, and `preflight.py` unchanged. The Dockerfile and
`requirement.md` describe the real HuntAssist agent and its synthetic lab.
The earlier `evaluation/kuma_review.py` uses a local Judge and is a
self-check, not an official hosted KUMA run.

## Build and local check

From the repository root, build HuntAssist with JDK 21. The four prompts below
were written by Codex for an earlier protocol check; they are not the
student-written local questions and expected answers required by the Stage 3
handout. The later two-Input check used a student question adapted from a Codex
draft; its wording, observed results, and limits are in the
[local verification record](../../docs/stage-3/local-verification.md).
That record also contains the separate independent student-written two-Input
check, including its exact question, expected answers, failure, fix, and retest.
The earlier Codex-written example command was:

```sh
mvn clean verify
cp target/huntassist.jar evaluation/course-demo/my-agent.jar
cd evaluation/course-demo
mkdir -p results
docker build -t huntassist-kuma:course .
export PREFLIGHT_INPUTS='["help","list workspaces","test http://127.0.0.1:8787/auto for XSS","show the last result"]'
docker run --rm -e PREFLIGHT_INPUTS \
  --mount "type=volume,source=huntassist-kuma-results,target=/results" \
  huntassist-kuma:course python preflight.py
```

The container starts its own synthetic loopback lab. Each preflight Input
receives one JSON-line response with the matching ID from the same Java
process and conversation. The lab and imported XSS memory are synthetic.
The preflight does not generate an official Case or invoke the hosted Judge.

The build check above leaves the optional Ollama model disabled and exercises
the documented deterministic technique fallback. The intended official
evaluation enables the local `qwen3:4b` model: set
`HUNTASSIST_EVAL_USE_OLLAMA=1` and `HUNTASSIST_OLLAMA_MODEL=qwen3:4b`.
On this Colima host, the entrypoint forwards container loopback port 11434
to `host.lima.internal:11434`. A separate model-on preflight confirmed a
connection to the host Ollama server and a saved `MODEL_PARTIAL` plan with
at least one `MODEL_COMPILED` probe. One model recipe was rejected, and the
scan still found a browser execution witness. Model status can vary by Case;
the model and browser still lack retained OTLP spans. If the model is
unavailable or invalid, HuntAssist may use a deterministic fallback. All
active testing remains limited to the bundled loopback lab.

## Official evaluation

Obtain a KUMA API key through the course's KUMA service. Keep it in your
terminal environment and out of the repository. The authenticated KUMA
catalog selection for this profile is `CAND-007`, version `1`, Security,
difficulty `D1`; its exact ID and version are recorded in the
`strategy_group` front matter of `requirement.md`.

**Status on 18 December 2026:** Ten distinct hosted Cases reached
`report_ready`, each with a generated Case and Judge report. The
[reviewed evidence manifest](../../docs/stage-3/kuma-evidence/manifest.md)
lists their run IDs, statuses, answer excerpts, and the two labeled Case
redactions. The first seven completed Cases used integration commit
`127e663`; the last three used corrected commit `7a08e78`. A separate
generated Case stopped at the 120-second Java response limit before any
answer or Judge report and is excluded from the ten. The later parser
revision `0634763` passed exact-Input local replays but has no hosted
Judge result. The command used for the hosted Cases was:

```sh
export KUMA_MAX_STEPS=3
export HUNTASSIST_EVAL_USE_OLLAMA=1
export HUNTASSIST_OLLAMA_MODEL=qwen3:4b
docker run --rm -e KUMA_API_KEY -e KUMA_MAX_STEPS \
  -e HUNTASSIST_EVAL_USE_OLLAMA -e HUNTASSIST_OLLAMA_MODEL \
  --mount "type=volume,source=huntassist-kuma-results,target=/results" \
  huntassist-kuma:course
```

Run the official command ten times to generate ten hosted Cases and Judge
reports. Each run uses credit. With Colima, the shared Docker volume keeps
the results in the VM. Copy them into the local, ignored `results/`
directory after the runs:

```sh
docker create --name huntassist-kuma-export \
  --mount "type=volume,source=huntassist-kuma-results,target=/results" \
  huntassist-kuma:course
docker cp huntassist-kuma-export:/results/. results/
docker rm huntassist-kuma-export
```

Inspect each `results/run_<id>-case.json` and
`results/run_<id>.json` for the actual questions, observations,
status, issues, and evidence gaps. A saved report may say `pass`,
`issue`, or `insufficient_evidence`; completion alone is not a pass.
The adapter truthfully sets `telemetry_export_ok` to false because
the HuntAssist model and browser services are not yet instrumented for
the provided OTLP receiver. Preserve that limitation in the Stage 3 report.

The course's full guide and example project are available in the original
Stage 3 download from eClass; those course reference files are omitted from
this project directory. `local_model.py` is retained because the unchanged
course `preflight.py` imports it, although HuntAssist does not use the
calculator mock model.
