"""Known good and deliberately broken reports verify the tester itself."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from tester_report import evaluate


class ReportTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.manifest = self.root / "required.json"
        self.manifest.write_text(json.dumps({"required": ["Example#save", "Example#restore"]}))

    def tearDown(self):
        self.temp.cleanup()

    def xml(self, content):
        (self.root / "TEST-example.xml").write_text(content)

    def result(self, execution="success", build="success"):
        return evaluate(self.root, self.manifest, execution, build)

    def good(self):
        self.xml('<testsuite tests="2"><testcase classname="Example" name="save"/><testcase classname="Example" name="restore"/></testsuite>')

    def test_complete_passes(self):
        self.good()
        self.assertEqual("geslaagd", self.result()["status"])

    def test_missing_results_block(self):
        self.assertEqual("geblokkeerd", self.result()["status"])

    def test_removed_test_fails_even_with_replacement(self):
        self.xml('<testsuite tests="2"><testcase classname="Example" name="save"/><testcase classname="Example" name="unrelated"/></testsuite>')
        self.assertEqual("mislukt", self.result()["status"])

    def test_skipped_test_fails(self):
        self.xml('<testsuite tests="2"><testcase classname="Example" name="save"/><testcase classname="Example" name="restore"><skipped/></testcase></testsuite>')
        self.assertEqual("mislukt", self.result()["status"])

    def test_assertion_failure_fails(self):
        self.xml('<testsuite tests="2"><testcase classname="Example" name="save"><failure/></testcase><testcase classname="Example" name="restore"/></testsuite>')
        self.assertEqual("mislukt", self.result()["status"])

    def test_broken_xml_blocks(self):
        self.xml('<testsuite')
        self.assertEqual("geblokkeerd", self.result()["status"])

    def test_incomplete_xml_fails(self):
        self.xml('<testsuite tests="3"><testcase classname="Example" name="save"/><testcase classname="Example" name="restore"/></testsuite>')
        self.assertEqual("mislukt", self.result()["status"])

    def test_failed_execution_cannot_pass(self):
        self.good()
        self.assertEqual("mislukt", self.result(execution="failure")["status"])

    def test_failed_build_cannot_pass(self):
        self.good()
        self.assertEqual("mislukt", self.result(build="failure")["status"])

    def test_parameterized_variants_are_recognized(self):
        self.xml('<testsuite tests="3"><testcase classname="Example" name="save[23]"/><testcase classname="Example" name="save[28]"/><testcase classname="Example" name="restore"/></testsuite>')
        self.assertEqual("geslaagd", self.result()["status"])

    def test_one_failed_variant_fails(self):
        self.xml('<testsuite tests="3"><testcase classname="Example" name="save[23]"/><testcase classname="Example" name="save[28]"><error/></testcase><testcase classname="Example" name="restore"/></testsuite>')
        self.assertEqual("mislukt", self.result()["status"])

    def test_additional_failed_test_also_fails(self):
        self.good()
        (self.root / "TEST-extra.xml").write_text('<testsuite tests="1"><testcase classname="Extra" name="check"><failure/></testcase></testsuite>')
        self.assertEqual("mislukt", self.result()["status"])

    def test_empty_manifest_rejected(self):
        self.manifest.write_text('{"required": []}')
        with self.assertRaises(ValueError):
            self.result()

    def test_cli_writes_evidence_and_returns_nonzero_on_failure(self):
        self.good()
        script = Path(__file__).with_name("tester_report.py")
        command = [sys.executable, str(script), "--results", str(self.root), "--manifest", str(self.manifest), "--output", str(self.root / "output"), "--execution", "success", "--build", "success"]
        passed = subprocess.run(command, capture_output=True, text=True)
        self.assertEqual(0, passed.returncode, passed.stderr)
        self.assertTrue((self.root / "output/rapport.md").is_file())
        self.assertEqual("geslaagd", json.loads((self.root / "output/rapport.json").read_text())["status"])
        self.xml('<testsuite tests="1"><testcase classname="Example" name="save"/></testsuite>')
        failed = subprocess.run(command, capture_output=True, text=True)
        self.assertEqual(1, failed.returncode)
        self.assertEqual("mislukt", json.loads((self.root / "output/rapport.json").read_text())["status"])


if __name__ == "__main__":
    unittest.main()
