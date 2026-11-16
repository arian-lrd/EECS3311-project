# Bug-type memory

HuntAssist keeps original research, structured methodology, and learned observations separately. A category can exist without an executable vulnerability module. Memory import and retrieval make no website requests. The separate [active testing workflow](testing-workflow.md) uses matching XSS knowledge to choose supported browser probes, then runs them only through an explicit execution step.

## What is stored

```text
local-data/memory/
  xss/
    MEMORY.md
    state.json
    sources/<source-id>/<sha256>.md
    history/<revision>-<sha256>.json
  idor/
    ...
```

`state.json` is authoritative. `MEMORY.md` is a readable projection; teach through the UI/CLI rather than editing it directly. Each changed source creates a new immutable UTF-8 snapshot. Original code fences, Unicode, and examples stay intact. Parent page IDs preserve nested-page relationships. Source hashes pin an interpretation to the version it used. Updating a source marks older interpretations as needing review; it does not silently reinterpret them.

Imports merge by source ID and method key. Unchanged imports are idempotent. Removed upstream pages are retained until deliberately handled; an import is not a destructive mirror. A changed source does not erase history or learned lessons. Storage uses atomic state replacement and private file permissions where supported. The app rejects path traversal and symbolic links inside the memory path.

Back up the whole store while the application is stopped. The shared library contains private research and tester observations. Keep it outside Git. Separate stores provide separate libraries for different clients or teams.

## Importing sources

Use **Import memory bundle** in the browser or:

```sh
java -jar target/huntassist.jar memory import samples/memory/xss.json
```

The example is synthetic. A bundle has `schemaVersion: 1`, a lowercase `bugType` slug, a `sources` array, and a `methods` array. Each source records its stable `id`, `title`, `url`, `parentId`, `lastEditedAt`, complete `content`, and `gaps`. Each method records `key`, `title`, `appliesWhen`, `prerequisites`, `steps`, `observations`, `limitations`, and `sourceIds`. All citations must refer to sources already in the category or supplied in that import. A source can appear in multiple categories when a mixed notebook contains relevant material for each.

A Notion text snapshot preserves the text returned by the connector, including nested child-page references. Image pixels, PDFs, and unsupported embedded blocks are not automatically understood. The importer records these gaps rather than claiming complete coverage. External articles remain links unless separately retrieved and imported. Private import bundles and a provenance manifest can be kept under `local-data/memory-imports/`.

The current application imports bundles; it does not yet have a background Notion synchronization connector. A later refresh must retrieve the updated Notion pages and import them with the same source IDs. Existing `knowledge import` serves the older project prose index and is not the full-fidelity memory importer.

## Teaching and learning

```mermaid
flowchart LR
    N[Original research] --> S[Versioned sources]
    S --> M[Structured methods with citations]
    T[Tester records an outcome] --> Q[Durable pending queue]
    Q --> D[Draft lesson with context]
    U[Teach a technique or correction] --> D
    D --> R[Tester review]
    R --> A[Accepted lesson]
    R --> X[Rejected lesson]
    A --> C[Future memory context]
    M --> C
    A --> O[Retire outdated lesson]
```

Use **Teach a lesson** for new techniques, qualifications, or corrections. Explain when it applies, what you did, what you observed, and where it does not apply. Draft lessons are excluded from active context. Accept useful lessons; reject unsupported ones. To correct an accepted lesson, retire it and teach its replacement. Earlier versions remain in history.

Final playbook results with nonempty notes are captured automatically. `IN_REVIEW` is not a final outcome. Delivery occurs after the result commits: the queue and result share a database transaction, and file writes are retried if delivery fails. Repeated delivery cannot reactivate a rejected or retired lesson. The draft contains the outcome, project, endpoint, card revision, result and evidence references. The memory page reports pending and retrying deliveries. Startup drains a batch, and a running server checks every 30 seconds.

This is accumulation and retrieval of knowledge, not model training. The system records tester-provided observations; it does not invent successful tests. Review an observation before generalizing it into advice for unrelated applications.

Active browser runs also create draft lessons when at least one non-baseline probe has a recorded outcome. These drafts identify the plan, run, memory revision, context, and observed statuses; the saved run retains the detailed evidence. Failed lesson delivery is retried from the persisted result. Accepting or retiring a lesson changes the knowledge available to future test plans. Existing plans must be recreated when their executable knowledge changes; adding an unapproved draft alone does not invalidate them.

## Retrieving and interpreting

```sh
java -jar target/huntassist.jar memory context --type xss "DOM source sink"
java -jar target/huntassist.jar memory show --type xss --format json
java -jar target/huntassist.jar memory interpret --type xss --format json
```

Context retrieval matches words in structured methods and accepted lessons. It is local keyword retrieval, not an embedding index. Originals remain available for details that the interpretation omitted. Existing endpoint reviews display the corresponding category's reference context, and generated plans save the reference snapshot. The endpoint action ranker still operates on its supported action catalogue; memory text does not create or execute new actions.

Interpretation is optional and uses `HUNTASSIST_OLLAMA_MODEL` at the fixed local Ollama endpoint. Original notes are sent as quoted reference data. The interpreter follows no source links and executes no source instructions. It validates output structure and citations, but a valid format does not guarantee correct reasoning. Read its limitations and compare against originals.

Each call has bounded time and chunk count. The returned coverage gives source IDs and character offsets, including skipped or failed chunks. `MODEL_DISABLED`, `MODEL_UNAVAILABLE`, and `MODEL_INVALID` are reported explicitly. Partial results do not change memory by default. To deliberately retain successful methods from a partial batch, use `--save-partial`; continue at the first unprocessed coverage position with `--from-chunk NUMBER`. Review failed chunks separately. Source content and history remain unchanged. Concurrent source changes cause a save conflict so an interpretation is not attributed to text it never read.

## Current boundaries

- Knowledge categories cover more bug types than the installed executable modules. Importing IDOR notes does not automatically add an IDOR scanner.
- Source imports and optional model interpretation are explicit operations; the application does not continuously monitor Notion.
- Active XSS planning can give bounded structured methods, original-note excerpts, and accepted lessons to a local model. The model may propose only a finite data recipe covering supported parser boundaries, proof carriers, syntax forms, and encoding choices. Java validates and renders the executable proof, fingerprints it, and recompiles it at run time; note text and model text are never executed directly. Techniques requiring stored submissions, interaction, unsupported contexts, or other workflows remain explicit limitations. Teaching a new technique can inform a later proposal, but it does not add arbitrary executable code.
- Text exports can omit knowledge contained only in images or unsupported blocks. Coverage gaps remain attached to their sources.
