# CT-30 private reminder notification

## Implemented

- Business Alerts now offers an explicit **Send private reminder notification** action only when current local alerts exist.
- The action uses Android's notification channel and the CT-04 `POST_NOTIFICATIONS` permission. It never requests permission itself.
- A posted notification contains only a generic title and a request to open Business Alerts. It excludes shop, product, customer, supplier, amount, order, and event details; it is private on the lock screen and opens the existing manager-gated alert screen.
- No automatic background delivery was added. In-app alerts remain available when the permission is denied or Android notifications are disabled. Sales and payments do not depend on notification access.

## Verification

- Focused API 37 instrumentation, `businessAlertNotificationIsPermissionGatedAndContainsNoBusinessDetails`: **1/1 passed**. The test created a synthetic low-stock alert, opened CT-30, located and tapped the actual reminder button, and checked the notification permission/disabled path or generic posted content as appropriate for the emulator's current permission state. It also verified the no-alert case posts nothing.
- The existing CT-04 notification-permission test initially failed in the full run because it asserted the old explanatory wording. The assertion was updated to match the current disclosure; rerunning both CT-04 and CT-30 focused tests passed **2/2**.
- `node --test prototype/*.test.cjs`: **52/52 passed**.
- `testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug`: **BUILD SUCCESSFUL**; Kotlin/JVM **75/75**, debug and instrumentation APK assembly passed, Android lint **0 errors / 215 warnings**.
- A serial full API 37 suite run executed **166 tests: 142 passed, 24 failed, 0 errors/skips**. Twenty-three failures were blocked by repeated `System UI isn't responding` dialogs across unrelated UI flows; one was the stale CT-04 text assertion described above. The full suite is **not qualified** for this run. The added CT-30 test passed in that full attempt and both changed notification tests passed focused afterward. The AVD was headless (`-no-window`); no device data was wiped.

## Limits

This is user-triggered reminder delivery, not automatic alert monitoring, notification scheduling, or delivery/retry guarantees. Android system settings may suppress notifications even when app permission is granted. Physical-device behavior, lock-screen behavior across OEMs, and a real-shop alert workflow remain unqualified. CT-30 and the wider product remain partial; no security, production, or six-wave completion claim is made.
