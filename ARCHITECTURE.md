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
         /       \
Official CPython  Chaquopy
    adapter        adapter
        |             |
 CPython C API    Chaquopy API
        |             |
       JNI       Chaquopy bridge
```

This is the target architecture, not a claim that the adapters are already implemented.

## Module rules

1. runtime-api contains runtime-neutral contracts only. No Android, JNI, CPython headers, Chaquopy, pip, or concrete filesystem layout.
2. runtime-manager coordinates lifecycle and selection. It never calls native or vendor APIs directly.
3. The official CPython adapter owns interpreter initialization, configuration, GIL/thread handling, native loading, and finalization.
4. The Chaquopy adapter owns Chaquopy-specific setup and calls. It never controls the official CPython interpreter.
5. Android-facing APIs depend on stable contracts, not concrete native implementation classes.
6. Package management and native build tooling remain separate, independently testable modules.
7. Each module exposes the smallest practical public API and keeps implementation details internal.
8. Cross-module changes require contract tests.

## Implementation language policy

Choose the language that is native to the module's responsibility and officially supported by its platform or upstream project. Do not force a single language across the repository.

| Area | Preferred language | Boundary |
| --- | --- | --- |
| Android application, UI, and lifecycle | Kotlin | Android framework integration and app orchestration |
| Runtime API and Runtime Manager | Kotlin | Runtime-neutral contracts and lifecycle coordination only |
| Official CPython embedding and JNI bridge | C (C11-compatible) | CPython C API, native interpreter lifecycle, and JNI entry points |
| Chaquopy adapter | Kotlin or Java | Chaquopy's documented Android integration; isolated from Official CPython |
| Android environment and package orchestration | Kotlin by default | Delegate Python-specific package behavior to Python tooling where appropriate |
| User scripts and Python packages | Python | Code executed by the embedded interpreter |
| Gradle project configuration | Kotlin DSL | Android and JVM module build configuration |
| Official CPython Android build orchestration | Upstream-supported Python build scripts | Use CPython's maintained Android build process rather than inventing a parallel toolchain |

### Language selection requirements

1. Prefer upstream-documented APIs, supported toolchains, and platform-native integration.
2. Do not introduce JNI, FFI, code generation, or an additional language solely for stylistic consistency.
3. Keep Official CPython and Chaquopy as independent Runtime implementations. Neither backend may depend on or control the other's implementation.
4. Keep CPython interpreter internals in the native runtime module; keep Android UI and lifecycle responsibilities in Kotlin.
5. Validate Android ABI, NDK/toolchain compatibility, Python ABI, native shared-library dependencies, and packaging boundaries independently.
6. Test each module in its natural language and add explicit integration tests at language or module boundaries.
7. Add C++ or another language only when a documented dependency or technical requirement justifies it; record the reason and its maintenance cost.
8. A language choice is not proof of implementation completeness. Build success, native loading, interpreter initialization, script execution, and package compatibility must be verified as separate stages.

## Official CPython on Android

Official CPython runs in embedded mode inside the Android application. The app packages the Android `libpython` build, required shared libraries, standard library, and application Python code. Native C code invokes the CPython embedding API through JNI; a standalone desktop-style Python executable or system-wide pip installation is not assumed.

Use the official CPython Android build process and its documented Android artifacts. Do not substitute desktop/Linux wheels or binaries for Android artifacts. Keep ABI-specific binaries and their provenance, version, license, and integrity metadata explicit.

## Status

Implemented: runtime-neutral contracts, synchronized lifecycle coordinator, Android application host, launcher icon resources, and focused unit tests.

Not implemented yet: native CPython binaries, NDK/CMake integration, JNI methods, embedded interpreter, Chaquopy integration, Android environment packaging, or pip/package installation.
