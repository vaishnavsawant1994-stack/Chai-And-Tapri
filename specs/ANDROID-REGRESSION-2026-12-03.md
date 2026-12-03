# Android Current-Source Regression — 3 December 2026

## Latest follow-up — background session lock — 3 December 2026

After commit `f7960bf` added the local session lock after five minutes in the background, the complete serial-pinned API 37 `Tapri_Recovery_Isolated` instrumentation suite completed successfully: **161 tests, 0 failures, 0 errors, 0 skipped**. Gradle reported `BUILD SUCCESSFUL` in **42m33s**. The new `returningAfterBackgroundTimeoutClearsSessionAndRoutesToLocalSignIn` scenario passed in 17.876 seconds. JUnit exit code: 0. The output XML is `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`.

The same source passed Kotlin/JVM **114/114**; `assembleDebug`, `assembleDebugAndroidTest`, and `lintDebug` succeeded, with lint **0 errors / 213 warnings**. GitHub Actions run [47144505234](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47144505234) completed successfully for backend PostgreSQL, browser prototype, and Android JVM/build/lint jobs. That hosted workflow did not run Android emulator instrumentation. The local runner was also fixed and validated from the repository root with Gradle `--dry-run`; the dry run configures the connected instrumentation task and does not itself run tests.

No physical Bluetooth/headset, noisy-shop, independent security, cross-device recovery, or production-release qualification is implied. Node/backend suites were not rerun locally for this Android-only session-lock change; their CI result is for commit `f7960bf` and the configured CI jobs.

## Result

**PASS** on the API 37 `Tapri_Recovery_Isolated` Android Virtual Device. WHPX diagnostic reported acceleration installed and usable. The emulator booted as `emulator-5554`.

Command from `android/`:

```powershell
.\gradlew.bat --no-daemon connectedDebugAndroidTest --console=plain
```

Gradle completed successfully in **11m45s**. The JUnit aggregate reports **156 tests, 0 failures, 0 errors, 0 skipped** across 10 suites. `SqliteCounterPersistenceTest` contributed 125 cases. The report was generated from current source at feature commit `f960ad6` (the subsequent `ced70e0` changed documentation only).

Evidence:

- JUnit: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`
- HTML: `android/app/build/reports/androidTests/connected/debug/index.html`
- AVD: `Tapri_Recovery_Isolated`, API 37, x86_64, WHPX.
- Current Kotlin/JVM run: **106/106 passed** with `testDebugUnitTest`.
- Hosted CI for `f960ad6`: PostgreSQL backend **47/47**, prototype **52/52**, Android JVM tests, debug/instrumentation APK assembly and lint all passed; see [CI run 47102186706](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47102186706).

The emulator log included a WindowManager transition-commit warning during one UI transition; instrumentation continued to completion and the aggregate reports no failed or skipped tests. No physical Bluetooth or shop test was performed. Android emulator results do not qualify a physical headset, noisy-counter recognition, real shop operation, production recovery or independent security review. The visual browser authorization gate is unchanged.

The serial-pinned Windows runner now works from the repository root and reconstructs Gradle `-Pname=value` arguments that PowerShell splits when invoking `.cmd` files. A root dry-run with the clean-install class filter and all three recovery arguments succeeded and configured `connectedDebugAndroidTest`; the dry-run itself did not execute an instrumentation test. Then the root-invoked runner executed the CT-04 permission grant filter on `Tapri_Recovery_Isolated`: **1/1 passed**, 0 failures/errors/skips (24.132 seconds). The new test remains outside the 161-case full-run count.

## Scope

This regression verifies the tested Android prototype flows in the current source tree. It does not certify all 32 shopkeeper screens as complete or production-ready. CAT-051B hard power-loss, physical storage pressure, hardware Keystore failure and second-device/person recovery remain distinct open gates.

## CT-12 follow-up — 3 December 2026

After the 156-test run above, added the synthetic CT-12 pending-UPI amount-correction screen test. The full serial API 37 instrumentation suite was rerun on `Tapri_Recovery_Isolated`: **157/157 passed**, 0 failures, 0 errors, 0 skipped, in 15m23s. JUnit: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`. Kotlin/JVM: **106/106**. Prototype: **52/52**. Backend local tests: **39 passed, 10 PostgreSQL-dependent skipped, 0 failed**. `assembleDebug`, `assembleDebugAndroidTest`, and `lintDebug` passed; lint reported 0 errors / 201 warnings. This rerun qualifies only automated emulator flows in the current source; all limitations in the sections above remain.

## CT-24 follow-up — 3 December 2026

After the CT-12 regression, CT-24 repayment receipts were updated to display the saved customer name alongside the internal account ID. Current source passed a second complete serial API 37 regression: **157/157**, 0 failures/errors/skips, in 29m33. This includes the named customer repayment receipt scenario. Kotlin/JVM **107/107**, debug/test APK builds PASS, lint 0 errors / 202 warnings. The prototype/backend suites were not rerun for this Android-only change. The result remains emulator-only and does not qualify all screens, physical devices, field conditions, security review, browser visual review or production release.
