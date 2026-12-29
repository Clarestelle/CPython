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

    def test_commented_uses_ignored(self):
        self.assertEqual(module.check_text("w", GOOD + "      # uses: x/y@v1\n"), [])


if __name__ == "__main__":
    unittest.main()
