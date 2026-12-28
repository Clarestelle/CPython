# CPython

An Android Python runtime engineering project built around **upstream Official CPython 3.15.3**. The product direction is a single embedded CPython runtime, integrated directly with Android through Kotlin, the Android NDK, JNI, and the CPython C/Embedding APIs.

The app owns runtime setup and lifecycle, Python execution, environment management, package integration, native dependency compatibility, resource handling, and diagnostics. Python scripts should use a normally configured Python environment without having to assemble or manage the Android runtime themselves.

## Product architecture

- **One product interpreter:** upstream Official CPython 3.15.3 in embedded mode.
- **Project-owned integration:** Kotlin owns Android application and lifecycle responsibilities; C11/JNI owns the native CPython boundary.
- **Official platform interfaces first:** prefer CPython APIs, Android SDK/NDK, and JNI over adding another runtime framework.
- **Focused dependencies:** introduce external libraries only when a concrete technical benefit justifies their maintenance, security, compatibility, and licensing costs.
- **Single runtime:** the app embeds and manages Official CPython directly.

## Current modules

| Module | Responsibility |
| --- | --- |
| runtime-api | Runtime-neutral descriptors, configuration, execution contracts, and capabilities. |
| runtime-manager | Runtime lifecycle coordination without native implementation details. |
| official-cpython-runtime | Official CPython 3.15.3 embedding, standard-library deployment, and JNI bridge. |
| package-manager | Android wheel compatibility validation, PyPI dependency resolution, wheel download, and transactional installation. |
| app | Android application host and integration boundary. |

The product build has one application variant and one embedded Python interpreter. There is no parallel Python runtime module or runtime-specific APK flavor.

## Runtime baseline

The Official CPython integration targets Android embedded mode and currently packages the upstream CPython 3.15.3 Android distributions for:

- `arm64-v8a` (the only ABI included in distributable APKs; CI rejects x86_64 APK contents)

The Android app packages the required native libraries and standard-library assets. Native initialization and execution cross the Kotlin/C boundary through JNI. A desktop-style system Python executable or system-wide pip installation is not assumed.

The exact archive sources, SHA-256 values, toolchain baseline, ABI requirements, 16 KB page-size checks, and redistribution obligations are documented in [ARCHITECTURE.md](ARCHITECTURE.md).

## Module boundaries

- `runtime-api` contains platform- and runtime-neutral contracts.
- `runtime-manager` coordinates lifecycle through those contracts.
- `official-cpython-runtime` owns CPython initialization, native execution, output/error capture, and shutdown behavior.
- Android-facing code depends on stable module interfaces rather than CPython implementation details.
- `package-manager` validates Android wheel tags and wheel integrity, resolves PyPI dependencies, downloads compatible wheels, and installs them transactionally into the app-private runtime home (JVM-tested; live PyPI/device installation not yet validated). Upgrade, uninstall, and source-distribution builds remain follow-up work.

Keep modules independently testable. A change to one responsibility should not require unrelated modules to be rewritten.

## Project license

Unless a source file states otherwise, original project-authored source code in this repository is licensed under **GNU GPL-3.0-or-later**. The complete license text is available in [LICENSE](LICENSE) and is bundled in the Android APK at `assets/licenses/project/LICENSE`.

This project license does not replace or relicense third-party components. Official CPython, FFmpeg, Gradle plugins, AndroidX libraries, and all other external components remain under their respective licenses and notices listed in [docs/THIRD_PARTY_NOTICES.md](docs/THIRD_PARTY_NOTICES.md). Their compatibility and redistribution obligations must be assessed independently.

## Third-party components and licensing

The repository's upstream license texts and current component-level licensing baseline are tracked in [docs/THIRD_PARTY_NOTICES.md](docs/THIRD_PARTY_NOTICES.md). This inventory is intentionally marked partial until all transitive Gradle artifacts and every bundled native/shared-library component have been enumerated and verified.

Official CPython is distributed under the Python Software Foundation License Version 2, with separate license review required for bundled components and native dependencies.

For every external source or binary retained in the product, record its exact origin, version, checksum where applicable, license, redistribution conditions, and compatibility with the Official CPython ABI and supported Android ABIs.

## Build and test

The project uses JDK 17 and Gradle 8.14.3.

```shell
gradle :runtime-api:test :runtime-manager:test
gradle check
```

The Android build and instrumentation workflow target only the Official CPython runtime.
