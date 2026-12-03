# CT-28 → CT-29 session report route — 3 December 2026

## Implemented

A closed cash drawer review now offers a route to CT-29 for the device-local calendar date of that session's `closedAt` timestamp. The report accepts a validated ISO date extra, rejects malformed/future values by falling back to today, and continues to label the projection as a date-scoped local ledger report. Session cash reconciliation remains separate from calendar-day report totals.

## Verification

- Focused API 37 emulator instrumentation `dailyClosingOpensReportForSelectedSessionCloseDate`: **1/1 passed** through the root-invoked isolated test runner.
- The test creates and closes a synthetic cash session, follows the visible CT-28 button, checks CT-29 renders that session's local close date, and confirms the drawer session record is unchanged.
- An initial run failed because the test compared an Android all-caps button label exactly. The UI displayed the route correctly; the test lookup was corrected to a case-insensitive substring and passed.
- Kotlin/JVM **114/114**; `assembleDebug`, `testDebugUnitTest`, and `lintDebug` passed; lint reports **0 errors / 213 warnings**.
- The full connected Android suite and Node/backend suites were not rerun for this small route change.

## Limits

This is a navigation integration only. It does not convert a cash drawer session into a calendar-day close, does not reconcile all non-drawer cash, does not verify UPI settlement, and does not establish profit or statutory accounting. CT-28/29 and the overall product remain partial; physical device, security review, browser visual authorization and production gates remain open.
