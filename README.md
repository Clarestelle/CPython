# Crawler Real-Response Capture

A temporary, isolated CPython project for collecting sanitized raw HTTP response evidence for DroidPy's crawler classifier.

## Scope

- Collect HTTP status, an allowlisted subset of response headers, a minimal body excerpt, and SHA-256 of the complete response body.
- Accept only explicitly configured `vendor_demo`, `own_site`, or `own_capture` sources.
- Never use browser DOM, synthesize challenge pages, or intentionally trigger anti-bot challenges.
- A `block` sample is valid only when naturally encountered during ordinary use and accompanied by provenance; the collector must not manufacture one.
- Emit candidate samples and an evaluation report as CI artifacts. Do not write to the DroidPy repository automatically.

The collector is intentionally isolated from DroidPy's classifier implementation. Classification/evaluation must use the exact current DroidPy code and must not alter it.

## Status

Bootstrap only. No real responses have been collected yet. Do not mark real-sample coverage complete until genuine captures are evaluated and false positives are zero.

## License

No license grant is made by this repository at this stage. Do not redistribute or reuse the source until a license is explicitly selected and documented.
