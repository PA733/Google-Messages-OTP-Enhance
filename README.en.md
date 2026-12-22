# Messages OTP Enhance

[中文](README.md) | English

An Android (LSPosed) module that extends Google Messages verification code (OTP) recognition rules to handle Chinese and other non-English OTP SMS messages that native rules miss.

<p align="center">
  <img src="./docs/assets/screenshot-bochk.jpg" width="48%" align="top" alt="BOCHK notification with a button to copy the latest verification code">
  <img src="./docs/assets/screenshot-hypergryph.jpg" width="48%" align="top" alt="Hypergryph notification with a button to copy the verification code">
</p>

## Table of Contents

- [Overview](#overview)
- [Features](#features)
- [Getting Started](#getting-started)
  - [Requirements](#requirements)
  - [Build & Install](#build--install)
  - [Minimal Runnable Example](#minimal-runnable-example)
- [Project Structure](#project-structure)
- [Configuration & Commands](#configuration--commands)
  - [Gradle Build & Test Tasks](#gradle-build--test-tasks)
  - [Utility Scripts & CLI Arguments](#utility-scripts--cli-arguments)
  - [Environment Variables](#environment-variables)
  - [Module Scopes & Rule Profiles](#module-scopes--rule-profiles)
- [Technical Documentation](#technical-documentation)
- [Contributing & License](#contributing--license)

## Overview

**Messages OTP Enhance** (`com.ypemc.messagesotpenhance`) is an Android Xposed module built on `libxposed API 102` for LSPosed users running Google Messages, adding Chinese and multilingual SMS verification code matching rules. The repository also includes an optional standalone vocabulary plugin, **OTPHelperPlugin** (`com.ypemc.messagesotpenhance.otphelper`).

The module only extends OTP pattern recognition rules: in-app copy actions are provided by Google Messages, and notification copy suggestions are provided by Android and Android System Intelligence (ASI). All recognition runs offline.

## Features

- **In-app and notification multilingual rule extension**: Dynamically locates and caches the Google Messages rule loader via DexKit, prepending multilingual patterns in memory while falling back to native rules when unmatched; for notifications, supports Android 12L–16 (ExtServices and standalone ASI) as well as Android 17 (`system_server` + ASI PCC), covering Simplified/Traditional Chinese and up to 8-digit codes with leading zeros preserved, while avoiding duplicate suggestions and ambiguous multi-code selections.
- **Pluggable rule profiles with live switching**: Ships with `2FHey` (default, adapted from a pinned 2FHey vocabulary and extended for Chinese full-width separators, Traditional Chinese, leading-code layouts, Japanese, Korean, Arabic, etc.) and `Google Messages` (native rules only), and supports loading declarative vocabularies (`otp-language/1` protocol) over Android `Messenger` IPC from the standalone `OTPHelper` plugin.
- **Zero Android permissions**: Neither APK requests any Android permissions or accesses the network.

## Getting Started

### Requirements

**Device Runtime Requirements:**

- Android 12L to Android 17 (API 32–37, `minSdk 32`, `targetSdk 37`)
- LSPosed framework supporting `libxposed API 102` (including static scopes and `RemotePreferences`)
- Google Messages (`com.google.android.apps.messaging`)
- For notification copy suggestions (primary user profile required):
  - **Android 12L–16 (API 32–36)**: Supports ExtServices (`android.ext.services` / `com.google.android.ext.services`) and standalone Android System Intelligence (`com.google.android.as`)
  - **Android 17 (API 37)**: Attaches to ASI's PCC process via `system_server` with no ASI version restriction; each time PCC starts, DexKit dynamically locates the required classes and methods, falling back to system suggestions if no unique match is found or runtime types mismatch (see [docs/asi-extraction.md](docs/asi-extraction.md) and [docs/asi-pcc.md](docs/asi-pcc.md))

**Build Environment Requirements:**

- JDK 17 or 21 (the included Gradle Wrapper uses Gradle `9.5.0` with Android Gradle Plugin `9.2.1`)
- Android SDK Platform `37` and Build-Tools `37.0.0`
- Android NDK `29.0.14206865` and CMake `3.31.6` (`CMakeLists.txt` requires `3.28+`)
- Python `3.11+` (for vocabulary checks, signing, and device verification scripts)
- JDK 25 (optional, required only when signing or verifying API 37 v3.2 hybrid signatures via `tools/hybrid_sign.py`)

### Build & Install

To install prebuilt releases, download the signed `MessagesOTPEnhance.apk` (and optionally `OTPHelperPlugin.apk`) from [GitHub Releases](https://github.com/PA733/Google-Messages-OTP-Enhance/releases).

To build from source:

```sh
# 1. Clone the repository
git clone https://github.com/PA733/Google-Messages-OTP-Enhance.git
cd Google-Messages-OTP-Enhance

# 2. Set the Android SDK location
export ANDROID_HOME="$HOME/Android/Sdk"

# 3. Verify that generated 2FHey constants match the pinned vocabulary
python3 tools/import_2fhey.py --check

# 4. Run unit tests, lint checks, and build unsigned release APKs
./gradlew test lintRelease assembleRelease
(cd otphelper-plugin && ./gradlew test lintRelease assembleRelease)
```

Unsigned release outputs are written to:

- Main module: `app/build/outputs/apk/release/app-release-unsigned.apk`
- Optional plugin: `otphelper-plugin/app/build/outputs/apk/release/app-release-unsigned.apk`

### Minimal Runnable Example

Build a debug-signed APK without configuring release keystores, run the unit tests, and install the module onto a connected device via ADB:

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
./gradlew :app:test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Enable the module on the device:

1. In LSPosed Manager, enable **Messages OTP Enhance** and select **Google Messages** (`com.google.android.apps.messaging`) in its scope. Keep only this scope if you only need in-app recognition.
2. Force-stop and reopen Google Messages (required on initial activation or after updating the module).
3. Open **Messages OTP Enhance** from the launcher or LSPosed module settings and verify that **2FHey** (Default) is selected. Newly received messages will now use the extended rules.
4. *(Optional) Enable the OTPHelper plugin*: Build and install `otphelper-plugin` (e.g., `(cd otphelper-plugin && ./gradlew assembleDebug) && adb install -r otphelper-plugin/app/build/outputs/apk/debug/app-debug.apk`). It does not require an LSPosed scope; open the main module's settings and select **OTPHelper** to fetch and cache its vocabulary.
5. *(Optional) Enable notification copy suggestions*:
   - **Android 12L–16 (API 32–36)**: Also enable the notification assistant scope used by your device in LSPosed—ExtServices (`android.ext.services` or `com.google.android.ext.services`) or standalone ASI (`com.google.android.as`); do not select `system`. Restart the target process or reboot the device.
   - **Android 17 (API 37)**: Also enable **System Framework** (`system`) in LSPosed (do not select SystemUI, ExtServices, or ASI) and **perform a full device reboot** (required after installation, update, or re-signing; a soft zygote restart may leave the LSPosed settings service unbound).
   - Notification suggestions activate automatically with live switching whenever runtime requirements are met and `2FHey` or `OTPHelper` is selected—no separate toggle is needed. If only notification scope(s) are enabled, Google Messages keeps its original in-app rules.

## Project Structure

```text
.
├── app/                          # Main module project (com.ypemc.messagesotpenhance)
│   ├── build.gradle              # Module build config & dependencies (libxposed, DexKit, Dobby, FlatBuffers)
│   └── src/
│       ├── main/java/...         # Google Messages rule injection, settings UI, plugin client, ExtServices & ASI PCC adapters
│       ├── main/cpp/             # libotphook.so native layer (statically linked LSPlant, xDL, and Dobby)
│       ├── main/res/             # Themes and UI strings across 21 locales
│       ├── main/resources/META-INF/xposed/ # libxposed API 102 metadata and static scopes (scope.list)
│       └── test/                 # JVM unit tests and multilingual test corpus (languages.tsv)
├── otphelper-plugin/             # Standalone vocabulary plugin (com.ypemc.messagesotpenhance.otphelper, AGPL-3.0-only)
│   ├── app/src/main/java/...     # RulesService (read-only Android Messenger vocabulary service)
│   ├── app/src/main/res/raw/     # otphelper.txt (static otp-language/1 vocabulary)
│   └── README.md                 # Plugin build guide and IPC protocol specification (in Chinese)
├── third_party/                  # Vendored third-party sources and keyword data
│   ├── 2fhey/                    # Pinned SoFriendly/2fhey keyword bundle (CC0 1.0)
│   ├── lsplant/                  # LSPosed/LSPlant source snapshot (LGPL-3.0, adapted for NDK 29 / CMake)
│   └── xdl/                      # hexhacking/xDL source snapshot (MIT)
├── tools/                        # Code generation, hybrid signing, source archiving, and isolated ART verification
│   ├── import_2fhey.py           # Offline generator for TwoFHeyData.java from third_party/2fhey
│   ├── hybrid_sign.py            # Signs release APKs with existing API 32–36 v3 & API 37 v3.2 hybrid keys
│   ├── package_sources.py        # Packages allowlisted source archives and generates dist/SHA256SUMS
│   ├── compat/                   # Isolated ART compatibility checker across Google Messages APK versions
│   └── asi/                      # Isolated ART harness for Android 12L–17 ASI / ExtServices classification & LSPlant hooks
├── docs/                         # Technical analyses on ASI routing/extraction, PCC loading, Gboard autofill, and validation
├── Google-Messages-OTP.md        # Device-level analysis of missed Chinese OTPs in Google Messages (in Chinese)
├── otp-test-cases.csv            # 48 synthetic positive and negative OTP test samples
├── LICENSE                       # MIT License for the main module and other first-party files
└── NOTICE.md                     # Third-party attributions and license notices
```

## Configuration & Commands

### Gradle Build & Test Tasks

| Command | Description |
|---|---|
| `./gradlew test` | Run main module JVM unit tests (rule extension, ASI model assembly, request guard, locators) |
| `./gradlew lintRelease` | Run Android Lint on the main module release variant |
| `./gradlew assembleDebug` | Build debug-signed main module APK at `app/build/outputs/apk/debug/app-debug.apk` |
| `./gradlew assembleRelease` | Build unsigned release main module APK at `app/build/outputs/apk/release/app-release-unsigned.apk` |
| `(cd otphelper-plugin && ./gradlew test lintRelease assembleRelease)` | Run plugin contract tests, lint checks, and build unsigned plugin release APK |

### Utility Scripts & CLI Arguments

```sh
# Regenerate app/.../TwoFHeyData.java offline; pass --check to verify it is up to date without writing
python3 tools/import_2fhey.py [--check]

# Sign both release APKs into dist/ using existing local hybrid signing keys (prompts for password in TTY)
# --verify: Verify API 32–36 v3 and API 37 v3.2 signatures and lineages on dist/*.apk
# --interactive-wait: Validate keystore password first, then wait for Enter before signing built artifacts
python3 tools/hybrid_sign.py [--verify | --interactive-wait]

# Create allowlisted dist/MessagesOTPEnhance-source.zip, dist/OTPHelperPlugin-source.zip, and dist/SHA256SUMS
python3 tools/package_sources.py

# Verify local Google Messages base APK certificates (--verify-only), or test rule loader compatibility in an isolated ART VM over ADB (no root required)
python3 tools/compat/check.py (--verify-only | -s SERIAL) [--module dist/MessagesOTPEnhance.apk] /path/to/messages/*.apk

# Exercise ASI / ExtServices rule supplementation and LSPlant native hooks in an isolated ART VM on an Android 12L–17 device over ADB
# Defaults to debug APK; --release tests the unsigned release APK
# --scan-only [installed|factory]: Check the installed or factory ASI APK with DexKit without executing ASI code
# --ext: Run synthetic regression checks against the ExtServices assistant adapter (mutually exclusive with --scan-only)
python3 tools/asi/check.py -s SERIAL [--release] [--scan-only [installed|factory] | --ext]
```

### Environment Variables

| Variable | Used By | Default / Fallback | Description |
|---|---|---|---|
| `ANDROID_HOME` | Gradle, `tools/hybrid_sign.py`, `tools/compat/check.py`, `tools/asi/check.py` | `~/Android/Sdk` in `hybrid_sign.py`; required explicitly by other scripts | Android SDK root directory (must include `platforms/android-37` and `build-tools/37.0.0`) |
| `JAVA_HOME` | Gradle, Python scripts | `java` on `PATH` | JDK 17 or 21 installation path for builds |
| `GRADLE_USER_HOME` | Gradle, `tools/asi/check.py` | `~/.gradle` | Gradle cache directory (`asi/check.py` resolves `libxposed:api:102.0.0` from here) |
| `SIGNING_JAVA_HOME` | `tools/hybrid_sign.py`, `tools/compat/check.py` | `~/.jdks/*25*`, then `JAVA_HOME` | JDK 25 path with ML-DSA support for v3.2 hybrid signing and verification |
| `KEYGUARD_BASE_KEYSTORE` | `tools/hybrid_sign.py` | `~/.android/keystores/keyguard-shortcuts.p12` | Base v3 PKCS#12 keystore path |
| `KEYGUARD_BASE_ALIAS` | `tools/hybrid_sign.py` | `keyguard-shortcuts` | Key alias in the base keystore |
| `KEYGUARD_HYBRID_DIR` | `tools/hybrid_sign.py` | `~/.android/keystores/keyguard-shortcuts-hybrid` | Directory containing `hybrid.p12` (`classical` and `pqc` aliases) and matching `.lineage` files |

### Module Scopes & Rule Profiles

**LSPosed Static Scopes (`app/src/main/resources/META-INF/xposed/scope.list`):**

- `com.google.android.apps.messaging`: Targets the main Google Messages process and `:rcs` process for in-app OTP recognition.
- `system`: Optional (Android 17 / API 37 only); targets `system_server` to mount the module into ASI's PCC process on bind and deliver compiled rule models over an anonymous Binder channel.
- `android.ext.services` / `com.google.android.ext.services`: Optional (Android 12L–16 / API 32–36); targets the AOSP / Google ExtServices notification assistant.
- `com.google.android.as`: Optional (Android 12L–16 / API 32–36); targets standalone ASI as the notification assistant.

**Available Rule Profiles:**

| Profile | In-App Behavior (Google Messages) | Notification Behavior (with notification scope enabled) |
|---|---|---|
| **2FHey** (Default) | Tries extended multilingual rules first, then falls back to Google Messages native rules | Supplies a copy suggestion via 2FHey rules when the system offers none and slots remain |
| **Google Messages** (shown as **Original rules only** when only notification scope is enabled) | Uses only the original Google Messages rules without modifying native config | Disables extra recognition and keeps system suggestions only |
| **OTPHelper** (Plugin) | Tries the plugin's vocabulary and exclusions (e.g., invoice verification labels), then falls back to native rules | Supplies a copy suggestion using the saved plugin vocabulary when the system offers none |

> For developing compatible third-party vocabulary plugins, see the `com.ypemc.messagesotpenhance.action.LANGUAGE_RULES` IPC specification in [otphelper-plugin/README.md](otphelper-plugin/README.md).

## Technical Documentation

Note: The in-repository engineering notes below are currently written in Chinese.

- Google Messages native recognition analysis & multi-version loader compatibility: [Google-Messages-OTP.md](Google-Messages-OTP.md), [tools/compat/README.md](tools/compat/README.md)
- ASI notification action routing, PCC/LSPlant loading chain & isolated ART checks: [docs/asi-routing.md](docs/asi-routing.md), [docs/asi-extraction.md](docs/asi-extraction.md), [docs/asi-pcc.md](docs/asi-pcc.md), [tools/asi/README.md](tools/asi/README.md)
- Notification button conditions & Gboard SMS autofill boundary: [docs/notification-diagnosis.md](docs/notification-diagnosis.md), [docs/gboard-autofill.md](docs/gboard-autofill.md)
- Release validation logs & earlier ASI compatibility reviews: [docs/validation.md](docs/validation.md), [docs/asi-check.md](docs/asi-check.md), [docs/asi-module-review.md](docs/asi-module-review.md)

## Contributing & License

### Contributing

- Contribution Guidelines: Please write the PR title and description **by hand**; this is the most basic respect for a project.
- Before submitting changes, run the local checks and test suites across both projects:

```sh
python3 tools/import_2fhey.py --check
./gradlew test lintRelease
(cd otphelper-plugin && ./gradlew test lintRelease)
```

### License

- **Main Module (`app/`) & Other First-Party Files**: Distributed under the [MIT License](LICENSE)
- **OTPHelper Plugin (`otphelper-plugin/`)**: Distributed under [AGPL-3.0-only](otphelper-plugin/LICENSE); see [otphelper-plugin/NOTICE.md](otphelper-plugin/NOTICE.md) for upstream provenance and modifications
- **Third-Party Components & Data (`third_party/` and upstream dependencies)**: Retain their original licenses (including [CC0 1.0](third_party/2fhey/LICENSE) for `third_party/2fhey`, [LGPL-3.0](third_party/lsplant/LICENSE) for `third_party/lsplant`, and [MIT](third_party/xdl/LICENSE) for `third_party/xdl`); see [NOTICE.md](NOTICE.md) for complete attributions
