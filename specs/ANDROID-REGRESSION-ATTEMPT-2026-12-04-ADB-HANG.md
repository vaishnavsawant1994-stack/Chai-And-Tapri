# Android regression attempt — 4 December 2026

## Latest result — full suite passed

The latest source passed the full API 37 connected instrumentation suite: **164/164, 0 failures, 0 errors, 0 skipped**, completed in 22m55s on `Tapri_Recovery_Isolated(AVD) - 17`. JUnit: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`; ignored copy: `test-evidence/2026-12-04/android-system-ui-anr/full-run-164-passed.xml`. The manager cancellation UI workflow that failed while the System UI ANR overlay was active passed when run alone after selecting Wait, and passed again in the full suite. A failure-only accessibility hierarchy was added to the instrumentation test to expose the active window on future failures.

The test AVD was increased from 1,536 MiB to 2,048 MiB without wiping its data. Kotlin/JVM passed **114/114**, debug and instrumentation APKs assembled, lint reported **0 errors / 213 warnings**, and prototype Node passed **52/52**. GitHub Actions run [47175538117](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47175538117) passed backend/PostgreSQL, prototype, and Android JVM/build/lint checks for the prior docs-only commit; it predates the added test diagnostics and must rerun after push. The failed attempts below are troubleshooting history only. Physical-device, Bluetooth/noisy-shop, independent security review, cross-device recovery, field and production qualification remain open.

## Initial attempt (incomplete)

**Incomplete / blocked by emulator ADB responsiveness.** This attempt is not a pass or a test failure count.

The serial-pinned command `android/scripts/run-isolated-connected-tests.cmd emulator-5554` started Gradle's `connectedDebugAndroidTest` on `Tapri_Recovery_Isolated(AVD) - 17`. It produced no JUnit result before the attempt was stopped. During the run, an `adb -s emulator-5554 shell dumpsys activity activities` diagnostic also remained blocked for 30 seconds without output. The Gradle instrumentation worker remained alive but produced no output for over 30 minutes. The command was then interrupted; no completed instrumentation XML was produced for this attempt.

Because no test result was emitted, this must not be reported as either a passing suite or a set of application test failures. The focused recovery-secret interruption test remains the only instrumentation result for the latest commit (`64418f6`): 1/1 passed. Kotlin/JVM remained 114/114, APK build passed, lint had 0 errors / 213 warnings, and GitHub Actions run [47168787690](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47168787690) passed its configured backend PostgreSQL, browser prototype, and Android JVM/build/lint jobs. CI does not run Android emulator instrumentation.

## Diagnostic before successful recovery

At the time of the first recovery attempts, ADB responded intermittently and System UI ANRs blocked UI tests. The subsequent successful recovery steps and full run are recorded above. Keep physical-device, Bluetooth microphone, cross-device recovery, independent security review, field, and production gates open.

## Cold-boot rerun follow-up

ADB was restored by gracefully shutting down and cold-booting the isolated AVD. The first rerun initially failed before tests because Gradle timed out while reading device properties and reported `Unknown API Level`; ADB later recovered. A second run then executed **29 tests** before Android UI instability ended it: **11 failures, 0 errors, 0 skipped** in the partial JUnit XML. This is a failed/incomplete full regression, not an application-wide 29-test qualification. The log extract records repeated `ANR in com.android.systemui`, and the test UI showed repeated “System UI isn't responding”; the device went offline during Gradle uninstall/cleanup. The failures include inaccessible/missing controls in system UI flows and a cancellation-dialog action not found, so that UI behavior also needs a stable isolated rerun before attributing it solely to the emulator.

The isolated AVD was configured at 1,536 MiB; host free memory was about 0.9 GiB during the run. I changed only that AVD's `hw.ramSize` to 2,048 MiB, preserved its data, cold-booted it, and confirmed `adb shell getprop ro.build.version.sdk` returned `37`. A focused cancellation UI test still failed after 20.3 seconds because the expected “Review cancellation” action was absent. The same test execution environment had a System UI ANR in logcat. No production/business data was used.

Partial JUnit copy and ANR log extract (ignored local evidence): `test-evidence/2026-12-04/android-system-ui-anr/`. The 29-test XML is preserved as `full-run-29-test-partial.xml`; log extract is `anr-logcat-extract.txt`. The attempted `dumpsys meminfo` file is empty because ADB dropped during evidence collection. The successful current-source rerun is recorded at the top of this report.
