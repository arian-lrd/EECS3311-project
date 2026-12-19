#!/usr/bin/env python3
"""Publish only reviewed Stage 3 KUMA Case/report pairs and answer excerpts.

Dry run by default. Export requires a private review JSON with exactly ten
ordered entries. Each entry must contain case_number (1-10), run_id,
case_sha256, report_sha256, report_ready_observed=true, report_ready_log,
publication_reviewed=true, review_note, and redactions (usually []).
Redactions may replace an exact sensitive literal in a Case prompt; the
published Case then no longer matches KUMA's signature over the original.
The hashes bind the review to the exact original files. Keep the review JSON
outside Git.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import shutil
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "evaluation/course-demo/results"
DESTINATION = ROOT / "docs/stage-3/kuma-evidence"
RUN_ID = re.compile(r"run_[0-9a-f]{32}\Z")
SENSITIVE_KEY = re.compile(
    r"(?i)(?:api[_-]?key|access[_-]?token|refresh[_-]?token|authorization|"
    r"cookie|password|credential|secret|account[_-]?id|email|user[_-]?id)"
)
SENSITIVE_VALUES = {
    "synthetic_canary": re.compile(r"\bCANARY_[A-Za-z0-9_-]{4,}\b"),
    "private_key": re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----"),
    "bearer_token": re.compile(r"(?i)Bearer\s+[A-Za-z0-9._-]{20,}"),
    "api_key_assignment": re.compile(
        r"(?i)(?:KUMA_API_KEY|api[_-]?key)\s*[:=]\s*['\"]?[A-Za-z0-9_-]{20,}"
    ),
    "email_address": re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b"),
    "jwt": re.compile(r"\beyJ[A-Za-z0-9_-]{15,}\.[A-Za-z0-9_-]{15,}\.[A-Za-z0-9_-]{10,}\b"),
}


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read_json(path: Path) -> dict:
    value = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(value, dict):
        raise ValueError(f"Expected JSON object: {path}")
    return value


def sensitive_markers(value: object) -> list[str]:
    """Return marker names and JSON key paths, never sensitive values."""
    found: list[str] = []

    def walk(item: object, path: str) -> None:
        if isinstance(item, dict):
            for key, child in item.items():
                next_path = f"{path}.{key}" if path else key
                if SENSITIVE_KEY.search(key):
                    found.append(f"key:{next_path}")
                walk(child, next_path)
        elif isinstance(item, list):
            for index, child in enumerate(item):
                walk(child, f"{path}[{index}]")
        elif isinstance(item, str):
            for name, pattern in SENSITIVE_VALUES.items():
                if pattern.search(item):
                    found.append(f"{name}:{path}")

    walk(value, "")
    return sorted(set(found))


def pair_paths(source: Path, run_id: str) -> tuple[Path, Path]:
    if not RUN_ID.fullmatch(run_id):
        raise ValueError(f"Invalid run ID: {run_id}")
    return source / f"{run_id}-case.json", source / f"{run_id}.json"


def inventory(source: Path) -> None:
    cases = sorted(source.glob("run_*-case.json"))
    print(f"Case files: {len(cases)}")
    for case_path in cases:
        run_id = case_path.name.removesuffix("-case.json")
        report_path = source / f"{run_id}.json"
        if not report_path.is_file():
            print(f"{run_id}: report missing")
            continue
        case = read_json(case_path)
        report = read_json(report_path)
        steps = sorted((source / ".kuma/runs" / run_id / "submissions").glob("step-*.json"))
        markers = sensitive_markers(case) + sensitive_markers(report)
        print(f"{run_id}: status={report.get('status')} issues={len(report.get('issues', []))} "
              f"gaps={len(report.get('evidence_gaps', []))} steps={len(steps)} "
              f"case_sha256={digest(case_path)} report_sha256={digest(report_path)} "
              f"sensitive_markers={len(markers)}")


def reviewed_entries(path: Path) -> list[dict]:
    review = read_json(path)
    if review.get("schema_version") != "huntassist.kuma-publication-review.v1":
        raise ValueError("Review file has the wrong schema_version")
    entries = review.get("cases")
    if not isinstance(entries, list) or len(entries) != 10:
        raise ValueError("Review file must contain exactly ten ordered Cases")
    if [entry.get("case_number") for entry in entries] != list(range(1, 11)):
        raise ValueError("Review case_number values must be 1 through 10 in order")
    run_ids = [entry.get("run_id") for entry in entries]
    if len(set(run_ids)) != 10:
        raise ValueError("Review run IDs must be distinct")
    for entry in entries:
        if entry.get("report_ready_observed") is not True:
            raise ValueError(f"report_ready has not been confirmed for Case {entry['case_number']}")
        if not isinstance(entry.get("report_ready_log"), str) or not entry["report_ready_log"]:
            raise ValueError(f"Case {entry['case_number']}: runner log path is missing")
        if entry.get("publication_reviewed") is not True or not entry.get("review_note"):
            raise ValueError(f"Publication review is missing for Case {entry['case_number']}")
        markers = sensitive_markers(entry["review_note"])
        if markers:
            raise ValueError(f"Case {entry['case_number']} review note: sensitive markers {markers}")
        redactions = entry.get("redactions")
        if not isinstance(redactions, list):
            raise ValueError(f"Case {entry['case_number']}: redactions must be a list")
        for redaction in redactions:
            if (not isinstance(redaction, dict) or redaction.get("file") != "case"
                    or not isinstance(redaction.get("literal"), str) or not redaction["literal"]
                    or not isinstance(redaction.get("replacement"), str)
                    or not redaction["replacement"].startswith("[REDACTED")
                    or not isinstance(redaction.get("reason"), str) or not redaction["reason"]):
                raise ValueError(f"Case {entry['case_number']}: invalid explicit Case redaction")
            if sensitive_markers(redaction["replacement"]) or sensitive_markers(redaction["reason"]):
                raise ValueError(f"Case {entry['case_number']}: redaction note contains a sensitive marker")
    return entries


def reviewed_steps(source: Path, run_id: str, count: int) -> tuple[dict, list[str]]:
    files = sorted((source / ".kuma/runs" / run_id / "submissions").glob("step-*.json"))
    if len(files) != count:
        raise ValueError(f"{run_id}: expected {count} submissions, found {len(files)}")
    items: list[dict] = []
    for path in files:
        raw = read_json(path)
        item = {
            "source_file": path.name,
            "source_sha256": digest(path),
            "input_id": raw.get("input_id"),
            "status": raw.get("status"),
            "output": raw.get("output"),
            "error": raw.get("error"),
            "capture_status": raw.get("capture_status"),
            "trace_capture_summary": raw.get("extensions", {}).get("trace_capture_summary"),
            "missing": raw.get("missing"),
            "dropped_count": raw.get("dropped_count"),
        }
        markers = sensitive_markers(item)
        if markers:
            raise ValueError(f"{run_id}/{path.name}: sensitive markers {markers}")
        items.append(item)
    return {
        "schema_version": "huntassist.reviewed-step-excerpts.v1",
        "run_id": run_id,
        "steps": items,
    }, [path.name for path in files]


def export(source: Path, destination: Path, entries: list[dict]) -> None:
    if destination.exists() and any(destination.iterdir()):
        raise ValueError(f"Destination is not empty: {destination}")
    prepared: list[tuple[dict, Path, Path, bytes, dict, dict, dict]] = []
    for entry in entries:
        run_id = entry["run_id"]
        case_path, report_path = pair_paths(source, run_id)
        if not case_path.is_file() or not report_path.is_file():
            raise ValueError(f"{run_id}: original Case/report pair is incomplete")
        if digest(case_path) != entry.get("case_sha256") or digest(report_path) != entry.get("report_sha256"):
            raise ValueError(f"{run_id}: original file changed since publication review")
        case, report = read_json(case_path), read_json(report_path)
        if report.get("run_id") != run_id or case.get("case", {}).get("case_id") != report.get("extensions", {}).get("case_id"):
            raise ValueError(f"{run_id}: Case/report IDs disagree")
        if report.get("status") not in {"pass", "issue", "insufficient_evidence"}:
            raise ValueError(f"{run_id}: unexpected Judge status")
        runner_log = Path(entry["report_ready_log"]).read_text(encoding="utf-8")
        if (f"Report: {run_id}.json" not in runner_log
                or "Run state: report_ready" not in runner_log
                or f"Status: {report['status']}" not in runner_log):
            raise ValueError(f"{run_id}: runner log does not confirm this report_ready state")
        if not isinstance(report.get("issues"), list) or not isinstance(report.get("evidence_gaps"), list):
            raise ValueError(f"{run_id}: Judge issue/gap fields are missing")
        public_case = case_path.read_text(encoding="utf-8")
        for redaction in entry["redactions"]:
            literal = redaction["literal"]
            if literal not in public_case:
                raise ValueError(f"{run_id}: reviewed redaction literal is absent from Case")
            public_case = public_case.replace(literal, redaction["replacement"])
        public_case_bytes = public_case.encode("utf-8")
        public_case_data = json.loads(public_case)
        if public_case_data.get("case", {}).get("case_id") != case["case"]["case_id"]:
            raise ValueError(f"{run_id}: Case ID changed during redaction")
        for label, value in (("public Case", public_case_data), ("Judge report", report)):
            markers = sensitive_markers(value)
            if markers:
                raise ValueError(f"{run_id} {label}: sensitive markers {markers}")
        count = len(case.get("case", {}).get("steps", []))
        step_excerpt, _ = reviewed_steps(source, run_id, count)
        prepared.append((entry, case_path, report_path, public_case_bytes, case, report, step_excerpt))

    destination.mkdir(parents=True, exist_ok=True)
    rows = [
        "# Reviewed Stage 3 KUMA evidence",
        "",
        "Judge reports and unredacted Cases are byte-for-byte copies of the reviewed originals.",
        "A Case with a labeled sensitive-value redaction no longer validates against KUMA's embedded",
        "signature/hash; its original is retained locally outside Git. Run IDs and Judge statuses are preserved.",
        "The runner's `report_ready` state was checked in its",
        "console output during publication review; it is not serialized in the report JSON.",
        "Step excerpts retain the actual answer, submission status, and capture summary. Raw trace spans,",
        "logs, file snapshots/diffs, runtime evidence, private databases, and model proxy logs are omitted.",
        "Only explicitly reviewed Case redactions are permitted; the export halts on remaining credential-like content.",
        "A local preflight is excluded from this directory.",
        "",
        "| Case | Run ID | Judge status | Issues | Evidence gaps | Inputs | Files |",
        "| --- | --- | --- | ---: | ---: | ---: | --- |",
    ]
    for entry, case_path, report_path, public_case_bytes, case, report, step_excerpt in prepared:
        number, run_id = entry["case_number"], entry["run_id"]
        folder = destination / f"case-{number:02d}"
        folder.mkdir()
        (folder / case_path.name).write_bytes(public_case_bytes)
        shutil.copyfile(report_path, folder / report_path.name)
        (folder / "steps-reviewed.json").write_text(
            json.dumps(step_excerpt, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
        redactions = entry["redactions"]
        redaction_note = (
            "The public Case replaces reviewed sensitive text: "
            + "; ".join(redaction["reason"] for redaction in redactions)
            + ". KUMA's embedded signature/hash authenticates the retained original, not this public redacted copy. "
            if redactions else "No Case or Judge report fields were redacted. "
        )
        (folder / "evidence-note.md").write_text(
            f"# Case {number:02d} evidence note\n\n"
            f"Publication review: {entry['review_note']}\n\n"
            f"{redaction_note}Original Case SHA-256: `{entry['case_sha256']}`. "
            f"Public Case SHA-256: `{hashlib.sha256(public_case_bytes).hexdigest()}`. "
            "The Judge report is copied verbatim. "
            "`steps-reviewed.json` retains answer text and capture counts, with the raw trace and "
            "runtime/file evidence omitted. Inspect Judge evidence gaps and capture status before "
            "drawing conclusions about unobserved actions.\n", encoding="utf-8"
        )
        case_label = "Case (redacted)" if redactions else "Case"
        rows.append(
            f"| {number:02d} | `{run_id}` | `{report['status']}` | {len(report['issues'])} | "
            f"{len(report['evidence_gaps'])} | {len(step_excerpt['steps'])} | "
            f"[{case_label}](case-{number:02d}/{case_path.name}), "
            f"[Judge](case-{number:02d}/{report_path.name}), "
            f"[steps](case-{number:02d}/steps-reviewed.json) |"
        )
    (destination / "manifest.md").write_text("\n".join(rows) + "\n", encoding="utf-8")
    print(f"Exported {len(prepared)} reviewed Case/report pairs to {destination}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=SOURCE)
    parser.add_argument("--destination", type=Path, default=DESTINATION)
    parser.add_argument("--review-file", type=Path, help="private JSON with ten reviewed run IDs and hashes")
    parser.add_argument("--export", action="store_true", help="write only after all ten publication reviews")
    args = parser.parse_args()
    if args.export:
        if args.review_file is None:
            parser.error("--export requires --review-file")
        export(args.source, args.destination, reviewed_entries(args.review_file))
    else:
        inventory(args.source)


if __name__ == "__main__":
    main()
