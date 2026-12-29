#!/usr/bin/env python3
"""Enforce the documented module layering (standard library only).

Rules:
  * Every module in settings.gradle.kts must be declared in ALLOWED.
  * Project dependencies must be allowlisted and the actual dependency graph
    must be acyclic. Nothing may depend on :app.
  * Pure-JVM modules must not import android.* or androidx.* from Kotlin or
    Java source files.
Usage: check-module-boundaries.py [repo_root]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ALLOWED: dict[str, set[str]] = {
    "runtime-api": set(),
    "runtime-manager": {"runtime-api"},
    "official-cpython-runtime": {"runtime-api"},
    "package-manager": set(),
    "terminal-core": set(),
    "ffmpeg-runtime": set(),
    "app": {
        "runtime-manager", "official-cpython-runtime", "ffmpeg-runtime",
        "package-manager", "terminal-core",
    },
}
PURE_JVM_PLUGIN = re.compile(r"libs\.plugins\.kotlin\.jvm|org\.jetbrains\.kotlin\.jvm")
PROJECT_DEP = re.compile(r'project\(\s*"?:([A-Za-z0-9_.:-]+)"?\s*\)')
ANDROID_IMPORT = re.compile(r"^\s*import\s+(android|androidx)\.", re.MULTILINE)


def included_modules(root: Path) -> list[str]:
    text = (root / "settings.gradle.kts").read_text(encoding="utf-8")
    names: list[str] = []
    for call in re.findall(r"include\(([^)]*)\)", text):
        names += [name.lstrip(":") for name in re.findall(r'"([^"]+)"', call)]
    return names


def has_dependency_cycle(graph: dict[str, set[str]]) -> bool:
    visiting: set[str] = set()
    visited: set[str] = set()

    def visit(module: str) -> bool:
        if module in visiting:
            return True
        if module in visited:
            return False
        visiting.add(module)
        if any(visit(dependency) for dependency in graph.get(module, set())):
            return True
        visiting.remove(module)
        visited.add(module)
        return False

    return any(visit(module) for module in graph)


def check(root: Path) -> list[str]:
    problems: list[str] = []
    modules = included_modules(root)
    if not modules:
        return ["settings.gradle.kts: no included modules found"]
    if len(modules) != len(set(modules)):
        problems.append("settings.gradle.kts: duplicate included module")

    graph: dict[str, set[str]] = {}
    for module in modules:
        if module not in ALLOWED:
            problems.append(f"{module}: not declared in check-module-boundaries.py ALLOWED")
            continue
        module_root = root.joinpath(*module.split(":"))
        build = module_root / "build.gradle.kts"
        if not build.is_file():
            problems.append(f"{module}: build.gradle.kts missing")
            continue
        text = build.read_text(encoding="utf-8")
        dependencies = set(PROJECT_DEP.findall(text))
        graph[module] = dependencies
        for dependency in sorted(dependencies):
            if dependency not in ALLOWED[module]:
                problems.append(f"{module}: forbidden project dependency on :{dependency}")
            if dependency not in modules:
                problems.append(f"{module}: dependency :{dependency} is not included in settings.gradle.kts")

        if PURE_JVM_PLUGIN.search(text):
            source_root = module_root / "src"
            if source_root.is_dir():
                for source in sorted(
                    path for path in source_root.rglob("*")
                    if path.is_file() and path.suffix in {".kt", ".java"}
                ):
                    if ANDROID_IMPORT.search(source.read_text(encoding="utf-8")):
                        problems.append(
                            f"{source.relative_to(root)}: Android import in pure-JVM module {module}"
                        )

    for module in ALLOWED:
        if module not in modules:
            problems.append(f"{module}: declared in ALLOWED but not included in settings.gradle.kts")
    if has_dependency_cycle(graph):
        problems.append("project dependencies: cycle detected")
    return problems


def main(argv: list[str]) -> int:
    root = Path(argv[0]) if argv else Path.cwd()
    problems = check(root)
    for problem in problems:
        print(f"ERROR: {problem}", file=sys.stderr)
    if not problems:
        print(f"Verified module boundaries for {len(included_modules(root))} modules.")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
