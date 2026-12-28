# Architecture and module boundaries

## Design goal

A defect in one module should be isolated, tested, and repaired without destabilizing unrelated runtime components.

## Intended dependency direction

```text
Android SDK / host application
            |
      Runtime Manager
            |
        Runtime API
            |
 Official CPython Adapter
            |
       JNI / C11
            |
 CPython C / Embedding API
            |
 Official CPython 3.15.3
```

This is the intended product architecture: one embedded Official CPython interpreter and one project-owned Android integration path. The diagram describes module boundaries, not a claim that every planned runtime capability is already implemented.

## Module rules

1. runtime-api contains runtime-neutral contracts only. No Android, JNI, CPython headers, Chaquopy, pip, or concrete filesystem layout.
2. runtime-manager coordinates lifecycle and selection. It never calls native or vendor APIs directly.
3. The official CPython adapter owns interpreter initialization, configuration, GIL/thread handling, native loading, and finalization.
4. Official CPython is the only product runtime backend. No second interpreter adapter is part of the intended architecture.
5. Android-facing APIs depend on stable contracts, not concrete native implementation classes.
6. Package management and native build tooling remain separate, independently testable modules. The `package-manager` module owns Android wheel compatibility and safe wheel installation; it must not invoke a Python executable or shell subprocess.
7. Each module exposes the smallest practical public API and keeps implementation details internal.
8. Cross-module changes require contract tests.

## Implementation language policy

Choose the language that is native to the module's responsibility and officially supported by its platform or upstream project. Do not force a single language across the repository.

| Area | Preferred language | Boundary |
| --- | --- | --- |
| Android application, UI, and lifecycle | Kotlin | Android framework integration and app orchestration |
| Runtime API and Runtime Manager | Kotlin | Runtime-neutral contracts and lifecycle coordination only |
| Official CPython embedding and JNI bridge | C (C11-compatible) | CPython C API, native interpreter lifecycle, and JNI entry points |
| Optional external tooling | Use the tool's native language | Add only when a documented product requirement and maintenance case justify the dependency; it must not introduce another Python runtime |
| Android environment and package orchestration | Kotlin by default | Delegate Python-specific package behavior to Python tooling where appropriate |
| User scripts and Python packages | Python | Code executed by the embedded interpreter |
| Gradle project configuration | Kotlin DSL | Android and JVM module build configuration |
| Official CPython Android build orchestration | Upstream-supported Python build scripts | Use CPython's maintained Android build process rather than inventing a parallel toolchain |

### Language selection requirements

1. Prefer upstream-documented APIs, supported toolchains, and platform-native integration.
2. Do not introduce JNI, FFI, code generation, or an additional language solely for stylistic consistency.
3. Keep Official CPython as the only product interpreter; do not create a parallel runtime backend.
4. Keep CPython interpreter internals in the native runtime module; keep Android UI and lifecycle responsibilities in Kotlin.
5. Validate Android ABI, NDK/toolchain compatibility, Python ABI, native shared-library dependencies, and packaging boundaries independently.
6. Test each module in its natural language and add explicit integration tests at language or module boundaries.
7. Add C++ or another language only when a documented dependency or technical requirement justifies it; record the reason and its maintenance cost.
8. A language choice is not proof of implementation completeness. Build success, native loading, interpreter initialization, script execution, and package compatibility must be verified as separate stages.

## Official CPython on Android

Official CPython runs in embedded mode inside the Android application. The app packages the Android `libpython` build, required shared libraries, standard library, and application Python code. Native C code invokes the CPython embedding API through JNI; a standalone desktop-style Python executable or system-wide pip installation is not assumed.

Use the official CPython Android build process and its documented Android artifacts. Do not substitute desktop/Linux wheels or binaries for Android artifacts. Keep ABI-specific binaries and their provenance, version, license, and integrity metadata explicit.

## Official CPython Android artifact baseline

The initial Official CPython integration baseline is pinned to the upstream CPython 3.15.3 Android release (published 2026-12-08). Do not silently replace this artifact with a desktop build, a third-party fork, or an unverified mirror.

| Android ABI | Upstream archive | SHA-256 |
| --- | --- | --- |
| arm64-v8a | https://www.python.org/ftp/python/3.15.3/python-3.15.3-aarch64-linux-android.tar.gz | `d15c5fd798d5e159754a75ac7a20af3915a6204f2afa49fbc82b49eb367dbdeb` |
| x86_64 | https://www.python.org/ftp/python/3.15.3/python-3.15.3-x86_64-linux-android.tar.gz | `afa3a725a5ac5855b266d2da4e81b83971dcd85a064c42c5409943c2827d3350` |

