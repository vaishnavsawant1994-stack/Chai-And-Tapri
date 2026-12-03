# CT-03 — Background Session Lock

## Implemented

The Android app now tracks resumed Activities through an `Application` lifecycle host. When the last resumed app Activity pauses, a monotonic elapsed-time timestamp starts. Returning to an app Activity after five minutes clears the in-memory local owner/staff session and routes to the local access screen. Normal Activity-to-Activity navigation resumes the next screen without locking. The timeout is applied only after the app is backgrounded; it is not an inactivity timeout while the app remains in the foreground.

The timeout is five minutes in production. The emulator integration test injects a zero-millisecond policy to exercise the same Home/background/return lifecycle without waiting five minutes. The local session remains device-only; this change does not add cloud identity, staff-server authorization, or cross-device revocation.

## Verification — 3 December 2026

- Kotlin/JVM: **114/114 passed**, including four deterministic timeout/navigation/session policy cases.
- Android API 37 focused instrumentation: **1/1 passed** (`returningAfterBackgroundTimeoutClearsSessionAndRoutesToLocalSignIn`). The test sends the app to Home, verifies the process is backgrounded, returns to the app, and confirms the local session is cleared and access UI appears.
- `assembleDebug`: **PASS**.
- `assembleDebugAndroidTest`: **PASS**.
- `lintDebug`: **PASS**, 0 errors. Existing warnings remain.
- The initial full connected instrumentation attempt was interrupted. It was subsequently rerun to completion: **161/161 passed**, 0 failures/errors/skips, including this session-lock case. See [full current-source regression evidence](ANDROID-REGRESSION-2026-12-03.md).
- Node and backend suites were not rerun; this is an Android-only change.

GitHub Actions run [47144505234](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47144505234) completed successfully for its configured PostgreSQL backend, prototype, and Android JVM/build/lint jobs. It does not run emulator instrumentation.

Evidence: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml` and the Android Gradle reports under `android/app/build/reports/`.

## Remaining qualification

This is an emulator-qualified local session behavior, not a security review. OEM lifecycle variations, force-stop/process death, physical device behavior, authentication policy review, and comprehensive authorization remain separate qualification items. Physical Bluetooth, noisy-shop operation, production rollout, and the full Chai And Tapri OS remain unqualified/incomplete.
