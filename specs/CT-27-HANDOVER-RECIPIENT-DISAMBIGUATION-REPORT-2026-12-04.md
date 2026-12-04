# CT-27 recipient disambiguation — 4 December 2026

## Change

The shift handover autocomplete now presents enabled staff accounts with their stable local account IDs. Selecting a suggestion records that exact account ID and canonical display name. Manually typed text remains an unverified handover label and is not silently linked to the first account with a matching display name. Disabled accounts are not offered. This avoids misattributing a cash handover when two staff share a name.

The account IDs remain device-local; this change does not authenticate the person physically receiving cash, prove cash transfer, or provide server-wide staff identity. Existing local role checks and the separate recipient acknowledgement remain in force.

## Verification

- Kotlin/JVM `StaffHandoverRecipientOptionsTest`: **2/2 passed**; duplicate names receive distinct stable-ID labels and disabled staff are excluded.
- API 37 instrumentation `SqliteCounterPersistenceTest#staffShiftCashHandoverAndSessionSummaryPersistAcrossEncryptedReopenAndRender`: **1/1 passed** after the screen change. This covers the legacy/manual-label path, encrypted persistence/reopen, and rendering; it does not exercise selection of a duplicate-name row in the UI.
- `testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug`: **BUILD SUCCESSFUL**; lint task passed.
- No full connected Android regression was run.

## Remaining scope

An unverified typed recipient label is still permitted, account names/IDs are local to this installation, and the broader shift, attendance, multi-drawer, cloud identity and real-world handover workflows remain partial. Physical staff identity, usability and cash-control qualification remain open.
