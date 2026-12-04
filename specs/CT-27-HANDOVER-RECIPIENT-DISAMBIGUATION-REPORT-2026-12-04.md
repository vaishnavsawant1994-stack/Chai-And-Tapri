# CT-27 recipient disambiguation — 4 December 2026

## Change

The shift handover autocomplete now presents enabled staff accounts with their stable local account IDs. Selecting a suggestion records that exact account ID and canonical display name. Manually typed text remains an unverified handover label and is not silently linked to the first account with a matching display name. Disabled accounts are not offered. This avoids misattributing a cash handover when two staff share a name.

The account IDs remain device-local; this change does not authenticate the person physically receiving cash, prove cash transfer, or provide server-wide staff identity. Existing local role checks and the separate recipient acknowledgement remain in force.

## Verification

- Kotlin/JVM `StaffHandoverRecipientOptionsTest`: **2/2 passed**; duplicate names receive distinct stable-ID labels and disabled staff are excluded.
- API 37 instrumentation `SqliteCounterPersistenceTest#staffShiftCashHandoverAndSessionSummaryPersistAcrossEncryptedReopenAndRender`: **1/1 passed** after the screen change. This covers the legacy/manual-label path, encrypted persistence/reopen, and rendering; it does not exercise selection of a duplicate-name row in the UI.
- `testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug`: **BUILD SUCCESSFUL**; lint task passed.
- No full connected Android regression was run.

## Current-source follow-up - exact selection resolution

The UI callback now resolves a selected row through its exact generated label and stable staff ID, rather than relying on the display name. JVM tests also exercise selecting the second duplicate-name row, rejecting a plain typed name, and refusing an account that is no longer enabled. Kotlin/JVM passed **121/121**; debug APK assembly and lint passed (**0 lint errors / 215 warnings**). `git diff --check` passed.

An attempted duplicate-name UI instrumentation test failed in the test harness because it could not reliably locate the handover dialog controls. It was removed rather than retained as a flaky test. Therefore the selection resolver is unit-tested, but the duplicate-name selection path is still **not emulator UI-qualified**. The existing API 37 test `authenticatedStaffShiftCanStartAndEndThroughNativeUi` passed **1/1** after this change; this confirms the typed-label handover flow still works but does not exercise duplicate-name picker selection. JUnit XML is at `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml` (local build output, not committed).

## Remaining scope

An unverified typed recipient label is still permitted, account names/IDs are local to this installation, and the broader shift, attendance, multi-drawer, cloud identity and real-world handover workflows remain partial. Physical staff identity, usability and cash-control qualification remain open.
