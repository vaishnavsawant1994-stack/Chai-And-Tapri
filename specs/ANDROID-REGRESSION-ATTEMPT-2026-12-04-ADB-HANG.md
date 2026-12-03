# Android regression attempt — 4 December 2026

## Result

**Incomplete / blocked by emulator ADB responsiveness.** This attempt is not a pass or a test failure count.

The serial-pinned command `android/scripts/run-isolated-connected-tests.cmd emulator-5554` started Gradle's `connectedDebugAndroidTest` on `Tapri_Recovery_Isolated(AVD) - 17`. It produced no JUnit result before the attempt was stopped. During the run, an `adb -s emulator-5554 shell dumpsys activity activities` diagnostic also remained blocked for 30 seconds without output. The Gradle instrumentation worker remained alive but produced no output for over 30 minutes. The command was then interrupted; no completed instrumentation XML was produced for this attempt.

Because no test result was emitted, this must not be reported as either a passing suite or a set of application test failures. The focused recovery-secret interruption test remains the only instrumentation result for the latest commit (`64418f6`): 1/1 passed. Kotlin/JVM remained 114/114, APK build passed, lint had 0 errors / 213 warnings, and GitHub Actions run [47168787690](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47168787690) passed its configured backend PostgreSQL, browser prototype, and Android JVM/build/lint jobs. CI does not run Android emulator instrumentation.

## Next diagnostic

Restore a responsive ADB connection to the isolated AVD, verify `adb devices -l` reports `emulator-5554 device`, then rerun the serial-pinned instrumentation suite. Keep physical-device, Bluetooth microphone, cross-device recovery, independent security review, field, and production gates open.
