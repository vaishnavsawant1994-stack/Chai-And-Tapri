# CT-28 date summary and CT-29 session route — 3 December 2026

## Implemented

A closed cash drawer review now shows a second, explicitly separate device-date summary using the same `DailyReportProjectionCalculator` as CT-29: recorded sales net of refunds, staff-declared cash collections, pending UPI due, refunds, expenses, and current receivables for orders created on that date. It also links to CT-29 for the device-local calendar date of the session's `closedAt` timestamp. CT-29 accepts a validated ISO date extra and falls back to today for malformed or future dates. Cash counted for the drawer remains in its own session reconciliation and is not conflated with date-scoped totals.

## Verification

- Focused API 37 emulator instrumentation `dailyClosingOpensReportForSelectedSessionCloseDate`: **1/1 passed** through the root-invoked isolated test runner.
- The test creates synthetic cash and pending-UPI sales plus a cash expense; CT-28 displays ₹30.00 net sales, ₹15.00 staff-declared cash, ₹15.00 UPI due marked unverified, and ₹2.00 expenses. It follows the visible CT-28 button, checks CT-29 renders the session's local close date, and confirms the drawer session record is unchanged.
- An initial run failed because the test compared an Android all-caps button label exactly. The UI displayed the route correctly; the test lookup was corrected to a case-insensitive substring and passed.
- Kotlin/JVM **114/114**; `assembleDebug`, `testDebugUnitTest`, and `lintDebug` passed; lint reports **0 errors / 213 warnings**.
- The full connected Android suite and Node/backend suites were not rerun for this small route change.

## Limits

Date totals use device timestamps and local records. This does not convert a drawer session into a calendar-day close, reconcile all non-drawer cash, verify UPI settlement, establish profit/statutory accounting, or complete CT-28/29. Physical device, security review, browser visual authorization and production gates remain open.
