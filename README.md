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

Future modules will separate official CPython embedding, Chaquopy integration, Android SDK, environment management, package management, native build tooling, and diagnostics.

## Build

Requires JDK 17 and Gradle 8.14.3.

```shell
gradle :runtime-api:test :runtime-manager:test
gradle check
```