The archive is an upstream Android embeddable distribution. Its `prefix` contains the headers, ABI-specific shared libraries, and standard-library files used by the Android application. The upstream CPython 3.15.3 Android Testbed maps the `aarch64-linux-android` triplet to Android `arm64-v8a` and `x86_64-linux-android` to `x86_64`.

The upstream CPython 3.15.3 Android build configuration specifies Android API level 24 by default and NDK `27.3.13750724`. Keep the app's minimum API level and the native build API baseline aligned unless a documented compatibility test justifies changing them. Preserve the upstream flexible-page-size linker configuration and validate 16 KB page-size compatibility for every packaged native library.

### Provenance, integrity, and licensing

1. Download Android runtime archives only from the pinned python.org release URLs above.
2. Verify the complete archive SHA-256 before extraction; fail the build on any mismatch, missing archive, or empty file.
3. Record the CPython release, archive URL, ABI, checksum, and upstream source tag `v3.15.3` in build provenance.
4. Preserve the upstream CPython license and copyright notices in the distributed application. CPython core is under the Python Software Foundation License Version 2; bundled components may have separate licenses and must be inventoried independently before redistribution.
5. If CPython source is modified, include the brief summary of changes required by PSF License Version 2.
6. Do not claim the embedded interpreter works based only on archive extraction or APK linking. Verify native loading, interpreter initialization, script execution, and ABI-specific device/emulator behavior separately.

The official upstream Android Testbed at CPython tag `v3.15.3` is the implementation reference for Gradle asset/JNI-library packaging, CMake linking, Kotlin asset extraction, and C/JNI interpreter startup. Adapt its responsibilities to this project's module boundaries; do not copy the testbed's test-runner UI or treat it as the product architecture.

## Status

Implemented: runtime-neutral contracts, synchronized lifecycle coordinator, Android application host, launcher icon resources, and focused unit tests. The Official CPython native runtime integration is present in the repository and has passed the currently configured build and focused emulator checks; that does not establish completion of package installation, full lifecycle behavior, or every device compatibility requirement.

The legacy second-runtime adapter, product flavor, Gradle plugin, and CI path have been removed. The app now builds and tests only the Official CPython runtime.


## Official CPython Runtime module

The `:official-cpython-runtime` Android library is the sole product Python backend. It depends on `:runtime-api`; it does not depend on `:runtime-manager`, DroidPy, or Frostwork. The Android app may register its factory with `:runtime-manager` at the application boundary.

The module follows the upstream CPython 3.15.3 Android Testbed packaging model:

- ABI-specific `libpython3.15.so` and `lib*_python.so` files are packaged under Android JNI library directories.
- The complete upstream `lib/python3.15` tree is packaged as Android assets and extracted into the app-private runtime home before interpreter initialization.
- C11 JNI code initializes the isolated interpreter with `PyConfig`, supplies explicit standard-library and site-packages search paths, executes source code, captures Python stdout/stderr, and returns an exit status.
- NDK `27.3.13750724`, CMake `3.22.1`, Android API 24 minimum, and flexible page-size linker support are pinned for this integration.

The native interpreter is process-scoped. `Py_FinalizeEx` is irreversible for this adapter, so after `shutdown()` the Official CPython backend cannot be initialized again in the same Android process; the app process must be restarted. This constraint is explicit rather than silently pretending that a finalized interpreter can be restarted.

The adapter currently rejects non-empty environment overrides and non-isolated configuration until their process-wide Android semantics are implemented and tested. PyPI resolution and dependency installation are implemented by the separate `package-manager` module and app package service; they are not capabilities of the runtime adapter itself. Package upgrades/removal, source-distribution builds, interactive stdin/REPL, and full application UI integration remain incomplete.

Before distributing the bundled upstream libraries, complete a per-file license inventory for all `lib*_python.so` dependencies and ship the required notices. A successful native build is not evidence that all third-party redistribution obligations have been met.

## Current implementation status

Implemented: Official CPython 3.15.3 Android library module, ABI-specific JNI library/asset packaging, C11 JNI initialization and source execution bridge, runtime contract adapter, and CI installation of the pinned NDK/CMake toolchain.

Still requiring runtime validation: physical-device loading and execution on supported Android ARM64 devices, standard-library cache behavior across cold starts and app upgrades, stdout/stderr capture, repeated execution, error propagation, shutdown behavior, and 16 KB page-size behavior on supported devices. The distributable APK is ARM64-only; CI explicitly rejects x86_64 APK contents. These are not claimed as passed by a successful compile or APK packaging check.

