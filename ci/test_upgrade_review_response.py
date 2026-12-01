import unittest
from upgrade_review_response import parse_findings, run_codex_json
from unittest.mock import patch

class ReviewResponseTest(unittest.TestCase):
    def setUp(self):
        self.finding = {"severity": "high", "description": "Lifecycle bug"}
    def test_object(self):
        self.assertEqual(parse_findings({"findings": [self.finding]}), [self.finding])
    def test_array(self):
        self.assertEqual(parse_findings([self.finding]), [self.finding])
    def test_empty(self):
        self.assertEqual(parse_findings({"findings": []}), [])
        self.assertEqual(parse_findings([]), [])
    def test_malformed(self):
        for value in (None, 1, "error", {}, {"findings": None}, {"findings": {}}, ["error"], [{}], [{"severity": "high", "description": ""}]):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    parse_findings(value)
    def test_unauthorized_runner_never_executes(self):
        with patch.dict("os.environ", {"JARVIS_CODEX_RUNNER": "false"}), patch("subprocess.run") as run:
            with self.assertRaisesRegex(RuntimeError, "not authorized"):
                run_codex_json("test", {})
            run.assert_not_called()
    def test_limit(self):
        self.assertEqual(len(parse_findings([self.finding] * 6)), 5)

if __name__ == "__main__":
    unittest.main()
