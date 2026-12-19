# OTPHelper language plugin

SPDX-License-Identifier: AGPL-3.0-only

This is an independent adaptation of [jd1378/otphelper](https://github.com/jd1378/otphelper/tree/a40b8af8adf6cef7d5c53a3279d9e23757f5083e), by jd1378 and the OTPHelper contributors. It is not an official release from that project.

The vocabulary in `app/src/main/res/raw/otphelper.txt` is derived from the language anchors, ignored phrases and currency indicators of [CodeExtractorDefaults in CodeExtractor.kt](https://github.com/jd1378/otphelper/blob/a40b8af8adf6cef7d5c53a3279d9e23757f5083e/app/src/main/java/io/github/jd1378/otphelper/utils/CodeExtractor.kt).

## Changes made on 2026-12-19

- Converted selected upstream phrase alternatives to literal records for the `otp-language/1` protocol. Expanded Chinese, Japanese, Korean, Persian, Finnish, Polish and other templates. Added exclusions for invoice verification labels.
- Added a separate, read-only Android Messenger service, localized package metadata, protocol tests, a new icon and an independent build.
- Omitted the upstream notification listener, SMS receiver, clipboard integration, history, user interface and Kotlin parser. The service returns the same bundled vocabulary to every compatible client. Phrase matching, normalization and display are handled by the host. Behavior can differ from OTPHelper, including its handling of email addresses, monetary amounts, localized digits and codes with letters.

The plugin is distributed under the GNU Affero General Public License version 3, without warranty. See [LICENSE](LICENSE) for the complete terms and the upstream [license file](https://github.com/jd1378/otphelper/blob/a40b8af8adf6cef7d5c53a3279d9e23757f5083e/LICENSE) for provenance. The Gradle wrapper retains its own [Apache License 2.0](https://github.com/gradle/gradle/blob/v9.5.0/LICENSE) notices. The corresponding source for this adaptation is the standalone `otphelper-plugin` project supplied alongside the APK.
