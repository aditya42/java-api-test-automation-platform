import json
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from xml.etree import ElementTree as ET

from evidence import required
from failure_analytics import analyze
from qualification import qualify


class GateTests(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.history = self.root / "cache/history.json"
        self.pact = self.root / "pacts/score-client-score-provider.json"
        self.pact.parent.mkdir()
        self.pact.write_text(
            json.dumps(
                {
                    "consumer": {"name": "score-client"},
                    "provider": {"name": "score-provider"},
                    "interactions": [
                        {
                            "request": {"method": "GET", "path": "/games/g1"},
                            "response": {"status": 200},
                        }
                    ],
                }
            )
        )
        self.allure = self.root / "allure-results"
        self.allure.mkdir()
        self.fixture()

    def fixture(self, full=True, change=None):
        tables = {
            engine: ET.Element(
                "testsuite", name="TestSuite", failures="0", errors="0", skipped="0"
            )
            for engine in ("surefire", "failsafe")
        }
        for i, (name, runner) in enumerate(required(full).items()):
            klass, method = name.rsplit(".", 1)
            if runner == "failsafe":
                method += "(Context)[1]"
            ET.SubElement(tables[runner], "testcase", classname=klass, name=method)
            (self.allure / f"{i}-result.json").write_text(
                json.dumps({"fullName": name, "status": "passed"})
            )
        if change:
            change(tables)
        for runner, table in tables.items():
            table.set("tests", str(len(table)))
            file = self.root / (runner + "-reports") / "TEST-TestSuite.xml"
            file.parent.mkdir(exist_ok=True)
            file.write_bytes(ET.tostring(table))

    def decision(self):
        return qualify(self.root, full=True)

    def test_grouped_suites_and_template_parameters(self):
        result = self.decision()
        self.assertEqual(result["decision"], "GO")
        self.assertEqual(result["tests"], len(required(full=True)))

    def test_core_cannot_authorize_release(self):
        for file in self.allure.iterdir():
            file.unlink()
        self.fixture(full=False)
        self.assertEqual(qualify(self.root)["decision"], "CORE_PASS")
        self.assertFalse(qualify(self.root)["release_eligible"])
        self.assertEqual(self.decision()["decision"], "NO_GO")

    def test_pact_only_cannot_pass(self):
        (self.root / "surefire-reports/TEST-TestSuite.xml").unlink()
        self.assertIn("sports.ApiTest.restSchema", self.decision()["missing"])
        self.assertEqual(self.decision()["decision"], "NO_GO")

    def test_duplicate_cannot_substitute_for_missing_method(self):
        def replace(tables):
            a = tables["surefire"]
            a[0].attrib.update(a[1].attrib)

        self.fixture(change=replace)
        self.assertTrue(self.decision()["duplicates"])
        self.assertTrue(self.decision()["missing"])

    def test_missing_pact(self):
        self.pact.unlink()
        self.assertEqual(self.decision()["decision"], "NO_GO")

    def test_wrong_provider(self):
        def move(tables):
            case = tables["surefire"][0]
            tables["surefire"].remove(case)
            tables["failsafe"].append(case)

        self.fixture(change=move)
        self.assertTrue(self.decision()["wrong_engine"])

    def test_unreadable_xml(self):
        (self.root / "failsafe-reports/TEST-bad.xml").write_text("<broken")
        self.assertEqual(self.decision()["decision"], "NO_GO")

    def test_skip_failure_and_error(self):
        for tag, key in (
            ("skipped", "skipped"),
            ("failure", "failures"),
            ("error", "errors"),
        ):
            with self.subTest(tag=tag):

                def change(tables, tag=tag, key=key):
                    tables["surefire"].set(key, "1")
                    ET.SubElement(tables["surefire"][0], tag)

                self.fixture(change=change)
                self.assertEqual(self.decision()[key], 1)
                self.assertEqual(self.decision()["decision"], "NO_GO")

    def test_rerun_cannot_hide_first_failure(self):
        self.fixture(change=lambda t: ET.SubElement(t["surefire"][0], "flakyFailure"))
        self.assertEqual(self.decision()["decision"], "NO_GO")

    def test_build_failure_overrides_passing_xml(self):
        self.assertEqual(qualify(self.root, True, True)["decision"], "NO_GO")

    def test_allure_evidence_required(self):
        (self.allure / "0-result.json").unlink()
        self.assertEqual(self.decision()["decision"], "NO_GO")

    def test_mixed_outcomes_are_suspects_and_failures_redacted(self):
        analyze(self.root, self.history, "a")

        def change(tables):
            tables["surefire"].set("failures", "1")
            ET.SubElement(
                tables["surefire"][0],
                "failure",
                message="timeout example-private-detail",
            )

        self.fixture(change=change)
        report = analyze(self.root, self.history, "b")
        self.assertEqual(report["category_counts"]["DEPENDENCY_OR_NETWORK"], 1)
        self.assertEqual(len(report["suspected_flaky_or_changed"]), 1)
        self.assertNotIn("example-private-detail", self.history.read_text())
        self.assertEqual(analyze(self.root, self.history, "b")["runs"], 2)
