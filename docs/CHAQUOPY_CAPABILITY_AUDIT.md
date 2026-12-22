# Chaquopy capability audit

## Decision

Official CPython 3.15.3 is the only product Python runtime.

Chaquopy is an upstream capability source, reference implementation, and optional build-time tooling source. It must not be shipped as a second interpreter merely to obtain a capability which can be implemented independently.

A Chaquopy feature is eligible for adoption only when it provides a concrete advantage over the current Official CPython Android integration, has a clear boundary from Chaquopy's interpreter, and passes compatibility, security, licensing, and device tests.

## Evaluation rules

For every candidate capability:

1. Identify the exact upstream feature and its versioned source/API.
2. Determine whether it is generic Android infrastructure, build-time tooling, a CPython-compatible package/build recipe, or an API coupled to Chaquopy's own interpreter.
3. Compare it with Official CPython 3.15.3 and the current JNI adapter; do not infer that a feature is missing merely because the current adapter has not implemented it yet.
4. Prefer a standalone implementation or reusable build tool when it does not pull in Chaquopy's interpreter or runtime libraries.
5. Record ABI, Android API, Python ABI, native dependencies, data layout, security implications, and all applicable licenses.
6. Require a focused test on the Official CPython runtime before switching production behavior.
7. Remove the old Chaquopy runtime path only after all adopted capabilities have replacements and the relevant tests pass.

## Initial capability inventory

| Capability | What Chaquopy provides | Relationship to its interpreter | Initial decision |
| --- | --- | --- | --- |
| Android Gradle integration | Gradle plugin, variant-aware configuration, packaging and build integration | Plugin is designed to package Chaquopy's Python runtime and its code | Study build techniques; do not apply the plugin to the product app as a second runtime |
| Java/Kotlin ↔ Python calls | Python, PyObject, Python.start, module lookup and object invocation APIs | Directly coupled to Chaquopy's process-scoped interpreter and object model | Do not reuse these runtime classes for Official CPython; use the existing JNI boundary and add neutral APIs only where needed |
| Python ↔ Java access | Python-side access to Android/Java APIs and Java object conversion | Uses Chaquopy's language bridge and runtime internals | Treat as a feature reference; implement equivalent access through a separately designed Official CPython bridge if required |
| Python package build/install | Gradle pip configuration can resolve and package pure-Python packages and supported native packages into an APK | Build output and binary compatibility are tied to Chaquopy's supported Python version, ABIs and packaging format | Evaluate package recipes and build methods individually; never assume a Chaquopy wheel is compatible with Official CPython |
| Native package coverage | Prebuilt Android packages and native extension support for documented package/version/ABI combinations | Native modules must match the relevant Python ABI and Android ABI; many artifacts are built for Chaquopy's distribution | Potentially valuable package-build reference; rebuild or independently verify each artifact for Official CPython |
| Static proxy generation | Build-time generation for Python classes which extend Java classes or are referenced directly from Java/Manifest | Depends on Chaquopy's generated proxy and runtime integration | Not directly portable; adopt only if the product needs the feature and an independent bridge can be designed |
| Python source/bytecode packaging | Build-time .pyc compilation, source inclusion controls and selective package extraction | Packaging conventions are specific to Chaquopy's build/runtime loader | Study performance and packaging ideas; design a compatible Official CPython asset/import strategy |
| Android platform integration | Android-aware startup and app integration, with runtime HOME/TMP paths and Java APIs | Some behavior is generic Android filesystem/process setup; some is interpreter-specific | Separate generic Android lifecycle/filesystem practices from calls into Chaquopy APIs |
| Runtime interpreter lifecycle | Process-scoped interpreter startup and API access | Chaquopy owns interpreter startup and does not expose an equivalent of this project's native CPython lifecycle | Do not make it the product lifecycle authority; preserve Official CPython's explicit JNI lifecycle |
| Standard library | A Python standard-library distribution with documented Android limitations | Bound to the Chaquopy Python distribution and build configuration | Do not copy it over Official CPython's standard library; compare module availability and Android patches as test references |

## Findings in this repository

### Current Official CPython implementation

- official-cpython-runtime embeds upstream Official CPython 3.15.3 through the CPython C API and JNI.
- OfficialCpythonNative.kt is the current Kotlin-to-native entry point.
- official_cpython_jni.c owns native initialization, execution and shutdown.
- The adapter currently supports arm64-v8a and x86_64.
- Its current public contract exposes initialization, source execution, output/error capture, exit status and shutdown.
- Current known adapter restrictions (including environment overrides and process-scoped finalization) must be treated as implementation gaps to assess, not as reasons to retain a second interpreter.

### Current Chaquopy implementation

- chaquopy-runtime applies the Chaquopy Gradle plugin 17.2.0.
- ChaquopyRuntime.initialize calls Python.start(AndroidPlatform(...)) and Python.getInstance().
- Execution uses PyObject and a Python function installed into __main__.
- shutdown releases this adapter's references but cannot stop the process-scoped Chaquopy interpreter.
- The current module and its instrumentation test therefore validate a second Python interpreter, not a generic Android service.
- app/build.gradle.kts currently creates official and chaquopy product flavors, and CI builds/releases both APKs. These are legacy product-structure decisions to migrate only after the capability inventory and replacement tests are complete.

### Version and compatibility observations

- The repository pins Official CPython 3.15.3.
- The repository pins Chaquopy 17.2.0 and configures Python 3.15.
- Chaquopy's 17.2.0 changelog records support for Python 3.15 beginning in 17.1.0 and describes its own runtime updates. Matching the major/minor Python version does not prove binary compatibility with the Official CPython 3.15.3 distribution.
- The current repository builds only arm64-v8a and x86_64; every candidate native library must be checked against both target ABIs, the Official CPython ABI, Android API requirements, ELF dependencies and 16 KB page-size requirements.

## Licensing and provenance gate

Chaquopy 17.2.0 is documented by its upstream project and Maven metadata as MIT-licensed. That does not automatically license every package, wheel, native library, generated file, or bundled dependency which may be obtained through its build system.

Before adopting any source or binary:

- record the exact upstream repository, release/tag, file or artifact coordinates, and SHA-256 where applicable;
- identify the license of the specific code or binary and all bundled/transitive components;
- preserve copyright and license notices and comply with redistribution/source obligations;
- verify whether the artifact was built against Chaquopy's Python ABI or can be rebuilt for Official CPython;
- do not copy binaries into the product based solely on a successful Gradle resolution or APK build.

## Upstream references

- [Chaquopy 17.2 Android/Gradle documentation](https://chaquo.com/chaquopy/doc/current/android.html)
- [Chaquopy upstream source repository](https://github.com/chaquo/chaquopy)
- [Chaquopy licensing](https://chaquo.com/chaquopy/license/)
- [Chaquopy 17.2 changelog](https://chaquo.com/chaquopy/doc/current/changelog.html)
- [Chaquopy runtime artifact 17.2.0 metadata](https://central.sonatype.com/artifact/com.chaquo.python.runtime/chaquopy)

## Next steps

1. Correct the top-level README and architecture diagram so they describe one product runtime and Chaquopy as a capability source only.
2. Audit the Chaquopy source/build components for independently reusable package-build recipes, Android bridge patterns, packaging techniques, and static-proxy alternatives.
3. Compare each candidate against Official CPython with explicit capability tests.
4. Move one proven capability at a time behind Official CPython-owned interfaces.
5. Only then remove the Chaquopy interpreter module, product flavor, second APK publishing, and Chaquopy-specific CI setup.
