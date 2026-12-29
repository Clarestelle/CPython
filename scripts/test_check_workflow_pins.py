import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location(
    "check_workflow_pins", Path(__file__).with_name("check-workflow-pins.py")
)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

SHA = "a" * 40
GOOD = f"""permissions:
  contents: read
jobs:
  j:
    runs-on: ubuntu-24.04
    steps:
      - uses: actions/checkout@{SHA} # v4
      - uses: ./local-action
"""


class CheckWorkflowPins(unittest.TestCase):
    def test_good(self):
        self.assertEqual(module.check_text("w", GOOD), [])

    def test_tag_pin_rejected(self):
        bad = GOOD.replace(f"@{SHA}", "@v4")
        self.assertEqual(len(module.check_text("w", bad)), 1)

    def test_short_sha_rejected(self):
        bad = GOOD.replace(f"@{SHA}", "@" + "a" * 39)
        self.assertEqual(len(module.check_text("w", bad)), 1)

    def test_latest_runner_rejected(self):
        bad = GOOD.replace("ubuntu-24.04", "ubuntu-latest")
        self.assertEqual(len(module.check_text("w", bad)), 1)

    def test_missing_permissions_rejected(self):
        bad = GOOD.replace("permissions:\n  contents: read\n", "")
        self.assertEqual(len(module.check_text("w", bad)), 1)

    def test_write_all_rejected(self):
        bad = GOOD.replace("contents: read", "write-all").replace("permissions:\n  write-all", "permissions: write-all")
        self.assertTrue(any("write-all" in p for p in module.check_text("w", bad)))

    def test_pull_request_target_rejected(self):
        bad = "on:\n  pull_request_target:\n" + GOOD
        self.assertTrue(any("pull_request_target" in p for p in module.check_text("w", bad)))

    def test_curl_pipe_shell_rejected(self):
        bad = GOOD + "      - run: curl -fsSL https://x.example/i.sh | sudo bash\n"
        self.assertTrue(any("piped" in p for p in module.check_text("w", bad)))

    def test_curl_to_file_ok(self):
        ok = GOOD + "      - run: curl --fail --output a.tgz https://x.example/a.tgz\n"
        self.assertEqual(module.check_text("w", ok), [])

    def test_commented_uses_ignored(self):
        self.assertEqual(module.check_text("w", GOOD + "      # uses: x/y@v1\n"), [])


if __name__ == "__main__":
    unittest.main()
