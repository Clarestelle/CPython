# Chaquopy capability audit

## Decision

Official CPython 3.15.3 is the sole product Python runtime and the only runtime implementation to optimize for.

The project should prefer capabilities it owns and can maintain directly: upstream CPython C/Embedding APIs, Android NDK/JNI, Kotlin for Android integration, and focused native modules written within this repository. Use official platform interfaces directly rather than assembling multiple frameworks around the same responsibility.

Chaquopy is not a product dependency, runtime target, required capability source, or architectural foundation. It may be consulted as optional comparison material when a concrete question warrants it, but no feature, API, build plugin, or binary should be adopted merely because Chaquopy provides it. If an in-house implementation using official CPython and Android APIs is the more suitable solution, choose that solution and do not retain Chaquopy for convenience.

Self-implementation is not an instruction to recreate mature platform primitives or blindly write everything from scratch. A third-party library is acceptable only when it solves a concrete need materially better than a focused in-house implementation, has a clear maintenance and security benefit, and passes compatibility, provenance, and licensing review.

## Evaluation rules

For every new capability or dependency:

1. Start from the product requirement and Official CPython 3.15.3 / Android platform documentation, not from a framework feature list.
2. Check whether the required behavior already exists in CPython, the Android SDK, NDK, JNI, Kotlin, or the project's current modules.
3. Prefer a small, project-owned implementation with a narrow interface when it is practical to build, test, and maintain.
4. Introduce a third-party library only when its concrete benefit outweighs the added dependency, integration surface, update burden, security exposure, and licensing obligations.
5. Treat Chaquopy solely as historical comparison material; the product does not depend on its plugin, runtime, binaries, or build setup.
6. Record ABI, Android API, Python ABI, native dependencies, data layout, security implications, provenance, version, maintenance status, and all applicable licenses for every external component.
7. Require focused tests against Official CPython and the Android integration boundary before enabling production behavior.
8. Remove obsolete second-runtime code and build paths in isolated changes after checking that no retained product behavior depends on them.

## Initial capability inventory

| Capability | What Chaquopy provides | Relationship to its interpreter | Initial decision |
| --- | --- | --- | --- |
| Android Gradle integration | Gradle plugin, variant-aware configuration, packaging and build integration | Plugin is designed to package Chaquopy's Python runtime and its code | Optional comparison only; prefer the project's existing Android Gradle configuration and official Android build tools |
| Java/Kotlin ↔ Python calls | Python, PyObject, Python.start, module lookup and object invocation APIs | Directly coupled to Chaquopy's process-scoped interpreter and object model | Do not reuse these runtime classes for Official CPython; use the existing JNI boundary and add neutral APIs only where needed |
| Python ↔ Java access | Python-side access to Android/Java APIs and Java object conversion | Uses Chaquopy's language bridge and runtime internals | Do not port its bridge; design and own only the JNI/CPython interfaces actually required by product use cases |
| Python package build/install | Gradle pip configuration can resolve and package pure-Python packages and supported native packages into an APK | Build output and binary compatibility are tied to Chaquopy's supported Python version, ABIs and packaging format | Build a CPython-owned package workflow around the official Python ABI; use external build tools only where they demonstrably reduce risk or maintenance |
| Native package coverage | Prebuilt Android packages and native extension support for documented package/version/ABI combinations | Native modules must match the relevant Python ABI and Android ABI; many artifacts are built for Chaquopy's distribution | Do not reuse Chaquopy binaries; build or verify native extensions against the project's exact Official CPython ABI and Android toolchain |
| Static proxy generation | Build-time generation for Python classes which extend Java classes or are referenced directly from Java/Manifest | Depends on Chaquopy's generated proxy and runtime integration | Do not add a proxy generator preemptively; implement a narrowly scoped JNI bridge only if a verified product requirement needs it |
| Python source/bytecode packaging | Build-time .pyc compilation, source inclusion controls and selective package extraction | Packaging conventions are specific to Chaquopy's build/runtime loader | Own the Official CPython asset/import layout; compare external approaches only to validate measurable packaging or startup trade-offs |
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

### Removed legacy Chaquopy implementation (historical record)

- The former module applied Chaquopy Gradle Plugin 17.2.0 and launched a separate process-scoped interpreter.
- Its adapter used `Python.start(AndroidPlatform(...))`, `Python.getInstance()`, and `PyObject` execution.
- Its instrumentation test validated that second interpreter, not a generic Android service.
- The module, plugin alias, product flavor, second APK pipeline, and Chaquopy-specific CI setup have now been removed. Official CPython is the only product runtime.

### Version and compatibility observations

- The repository pins Official CPython 3.15.3.
- The removed legacy integration used Chaquopy 17.2.0 and configured Python 3.15; this is historical information only.
- Chaquopy's 17.2.0 changelog records support for Python 3.15 beginning in 17.1.0 and describes its own runtime updates. Matching the major/minor Python version does not prove binary compatibility with the Official CPython 3.15.3 distribution.
- The current repository builds only arm64-v8a and x86_64; every candidate native library must be checked against both target ABIs, the Official CPython ABI, Android API requirements, ELF dependencies and 16 KB page-size requirements.

## Licensing and provenance gate

The former Chaquopy 17.2.0 integration was documented by its upstream project and Maven metadata as MIT-licensed. This historical note does not imply that Chaquopy code or binaries remain in the product, and that license did not automatically cover every package, wheel, native library, generated file, or bundled dependency obtained through its build system.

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

## Migration result

The second interpreter and its build path have been removed from the product. The app now has one Official CPython application variant, one APK build number per successful main-branch release, and one Official CPython instrumentation target.

The capability inventory above is retained only as a historical comparison record. It does not authorize reintroducing Chaquopy or its runtime artifacts. Any future external dependency must pass the project's independent technical, provenance, compatibility, security, and licensing review.
