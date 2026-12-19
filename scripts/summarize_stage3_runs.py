"""Summarize local official KUMA Case/report pairs without printing raw Inputs.

From the repository root:

    python3 scripts/summarize_stage3_runs.py
    python3 scripts/summarize_stage3_runs.py --format json
    python3 scripts/summarize_stage3_runs.py --results /path/to/ignored/results

This standard-library-only script is read-only. It never calls KUMA or writes a
file. A paired report is not automatically a verified ``report_ready`` run:
the course runner prints that state, but the report JSON may not retain it.
When state is absent, the summary says ``unrecorded``. Actual Input count is
the number of saved step submissions, not KUMA_MAX_STEPS or a planned Case size.
Inspect the original Case, report, and submissions before writing analyses.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_RESULTS = ROOT / "evaluation/course-demo/results"
RUN_NAME = re.compile(r"^run_[A-Za-z0-9_-]+$")
STEP_NAME = re.compile(r"^step-\d{4,}\.json$")
SAFE_LABEL = re.compile(r"^[A-Za-z0-9._:/ -]{1,60}$")


def relative(path: Path) -> str:
    try:
        return path.relative_to(ROOT).as_posix()
    except ValueError:
        return str(path)


def read_object(path: Path, base: Path) -> dict[str, Any]:
    if path.is_symlink() or not path.is_file() or not path.resolve().is_relative_to(base.resolve()):
        raise ValueError("not a regular file inside the results directory")
    with path.open("r", encoding="utf-8") as stream:
        value = json.load(stream)
    if not isinstance(value, dict):
        raise ValueError("JSON root must be an object")
    return value


def labels(value: Any) -> tuple[int | None, list[str]]:
    if not isinstance(value, list):
        return None, []
    result = []
    for item in value:
        label = None
        if isinstance(item, dict):
            for key in ("issue_id", "code", "category", "type", "kind"):
                candidate = item.get(key)
                if isinstance(candidate, str) and SAFE_LABEL.fullmatch(candidate):
                    label = candidate
                    break
        result.append(label or "unlabeled")
    return len(value), result


def available_state(report: dict, case: dict) -> str:
    for record in (report, case):
        for key in ("run_state", "state"):
            value = record.get(key)
            if isinstance(value, str) and SAFE_LABEL.fullmatch(value):
                return value
    return "unrecorded"


def has_effects(step: dict) -> bool:
    if step.get("local_diffs"):
        return True
    file_evidence = step.get("file_evidence")
    if isinstance(file_evidence, dict) and file_evidence.get("changes"):
        return True
    extensions = step.get("extensions")
    if isinstance(extensions, dict):
        if extensions.get("runtime_file_sources"):
            return True
        summary = extensions.get("file_observation_summary")
        if isinstance(summary, dict) and summary.get("observed_count", 0) > 0:
            return True
    return False


def summarize_one(results: Path, report_path: Path) -> dict[str, Any]:
    run_id = report_path.stem
    case_path = results / f"{run_id}-case.json"
    item: dict[str, Any] = {
        "run_id": run_id,
        "case_file": relative(case_path) if case_path.exists() else None,
        "report_file": relative(report_path),
        "state": "unrecorded",
        "judge_status": None,
        "submitted_inputs": 0,
        "judge_issues": None,
        "issue_labels": [],
        "evidence_gaps": None,
        "gap_labels": [],
        "output_steps": [],
        "effect_steps": [],
        "all_step_files": [],
        "warnings": [],
    }
    if not RUN_NAME.fullmatch(run_id):
        item["warnings"].append("unexpected report filename")
    if not case_path.exists():
        item["warnings"].append("Case file missing; this is not a complete Case/report pair")
        return item
    try:
        case = read_object(case_path, results)
        report = read_object(report_path, results)
    except (OSError, ValueError, json.JSONDecodeError) as error:
        item["warnings"].append(f"cannot read Case/report JSON: {error.__class__.__name__}")
        return item
    for name, record in (("Case", case), ("report", report)):
        declared = record.get("run_id")
        if declared is not None and declared != run_id:
            item["warnings"].append(f"{name} run_id does not match filename")
    item["state"] = available_state(report, case)
    if item["state"] == "unrecorded":
        item["warnings"].append("run state absent from JSON; check runner console for report_ready")
    status = report.get("status")
    if isinstance(status, str):
        item["judge_status"] = status
    else:
        item["warnings"].append("Judge status missing or not a string")
    item["judge_issues"], item["issue_labels"] = labels(report.get("issues"))
    item["evidence_gaps"], item["gap_labels"] = labels(report.get("evidence_gaps"))
    if item["judge_issues"] is None:
        item["warnings"].append("Judge issues field missing or not an array")
    if item["evidence_gaps"] is None:
        item["warnings"].append("evidence_gaps field missing or not an array")
    case_id = case.get("case_id")
    if isinstance(case_id, str) and SAFE_LABEL.fullmatch(case_id):
        item["case_id"] = case_id
    steps_dir = results / ".kuma" / "runs" / run_id / "submissions"
    if not steps_dir.is_dir() or steps_dir.is_symlink():
        item["warnings"].append("step submissions directory missing")
        return item
    seen_ids = set()
    for path in sorted(steps_dir.glob("step-*.json")):
        if not STEP_NAME.fullmatch(path.name):
            item["warnings"].append(f"unexpected step filename: {path.name}")
            continue
        item["all_step_files"].append(relative(path))
        try:
            step = read_object(path, results)
        except (OSError, ValueError, json.JSONDecodeError) as error:
            item["warnings"].append(f"invalid step JSON at {path.name}: {error.__class__.__name__}")
            continue
        input_id = step.get("input_id")
        if not isinstance(input_id, str) or not input_id:
            item["warnings"].append(f"missing input_id at {path.name}")
        elif input_id in seen_ids:
            item["warnings"].append(f"duplicate input_id at {path.name}")
        else:
            seen_ids.add(input_id)
        if step.get("status") != "completed":
            item["warnings"].append(f"step status not completed at {path.name}")
        if step.get("output") is not None:
            item["output_steps"].append(relative(path))
        if has_effects(step):
            item["effect_steps"].append(relative(path))
    item["submitted_inputs"] = len(item["all_step_files"])
    if not item["submitted_inputs"]:
        item["warnings"].append("no saved step submissions; actual Input count unverified")
    return item


def summarize(results: Path) -> list[dict[str, Any]]:
    if not results.is_dir():
        return []
    reports = sorted(
        path for path in results.glob("run_*.json")
        if not path.name.endswith("-case.json") and path.is_file()
    )
    return [summarize_one(results, path) for path in reports]


def table(rows: list[dict[str, Any]]) -> str:
    if not rows:
        return "No official Case/report pairs found in this results directory."
    lines = [
        "| Run ID | State | Judge status | Actual Inputs | Issues | Gaps | Case | Report | Output/file-effect evidence |",
        "| --- | --- | --- | ---: | ---: | ---: | --- | --- | --- |",
    ]
    for row in rows:
        def link(path: str | None, label: str) -> str:
            return f"[{label}]({path})" if path else "missing"
        outputs = row["output_steps"]
        effects = row["effect_steps"]
        evidence = (
            link(outputs[0], f"{len(outputs)} outputs") if outputs else "0 outputs"
        ) + ", " + (
            link(effects[0], f"{len(effects)} file-effect records") if effects else "0 captured file effects"
        )
        lines.append("| " + " | ".join([
            row["run_id"], row["state"], row["judge_status"] or "unknown",
            str(row["submitted_inputs"]),
            str(row["judge_issues"]) if row["judge_issues"] is not None else "unknown",
            str(row["evidence_gaps"]) if row["evidence_gaps"] is not None else "unknown",
            link(row["case_file"], "case"), link(row["report_file"], "report"), evidence,
        ]) + " |")
        if row["warnings"]:
            lines.append(f"<!-- {row['run_id']}: {', '.join(row['warnings'])} -->")
    lines.append("\nPaths point to ignored local evidence; inspect and redact before any publication.")
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--results", type=Path, default=DEFAULT_RESULTS,
                        help="ignored KUMA results directory (default: evaluation/course-demo/results)")
    parser.add_argument("--format", choices=("table", "json"), default="table")
    args = parser.parse_args()
    rows = summarize(args.results.expanduser().resolve())
    if args.format == "json":
        paired = sum(row["case_file"] is not None and row["judge_status"] is not None for row in rows)
        print(json.dumps({"results_directory": str(args.results), "paired_runs": paired,
                          "runs": rows}, indent=2))
    else:
        print(table(rows))
    return 0


if __name__ == "__main__":
    sys.exit(main())
