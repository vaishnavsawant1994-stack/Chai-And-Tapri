# CT-30 opt-in periodic private reminders — 4 December 2026

## Implemented

- Business Alerts exposes explicit enable/disable controls for local periodic reminders. Notification access must already be granted and enabled; otherwise the operator is directed to CT-04/settings. No permission prompt is forced.
- Enabling schedules unique WorkManager periodic work every 12 hours with a 1-hour flex window. Android may defer the work; this is best-effort reminder delivery, not an exact-time guarantee.
- The worker acquires a shared business-operation lease, reads only the encrypted local business store, and checks current CT-30 local alert sources. It neither mutates the ledger nor uploads alert data. Maintenance/recovery blocks the read until retry.
- Notifications contain generic text only and link to manager-gated Business Alerts. They disclose no shop, product, customer, supplier, amount, order, or event details. Opt-out commits the setting before cancelling unique work and any posted reminder.
- CT-04 explains the periodic reminders are separately opt-in, run up to twice daily, may be deferred by Android, and remain local-only.

## Verification

- API 37 `SyncBackgroundWorkTest`: **7/7 passed**. Coverage includes default-off behavior, permission-gated scheduling, unique schedule, opt-out/cancellation, and existing background-sync/maintenance cases.
- API 37 CT-04 notification-permission test: **1/1 passed** after updating its disclosure assertion.
- Full windowed API 37 instrumentation suite on `Tapri_Recovery_Isolated`: **168/168 passed, 0 failures/errors/skips**, after a cold AVD restart without wiping data. JUnit: `test-evidence/2026-12-04/ct30-periodic-reminders/full-windowed-api37.xml` (local ignored evidence).
- `node --test prototype/*.test.cjs`: **52/52 passed**.
- Backend `npm test`: **39 passed, 10 PostgreSQL-dependent skipped, 0 failed**. The skips are not database integration qualification.
- Kotlin/JVM: **75/75 passed**. `testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug`: **BUILD SUCCESSFUL**; lint **0 errors / 215 warnings**.
- Earlier full-suite attempts exposed a stale CT-04 string assertion and API 37 System UI/export-picker/graphics instability. The assertion was corrected; a clean, windowed, non-wiping cold restart then passed the complete suite.

## Limits

The feature is opt-in and best-effort. WorkManager does not promise delivery at an exact time or at every interval, and Android/user settings can suppress delivery. The periodic worker's successful database-read-and-post path has not been directly runtime-exercised; automated coverage currently qualifies the default-disabled worker guard, permission-gated scheduling, unique work, and opt-out/cancellation. The manual CT-30 notification path is tested separately. Physical-device/OEM behavior, battery impact, and noisy-shop use are untested. Alert-source completeness is limited to current CT-30 local rules. This does not qualify CAT-051 production security, cloud sync, Bluetooth, field use, or the full six-wave product.
