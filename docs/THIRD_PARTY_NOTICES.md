# Third-party notices and license inventory

This document records the licensing baseline for upstream components currently known to be bundled or integrated. It is **not yet a complete redistribution clearance**: Gradle's resolved transitive dependency graph and the per-file license inventory for all CPython Android shared libraries still require automated collection and review.

## Official CPython 3.15.3

- Upstream: https://github.com/python/cpython/tree/v3.15.3
- Android binary source: https://www.python.org/ftp/python/3.15.3/
- Core license: Python Software Foundation License Version 2 (PSF-2.0).
- Required retained notice and full upstream license text: [LICENSE](../third_party/licenses/cpython-3.15.3/LICENSE).
- Redistribution condition to track: retain the PSF license and copyright notice; if distributing a derivative work based on or incorporating Python, include the brief summary of changes to Python required by the license.
- Important: the CPython source tree includes separately licensed incorporated components. The core PSF license is not a substitute for their individual notices. The full per-file/component inventory for the Android binary's lib*_python.so dependencies and standard-library payload remains a release-clearance task.

## OpenSSL 3.5.10

- Bundled binary evidence: `libcrypto_python.so` identifies itself as OpenSSL 3.5.10 (the binary reports build date 1 Dec 2026); `libssl_python.so` links to the same bundled crypto library.
- Upstream source: https://github.com/openssl/openssl/tree/openssl-3.5.10
- License: Apache License 2.0.
- Full upstream license text: [LICENSE.txt](../third_party/licenses/openssl-3.5.10/LICENSE.txt).
- The upstream tag is pinned to `openssl-3.5.10`; retain the Apache-2.0 license with the distributed binary.

## SQLite core

- Bundled binary evidence: `libsqlite3_python.so` is present in the official CPython 3.15.3 Android ARM64 distribution.
- Upstream license statement: SQLite core source code is Public Domain; the upstream notice distinguishes BSD-style build/configuration scripts that do not form part of the SQLite database engine build product.
- Pinned upstream notice source: https://github.com/sqlite/sqlite/blob/eb562fa8a74a3ab103dba49b5c0f923dc00ee350/LICENSE.md
- Retained notice: [LICENSE.md](../third_party/licenses/sqlite/LICENSE.md).
- The exact SQLite version embedded in this Android binary has not yet been independently established; no version is asserted here.

## FFmpeg 9.1

- Upstream: https://ffmpeg.org/
- Source archive: https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz
- Source archive SHA-256: 1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433.
- Upstream release signing-key fingerprint: FCF986EA15E6E293A5644F10B4322F04D67658D8.
- Intended profile: LGPL-2.1-or-later, dynamically linked shared libraries.
- Required upstream texts retained here:
  - [LICENSE.md](../third_party/licenses/ffmpeg-9.1/LICENSE.md)
  - [COPYING.LGPLv2.1](../third_party/licenses/ffmpeg-9.1/COPYING.LGPLv2.1)
  - [CREDITS](../third_party/licenses/ffmpeg-9.1/CREDITS)
- Build enforcement: scripts/build-ffmpeg-android.sh requires all three files, explicitly disables GPL, version-3, and nonfree configuration, and checks the generated config.h confirms those features are disabled. The build also uploads the corresponding exact source archive and provenance.
- FFmpeg's upstream legal guidance additionally calls for distribution of the exact corresponding source and build instructions, dynamic linking, and appropriate product-facing LGPL notices. The source/provenance artifact is produced by CI; product-facing notice placement and a stable public source-download location still require release integration.

## Build-time SBOM tooling

- CycloneDX Gradle plugin 3.6.1: Apache-2.0; upstream project: https://github.com/CycloneDX/cyclonedx-gradle-plugin. Its generated aggregate SBOM is retained as a CI artifact. The SBOM describes Gradle-resolved dependencies; it does not by itself inventory native CPython/FFmpeg archives or prove license compliance.

## Direct Gradle dependencies currently declared

| Component | Version | License status |
| --- | --- | --- |
| Android Gradle Plugin | 8.13.2 | Upstream license verification pending |
| Kotlin Gradle plugins | 2.2.21 | Upstream license verification pending |
| JUnit | 4.13.2 | Upstream license verification pending |
| AndroidX Test Core | 1.6.1 | Upstream license verification pending |
| AndroidX Test Runner | 1.6.2 | Upstream license verification pending |
| AndroidX Test JUnit Extension | 1.2.1 | Upstream license verification pending |
| UI Automator | 2.3.0 | Upstream license verification pending |
| Gson | 2.13.2 | Upstream license verification pending |

This list is only the directly declared set found in the Gradle build files and version catalog. It does not include transitive dependencies or Android SDK/NDK/CMake/Gradle distribution terms.

## Project-owned code license

- Original project-authored source code is licensed under **GNU GPL-3.0-or-later**; see the repository root [LICENSE](../LICENSE).
- The full GPLv3 text is also packaged in the Android APK at `assets/licenses/project/LICENSE`.
- The project license does not replace third-party licenses. PSF-2.0, LGPL-2.1-or-later, Apache-2.0, AndroidX, and all other upstream terms remain applicable to their respective components.
- Project-wide licensing does not by itself complete product-facing legal notices or corresponding-source delivery obligations. Those remain release-acceptance items below.

## Release acceptance still required

1. Generate a machine-readable SBOM from the actual resolved Gradle graph and packaged APK contents.
2. Enumerate all packaged native ELF files and map each to its upstream package, version, checksum, and license.
3. Extract and preserve every applicable CPython bundled-component notice, not only the top-level PSF license.
4. Verify all direct and transitive dependency licenses and redistribution obligations.
5. Include the applicable notices in the APK's user-accessible legal notices and in the release source/provenance artifacts.
6. Retain the exact source and build instructions for LGPL components and make the corresponding source available alongside each distributable binary.
7. Re-run the inventory whenever the CPython, FFmpeg, Android toolchain, Gradle, or dependency graph changes.
