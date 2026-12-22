# CPython

An independent Android Python runtime engineering project targeting two distinct runtime families:

- **Official CPython** — embedded through the official CPython C API and JNI.
- **Chaquopy** — integrated through its own runtime adapter.

The targets share stable high-level contracts only. They do not share interpreter state, native ABI assumptions, or runtime-specific packaging.

## Current modules

| Module | Responsibility |
| --- | --- |
| runtime-api | Runtime-neutral descriptors, configuration, execution contracts, and capabilities. |
| runtime-manager | Runtime selection and lifecycle coordination; no native implementation details. |
| official-cpython-runtime | Official CPython 3.15.3 embedding, standard-library deployment, and JNI bridge. |
| chaquopy-runtime | Chaquopy 17.2 / Python 3.15 integration through an independent Runtime Adapter. |

Future modules will separate Android SDK, environment management, package management, native build tooling, and diagnostics.

## Third-party runtime licensing

- Chaquopy Gradle plugin and runtime: version 17.2.0, MIT License, published on Maven Central. Upstream source and licensing: https://github.com/chaquo/chaquopy and https://chaquo.com/chaquopy/license/.
- Chaquopy embeds Python 3.15 for Android. Its available modules and Android platform limitations are documented by the upstream project; package-specific native wheel licenses must be reviewed when packages are added.

## Build

Requires JDK 17 and Gradle 8.14.3. The Chaquopy adapter uses the Chaquopy 17.2.0 Gradle plugin and Python 3.15.

```shell
gradle :runtime-api:test :runtime-manager:test
gradle check
```