`OfficialCpythonRuntimeInstrumentedTest` exercises actual Android Instrumentation code for process initialization and competing initialization, standard/native module imports (`sqlite3`, `ssl`, `zlib`, `hashlib`), stdout output including Unicode and NUL characters, Kotlin host callbacks (including callbacks from a Python-created thread and callback failures), serialized concurrent execution with working-directory isolation, Python exceptions, `sys.exit()` handling and continued interpreter use, and cooperative cancellation. The CI workflow compiles the instrumentation APK with `:app:assembleDebugAndroidTest` but does not run it on an emulator or device; these test cases are therefore coverage in source, not passing runtime evidence. The pure-C exception-status helper is separately exercised on the CI host by `scripts/run-native-host-tests.sh`.
### Known execution-model limitations

These describe the current adapter and are not product guarantees:

- **Buffered output and no stdin:** `sys.stdout` and `sys.stderr` are replaced with in-memory `StringIO` objects for the entire interpreter. Output is returned only after the script finishes; live streaming and `input()` are not supported.
- **Serialized execution:** a process-wide lock protects execution because stdout/stderr replacement and `chdir` affect process-global state. Concurrent scripts do not execute in parallel.
- **Persistent namespace:** executions reuse the same `__main__` namespace. Variables and imported modules can persist between runs.
- **Cooperative cancellation only:** cancellation raises `KeyboardInterrupt` at a Python bytecode boundary. A script blocked inside native code, such as `time.sleep`, socket I/O, or a native extension, cannot be interrupted until that call returns.
- **Irreversible shutdown:** `shutdown()` waits for a running script and finalizes the interpreter. Reinitialization requires restarting the Android process.


## Android package-management foundation

The `package-manager` module provides a project-owned wheel installation foundation for the embedded Official CPython environment. It recognizes universal Python 3 wheels and PEP 738 Android wheels for the selected CPython version, Android ABI, and app minimum API level. Before installation it checks wheel metadata, filename tags, every listed file's SHA-256 and size in `RECORD`, ZIP path traversal, duplicate paths, and archive size limits. Installation stages files under the app-private runtime home and rolls back files created by a failed transaction.

The module also contains a PyPI JSON client, wheel selector, PEP 508 requirement and marker parsers, PEP 440 specifier handling, a dependency resolver, a wheel downloader with an archive cache, and `PythonPackageInstaller`. The app's `CpythonPackageService.installRequirement()` uses these components to resolve, download, verify, and install compatible wheels from PyPI. The package-manager stages have JVM unit tests, but CI does not exercise the live PyPI index or a real Android device; live network behavior and end-to-end device installation remain unvalidated. Existing-distribution upgrades and uninstall, and source-distribution builds, are not implemented. Source builds must be supplied as compatible Android wheels rather than relying on unsupported Android subprocess workflows.


## Independently versioned FFmpeg native component

The app includes a dedicated `:ffmpeg-runtime` Android library module. FFmpeg is built from its official signed source archive for `arm64-v8a` and packaged as versioned ELF shared libraries; no FFmpeg CLI executable is included in this library-only integration.

- Component version, source URL, SHA-256, release signing-key fingerprint, license profile, ABI, and Android API baseline are declared in `ffmpeg-runtime/ffmpeg.properties`.
- `scripts/build-ffmpeg-android.sh` reads that manifest, verifies both SHA-256 and the upstream PGP release signature, builds shared libraries with the pinned Android NDK, and validates output files and ELF architecture.
- The build keeps FFmpeg's versioned SONAME filenames rather than renaming them. CMake discovers the versioned libraries from the build output, so a supported FFmpeg update does not require editing JNI or CMake version constants.
- `:ffmpeg-runtime` owns the native bridge and library packaging. The application depends on this module; the CPython JNI bridge does not depend on FFmpeg implementation details.
- The current bridge exposes runtime/library version information only. Python-facing media operations and their tests are a separate integration stage; packaging the libraries alone is not represented as a completed Python media API.
- The configured build profile is LGPL-only: GPL and nonfree components are not enabled, and optional external libraries are not auto-detected. The exact source archive and build provenance are retained under the CI build directory for corresponding-source distribution review.

A successful FFmpeg compilation is not sufficient for release acceptance. Verify all six shared libraries, ELF architecture, SONAME/DT_NEEDED closure, 16 KB page alignment, APK inclusion, runtime loading, and media-operation integration independently. Any FFmpeg version update must update the manifest's source URL and checksum and pass the same checks without changing the public Kotlin API.
