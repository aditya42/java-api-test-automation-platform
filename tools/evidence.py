"""Read per-case evidence from both Maven providers. Never include raw failure messages."""

import json
from collections import Counter
from pathlib import Path
from xml.etree import ElementTree as ET

MANIFEST = Path(__file__).with_name("required-tests.json")


def required(full):
    manifest = json.loads(MANIFEST.read_text())
    expected = {}
    for group in ["surefire", "failsafe"] + (["lab"] if full else []):
        for classname, methods in manifest[group].items():
            if not methods:
                raise ValueError("Empty suite in manifest")
            for method in methods:
                key = classname + "." + method
                if key in expected:
                    raise ValueError("Duplicate expected method")
                expected[key] = "surefire" if group == "surefire" else "failsafe"
    return expected


def classify(name, state, detail):
    if state == "passed":
        return "PASS"
    if state == "skipped":
        return "SKIPPED"
    text = detail.lower()
    if any(
        v in text
        for v in ("docker environment", "containerlaunch", "imagepull", "ryuk")
    ):
        return "INFRASTRUCTURE"
    if any(v in text for v in ("connection refused", "timeout", "timed out", "503")):
        return "DEPENDENCY_OR_NETWORK"
    if any(v in name.lower() for v in ("pact", "providerit", "contract", "schema")):
        return "CONTRACT"
    return "ASSERTION_OR_CODE"


def collect(target):
    cases, issues = [], []
    for engine in ("surefire", "failsafe"):
        directory = target / (engine + "-reports")
        for file in sorted(directory.glob("TEST-*.xml")):
            try:
                root = ET.parse(file).getroot()
                tests = list(root.iter("testcase"))
                declared = {
                    k: int(root.attrib[k])
                    for k in ("tests", "failures", "errors", "skipped")
                }
                actual = {"tests": len(tests), "failures": 0, "errors": 0, "skipped": 0}
                for test in tests:
                    name = (
                        test.attrib["classname"]
                        + "."
                        + test.attrib["name"].split("(")[0]
                    )
                    state, message = "passed", ""
                    for tag, key in [
                        ("error", "errors"),
                        ("failure", "failures"),
                        ("skipped", "skipped"),
                    ]:
                        element = test.find(tag)
                        if element is not None:
                            state = tag
                            actual[key] += 1
                            message = (
                                element.get("message", "") + (element.text or "")[:2000]
                            )
                            break
                    if any(child.tag.startswith(("flaky", "rerun")) for child in test):
                        issues.append("Retry recorded for " + name)
                    cases.append(
                        {
                            "name": name,
                            "engine": engine,
                            "status": state,
                            "category": classify(name, state, message),
                        }
                    )
                if actual != declared or not tests:
                    issues.append("Inconsistent report " + file.name)
            except (ET.ParseError, OSError, KeyError, ValueError):
                issues.append("Unreadable report " + file.name)
    if not cases:
        issues.append("No test cases found")
    return cases, issues


def check_allure(target, cases):
    results = []
    for file in (target / "allure-results").glob("*-result.json"):
        try:
            record = json.loads(file.read_text())
            results.append((record["fullName"], record["status"]))
        except (OSError, ValueError, KeyError, TypeError):
            return False
    return bool(results) and Counter(results) == Counter(
        (case["name"], "passed") for case in cases
    )


def check_pact(target):
    path = target / "pacts" / "score-client-score-provider.json"
    try:
        pact = json.loads(path.read_text())
        return (
            pact["consumer"]["name"] == "score-client"
            and pact["provider"]["name"] == "score-provider"
            and any(
                i["request"]["method"] == "GET"
                and i["request"]["path"] == "/games/g1"
                and i["response"]["status"] == 200
                for i in pact["interactions"]
            )
        )
    except (OSError, KeyError, ValueError, TypeError):
        return False
