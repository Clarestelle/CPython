# CPython Project Charter

**Repository:** `Clarestelle/CPython`  
**Project type:** Independent Python ecosystem engineering project  
**Primary future targets:** Official CPython and Chaquopy

This document defines the project's identity, scope, engineering boundaries, and working rules. Tasks may change, but the project's identity and target platforms must not change without explicit user direction.

## 1. Identity and purpose

The CPython project is an independent engineering and validation project intended to support two distinct Python environments:

1. **Official CPython**
2. **Chaquopy**

It develops reproducible tools, compatibility knowledge, native-dependency build and validation workflows, and test infrastructure for these targets.

It is not a DroidPy subproject, not a Frostwork subproject, and not a repository for unrelated tasks.

## 2. Supported targets

### Official CPython

Investigate and validate, as applicable:
- Python versions, implementation details, and ABI compatibility.
- Package installation, imports, and runtime behavior.
- C/C++ extensions and Rust/PyO3 extensions.
- Android native dependencies and toolchains.
- PEP 517/518 builds and build isolation.
- Wheel platform tags and compatibility.
- SSL, HTTP, networking packages, and system dependencies.
- Reproducible builds and real-environment tests.

### Chaquopy

Treat Chaquopy as its own Python runtime and Android integration target.
- Verify supported Python versions and ABI using Chaquopy's actual documentation and toolchain.
- Validate package availability, native extensions, Android libraries, and runtime behavior independently.
- Never assume an official CPython wheel, ABI, build result, or platform tag is automatically compatible with Chaquopy.
- Keep target-specific build and validation configuration separate where toolchains or compatibility rules differ.

Generic test utilities may be shared, but target-specific configuration, evidence, and results must remain distinguishable.

## 3. Current controlled WAF workflow

`.github/workflows/controlled-waf.yml` is currently a temporary, isolated test workflow. It is not the entire CPython project or a final product architecture.

Its future direction is to support controlled testing for both official CPython and Chaquopy. Test orchestration, fixtures, classifier inputs, and runtime-specific adapters should be decoupled so either target can be tested independently.

If the current workflow checks out a pinned DroidPy classifier SHA, that is only its current implementation detail. It does not make this project dependent on DroidPy or define its long-term target.

## 4. Boundaries with other projects

### DroidPy 2.0

DroidPy is a Python execution-environment product:
- DroidPy is the **hotel**.
- Python scripts are the **guests**.
- DroidPy prepares and manages the environment so scripts can use it without managing the hotel's internals.

That product identity belongs to DroidPy. It is not the identity or mission of this CPython repository.

### Frostwork

Frostwork is a separate project related to DroidPy 2.0's native package and compatibility needs. It has its own scope and responsibilities.

### Separation rules

Unless the user explicitly requests integration:
- Do not commit CPython changes into DroidPy or Frostwork.
- Do not modify another repository's workflows or source as an assumed part of a CPython task.
- Do not mistake a temporary test workflow for a product feature.
- Do not claim one repository's successful test proves another repository works.
- Do not transfer compatibility conclusions between Python runtimes without evidence.

## 5. Engineering and validation rules

1. Base compatibility claims on reproducible tests or authoritative documentation.
2. Distinguish language-level compatibility, Python ABI, wheel tags, Android API level, CPU architecture, and native-library compatibility.
3. A Linux wheel passing tests does not prove an Android wheel works.
4. A successful build does not prove successful installation.
5. A successful installation does not prove imports work.
6. A successful import does not prove real package functionality.
7. Inspect native binaries for architecture, ELF properties, linked libraries, and runtime requirements where relevant.
8. Verify third-party source, version, license, and redistribution terms before incorporating or distributing it.
9. Record Python version, target runtime, ABI, platform, build configuration, and exact test scope.
10. Never fabricate test results or describe unverified functionality as complete.
11. Distinguish synthetic test evidence from naturally observed traffic or production behavior.
12. Fail safely when required environment or compatibility information is missing.

## 6. Code quality

- Plan module, function, and responsibility boundaries before complex changes.
- Keep functions focused and interfaces explicit.
- Prefer incremental changes, early returns, and shallow control flow.
- Avoid oversized functions, unnecessary globals, duplicated logic, and tangled build/test responsibilities.
- Keep target-specific behavior explicit; do not hide incompatible assumptions behind a shared abstraction.
- Add focused regression tests for meaningful behavior changes.

## 7. GitHub and CI working agreement

- Work directly on `main`, unless the user explicitly requests another branch or workflow.
- Make one focused change at a time and commit it with a clear message.
- After committing, verify the actual GitHub file content and exact commit SHA.
- Run only one CI workflow at a time; do not overlap or duplicate runs.
- Wait for the specific run to finish and inspect its jobs, steps, and relevant logs.
- If CI fails, identify the cause, fix it, commit the fix, and wait for the new run.
- Never use an older successful run as proof that newer source passed.
- Do not claim a build, test, artifact, signature, or device test succeeded unless that exact result was inspected.

## 8. Scope guard

Before starting work, verify:
1. The repository is `Clarestelle/CPython`.
2. The task belongs to this project's mission.
3. It serves official CPython, Chaquopy, or shared infrastructure genuinely needed by both.
4. Any cross-repository change was explicitly requested.
5. The change does not silently redefine the project's identity or supported targets.

If a request belongs to DroidPy, Frostwork, or another project, keep it in that project's workstream. If the boundary is unclear, inspect context and ask one focused clarification rather than guessing or expanding scope.

Do not create unrelated features, migrate code across repositories, or broaden the mission independently.

## 9. Highest-priority rule

**The CPython project exists to build independent, verifiable technical capabilities for official CPython and Chaquopy.**

All architecture, code, tests, CI, documentation, and future planning must align with those two target environments.

DroidPy is the hotel; Python scripts are the guests. That is DroidPy's product metaphor, not this repository's mission. Frostwork is separate. The temporary WAF workflow is only one current workstream.

**Keep projects separate. Keep targets explicit. Verify before claiming. Do not drift without the user's direction.**
