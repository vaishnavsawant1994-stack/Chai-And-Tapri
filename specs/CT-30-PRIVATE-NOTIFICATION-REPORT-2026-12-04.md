# CT-30 private reminder notification

## Implemented

- Business Alerts now offers an explicit **Send private reminder notification** action only when current local alerts exist.
- The action uses Android's notification channel and the CT-04 `POST_NOTIFICATIONS` permission. It never requests permission itself.
- A posted notification contains only a generic title and a request to open Business Alerts. It excludes shop, product, customer, supplier, amount, order, and event details; it is private on the lock screen and opens the existing manager-gated alert screen.
- No automatic background delivery was added. In-app alerts remain available when the permission is denied or Android notifications are disabled. Sales and payments do not depend on notification access.

## Verification

- Focused API 37 instrumentation, `businessAlertNotificationIsPermissionGatedAndContainsNoBusinessDetails`: **1/1 passed**. The test created a synthetic low-stock alert, opened CT-30, located and tapped the actual reminder button, and checked the notification permission/disabled path or generic posted content as appropriate for the emulator's current permission state. It also verified the no-alert case posts nothing.
- `node --test prototype/*.test.cjs`: **52/52 passed**.
- `testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug`: **BUILD SUCCESSFUL**; Kotlin/JVM **75/75**, debug and instrumentation APK assembly passed, Android lint **0 errors / 215 warnings**.
- The focused API 37 test was rerun after the final UI instrumentation update and passed. The complete Android instrumentation suite was **not** rerun for this slice.

## Limits

This is user-triggered reminder delivery, not automatic alert monitoring, notification scheduling, or delivery/retry guarantees. Android system settings may suppress notifications even when app permission is granted. Physical-device behavior, lock-screen behavior across OEMs, and a real-shop alert workflow remain unqualified. CT-30 and the wider product remain partial; no security, production, or six-wave completion claim is made.
