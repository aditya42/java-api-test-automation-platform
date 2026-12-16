"""Retain up to twenty sanitized observations per scope, including failed builds."""

import argparse
import json
import os
from collections import Counter
from pathlib import Path
from shutil import copytree

from evidence import collect


def analyze(target, history, run_id):
    cases, issues = collect(target)
    current = {
        c["name"]: {"status": c["status"], "category": c["category"]} for c in cases
    }
    runs = json.loads(history.read_text()) if history.is_file() else []
    if not isinstance(runs, list):
        raise TypeError("Expected history list")
    if current:
        runs = [r for r in runs if r["run_id"] != run_id]
        runs.append(
            {
                "run_id": run_id,
                "revision": os.getenv("GITHUB_SHA", "local"),
                "cases": current,
            }
        )
    runs = runs[-20:]
    history.parent.mkdir(parents=True, exist_ok=True)
    history.write_text(json.dumps(runs, indent=2) + "\n")
    mixed = []
    for name in sorted({name for run in runs for name in run["cases"]}):
        states = {run["cases"][name]["status"] for run in runs if name in run["cases"]}
        if "passed" in states and ({"failure", "error"} & states):
            mixed.append(name)
    return {
        "runs": len(runs),
        "suspected_flaky_or_changed": mixed,
        "category_counts": dict(Counter(c["category"] for c in cases)),
        "evidence_issues": issues,
        "current": current,
    }


def report_context(folder, full):
    """Attach a small allowlist of reproducibility metadata to Allure."""
    folder.mkdir(parents=True, exist_ok=True)
    profile = "full" if full else "core"
    revision = os.getenv("GITHUB_SHA", "local")
    (folder / "environment.properties").write_text(
        f"Profile={profile}\nRevision={revision}\nTest.engines=TestNG, JUnit 5\n"
    )
    executor = folder / "executor.json"
    executor.unlink(missing_ok=True)
    if os.getenv("GITHUB_ACTIONS") == "true":
        project = os.environ["GITHUB_REPOSITORY"]
        number = int(os.environ["GITHUB_RUN_NUMBER"])
        url = (
            os.environ["GITHUB_SERVER_URL"]
            + "/"
            + project
            + "/actions/runs/"
            + os.environ["GITHUB_RUN_ID"]
        )
        executor.write_text(
            json.dumps(
                {
                    "name": "GitHub Actions",
                    "type": "github",
                    "buildOrder": number,
                    "buildName": f"{project} #{number}",
                    "buildUrl": url,
                    "reportName": f"Enterprise API · {profile} · {revision[:8]}",
                },
                indent=2,
            )
            + "\n"
        )


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--full", action="store_true")
    args = parser.parse_args()
    target = Path("target")
    target.mkdir(exist_ok=True)
    cache = Path(".quality-cache") / ("full" if args.full else "core")
    # Reprocessing the same Maven evidence must not create a new observation.
    files = list(target.glob("*-reports/TEST-*.xml"))
    stamp = str(max((p.stat().st_mtime_ns for p in files), default=0))
    run = os.getenv("GITHUB_RUN_ID", stamp) + "-" + os.getenv("GITHUB_RUN_ATTEMPT", "1")
    data = analyze(target, cache / "history.json", run)
    (target / "failure-analytics.json").write_text(json.dumps(data, indent=2) + "\n")
    report_context(target / "allure-results", args.full)
    if (cache / "allure-history").is_dir():
        copytree(
            cache / "allure-history",
            target / "allure-results/history",
            dirs_exist_ok=True,
        )
    print("Evidence runs", data["runs"], "• Outcomes", data["category_counts"])
