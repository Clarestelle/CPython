#!/usr/bin/env python3
"""Supply-chain lint for GitHub Actions workflows (standard library only).

Fails when a workflow
  * uses a third-party action that is not pinned to a 40-hex commit SHA,
  * uses a floating runner label (\`\`*-latest\`\`),
  * has no top-level \`\`permissions:\`\` block or uses \`\`permissions: write-all\`\`,
  * triggers on \`\`pull_request_target\`\` (runs with secrets on untrusted code),
  * pipes a download straight into a shell (\`\`curl ... | sh\`\`).

Local actions (\`\`./...\`\`) and \`\`docker://...@sha256:\`\` references are allowed.
Usage: check-workflow-pins.py [workflow.yml ...]   (default: .github/workflows/*.yml)
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

USES = re.compile(r"^\s*-?\s*uses:\s*(?P<ref>\S+)")
SHA = re.compile(r"^[^@\s]+@[0-9a-f]{40}$")
DOCKER_DIGEST = re.compile(r"^docker://\S+@sha256:[0-9a-f]{64}$")
RUNS_ON = re.compile(r"^\s*runs-on:\s*(?P<label>\S+)")
TOP_PERMISSIONS = re.compile(r"^permissions:")
WRITE_ALL = re.compile(r"^\s*permissions:\s*write-all\b")
PR_TARGET = re.compile(r"^\s*(pull_request_target)\b")
PIPE_TO_SHELL = re.compile(r"\b(curl|wget)\b[^\n|]*\|\s*(sudo\s+)?(ba|z|da)?sh\b")


def check_text(name: str, text: str) -> list[str]:
    problems: list[str] = []
    if not any(TOP_PERMISSIONS.match(line) for line in text.splitlines()):
        problems.append(f"{name}: missing top-level 'permissions:' block")
    for number, line in enumerate(text.splitlines(), start=1):
        if line.lstrip().startswith("#"):
            continue
        if WRITE_ALL.match(line):
            problems.append(f"{name}:{number}: 'permissions: write-all' is not allowed")
        if PR_TARGET.match(line):
            problems.append(f"{name}:{number}: pull_request_target trigger is not allowed")
        if PIPE_TO_SHELL.search(line):
            problems.append(f"{name}:{number}: download piped into a shell")
        match = USES.match(line)
        if match:
            ref = match.group("ref").strip("\"'")
            if ref.startswith("./") or DOCKER_DIGEST.match(ref):
                continue
            if not SHA.match(ref):
                problems.append(f"{name}:{number}: action not pinned to a commit SHA: {ref}")
        match = RUNS_ON.match(line)
        if match and match.group("label").strip("\"'").endswith("-latest"):
            problems.append(
                f"{name}:{number}: floating runner label: {match.group('label')}"
            )
    return problems


def main(argv: list[str]) -> int:
    paths = [Path(arg) for arg in argv] or sorted(Path(".github/workflows").glob("*.y*ml"))
    if not paths:
        print("ERROR: no workflow files found", file=sys.stderr)
        return 1
    problems: list[str] = []
    for path in paths:
        problems.extend(check_text(str(path), path.read_text(encoding="utf-8")))
    for problem in problems:
        print(f"ERROR: {problem}", file=sys.stderr)
    if not problems:
        print(f"Verified {len(paths)} workflow file(s): SHA-pinned actions, fixed runners, permissions set, no risky triggers or curl|sh.")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
