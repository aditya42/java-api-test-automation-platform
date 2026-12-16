"""Conservative local or release gate. A core result cannot authorize a release."""

import argparse
import json
import os
from collections import Counter
from pathlib import Path

from evidence import check_allure, check_pact, collect, required


def qualify(target, full=False, build_failed=False):
    expected = required(full)
    cases, issues = collect(target)
    counts = Counter(c["name"] for c in cases)
    status = Counter(c["status"] for c in cases)
    missing = sorted(expected.keys() - counts.keys())
    duplicate = sorted(k for k, n in counts.items() if n > 1)
    unexpected = sorted(counts.keys() - expected.keys())
    wrong = sorted(
        c["name"] for c in cases if c["engine"] != expected.get(c["name"], c["engine"])
    )
    if build_failed:
        issues.append("The build or a prerequisite step failed")
    if any(c["status"] != "passed" for c in cases):
        issues.append("Failed, errored or skipped tests")
    if not check_pact(target):
        issues.append("Missing or invalid consumer pact")
    if not check_allure(target, cases):
        issues.append("Allure and passing Maven evidence disagree")
    passed = not any((missing, duplicate, unexpected, wrong, issues))
    return {
        "decision": ("GO" if full else "CORE_PASS") if passed else "NO_GO",
        "scope": "full sports API rehearsal" if full else "local reference suite",
        "release_eligible": full and passed,
        "revision": os.getenv("GITHUB_SHA", "local"),
        "tests": len(cases),
        "expected_tests": len(expected),
        "passed": status["passed"],
        "failures": status["failure"],
        "errors": status["error"],
        "skipped": status["skipped"],
        "by_class": dict(
            sorted(Counter(c["name"].rsplit(".", 1)[0] for c in cases).items())
        ),
        "missing": missing,
        "duplicates": duplicate,
        "unexpected": unexpected,
        "wrong_engine": wrong,
        "issues": issues,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--full", action="store_true")
    parser.add_argument("--build-failed", action="store_true")
    args = parser.parse_args()
    folder = Path("target")
    folder.mkdir(exist_ok=True)
    output = folder / "qualification.json"
    output.unlink(missing_ok=True)
    result = qualify(folder, args.full, args.build_failed)
    output.write_text(json.dumps(result, indent=2) + "\n")
    print(output.read_text())
    summary = os.getenv("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a") as stream:
            stream.write(f"## API qualification · {result['decision']}\n\n")
            stream.write(
                f"{result['passed']} passed of {result['expected_tests']} required tests.\n\n"
            )
            stream.write("| Test class | Executed |\n|---|---:|\n")
            stream.writelines(
                f"| {name} | {count} |\n" for name, count in result["by_class"].items()
            )
    raise SystemExit(1 if result["decision"] == "NO_GO" else 0)
