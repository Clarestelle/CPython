# CPython

An Android Python runtime engineering project built around **upstream Official CPython 3.15.3**. The product direction is a single embedded CPython runtime, integrated directly with Android through Kotlin, the Android NDK, JNI, and the CPython C/Embedding APIs.

The app owns runtime setup and lifecycle, Python execution, environment management, package integration, native dependency compatibility, resource handling, and diagnostics. Python scripts should use a normally configured Python environment without having to assemble or manage the Android runtime themselves.

## Product architecture

- **One product interpreter:** upstream Official CPython 3.15.3 in embedded mode.
- **Project-owned integration:** Kotlin owns Android application and lifecycle responsibilities; C11/JNI owns the native CPython boundary.
- **Official platform interfaces first:** prefer CPython APIs, Android SDK/NDK, and JNI over adding another runtime framework.
- **Focused dependencies:** introduce external libraries only when a concrete technical benefit justifies their maintenance, security, compatibility, and licensing costs.
- **No parallel interpreter:** Chaquopy is not a product runtime, required dependency, or architectural foundation.

## Current modules

| Module | Responsibility |
| --- | --- |
| runtime-api | Runtime-neutral descriptors, configuration, execution contracts, and capabilities. |
| runtime-manager | Runtime lifecycle coordination without native implementation details. |
| official-cpython-runtime | Official CPython 3.15.3 embedding, standard-library deployment, and JNI bridge. |
| app | Android application host and integration boundary. |

The repository still contains a legacy \u0060chaquopy-runtime\u0060 module, product flavor, and related CI/build configuration during migration. They are transitional code only, not a second supported product target. They will be removed in isolated changes after each remaining behavior and test dependency has been accounted for.

## Runtime baseline

The Official CPython integration targets Android embedded mode and currently packages the upstream CPython 3.15.3 Android distributions for:

- \u0060arm64-v8a\u0060
- \u0060x86_64\u0060

The Android app packages the required native libraries and standard-library assets. Native initialization and execution cross the Kotlin/C boundary through JNI. A desktop-style system Python executable or system-wide pip installation is not assumed.

The exact archive sources, SHA-256 values, toolchain baseline, ABI requirements, 16 KB page-size checks, and redistribution obligations are documented in [ARCHITECTURE.md](ARCHITECTURE.md).

## Module boundaries

- \u0060runtime-api\u0060 contains platform- and runtime-neutral contracts.
- \u0060runtime-manager\u0060 coordinates lifecycle through those contracts.
- \u0060official-cpython-runtime\u0060 owns CPython initialization, native execution, output/error capture, and shutdown behavior.
- Android-facing code depends on stable module interfaces rather than CPython implementation details.

Keep modules independently testable. A change to one responsibility should not require unrelated modules to be rewritten.

## Third-party components and licensing

Official CPython is distributed under the Python Software Foundation License Version 2, with separate license review required for bundled components and native dependencies.

The legacy Chaquopy 17.2.0 integration currently present in the repository is documented upstream as MIT-licensed. That license does not cover every package, wheel, native library, or transitive component obtained through its build system. Chaquopy is not required by the intended product architecture and is scheduled for removal.

For every external source or binary retained in the product, record its exact origin, version, checksum where applicable, license, redistribution conditions, and compatibility with the Official CPython ABI and supported Android ABIs.

## Build and test

The project uses JDK 17 and Gradle 8.14.3.

\u0060\u0060\u0060shell
gradle :runtime-api:test :runtime-manager:test
gradle check
\u0060\u0060\u0060

During the migration period, the existing build configuration still contains legacy Chaquopy plugin/Python setup. That setup is not part of the intended runtime architecture and will be removed after the remaining build and test paths are migrated to Official CPython.
