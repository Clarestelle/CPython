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

## Status

Implemented: runtime-neutral contracts, synchronized lifecycle coordinator, and focused unit tests.

Not implemented yet: native CPython binaries, NDK/CMake build, JNI methods, embedded interpreter, Chaquopy integration, Android SDK packaging, or pip/package installation.
