# CT-04 Android Notification Permission — 4 December 2026

## Implemented

- Declared Android `POST_NOTIFICATIONS` permission.
- Added a user-initiated permission request on Android 13+ (API 33+); no startup prompt is shown.
- The Device Permissions screen reports granted, not-yet-requested, retryable-denial, and Settings-required states.
- The screen explains that this prototype does not yet deliver business events as Android system notifications. Existing alerts stay in-app, and denying notification access does not block sales or payments.
- Older Android versions do not receive a runtime permission request.

## Verification

- Visible API 37 emulator: `devicePermissionsScreenRequestsOptionalNotificationAccess` **1/1 passed**, including the Android permission prompt and refreshed granted state.
- Visible API 37 emulator: `devicePermissionsScreenDisclosesOptionalAccessAndTypedFallback` **1/1 passed**.
- Kotlin/JVM **118/118**; debug APK, instrumentation APK, and `lintDebug` passed; lint **0 errors / 214 warnings**.
- Prototype Node tests **52/52 passed**.
- A complete 165-test Android run was attempted on a headless AVD and produced **44 failures**. Many UI failures explicitly showed `System UI isn't responding`; this does not qualify the full suite and is treated as an emulator/runtime failure. A prior 165-test attempt had one assertion failure in the new test due to a corrupted separator literal; that assertion was corrected and the focused test passed.

## Scope and remaining work

This slice qualifies permission handling only. Business-alert-to-notification delivery, notification channels, notification preferences, and delivery/retry behavior are not implemented. The complete Android regression suite must be rerun on a stable visible emulator before a full-suite qualification claim. Physical device behavior and real-shop alert delivery remain unqualified.
