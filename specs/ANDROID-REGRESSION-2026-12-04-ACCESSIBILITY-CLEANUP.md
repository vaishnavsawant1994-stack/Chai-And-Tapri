# Android API 37 Regression ? Accessibility Cleanup ? 4 December 2026

## Change

Fixed two instrumentation-test accessibility helpers that retained `AccessibilityNodeInfo` snapshots while traversing the UI tree:

- `quickSaleUdharSelectsSavedCustomerInsteadOfTypingAnAccountId` now recycles each fetched root and child node, returns a detached node copy only when found, and recycles matched nodes and input events after use.
- `supplierDirectorySearchOpensIsolatedSupplierLedgerDetails` now recycles root and child nodes during recursive search, clones the selected result for the caller, and recycles query results and every returned node after its action/assertion.

These are test-harness changes; no business transaction rules changed.

## Verification

- Focused Quick Sale Udhar UI test after its helper change: **1/1 passed**.
- Focused supplier directory UI test after both helper changes on a clean AVD restart (no data wipe): **1/1 passed**.
- Full serial-pinned API 37 instrumentation: **164/164 passed, 0 failures, 0 errors, 0 skipped**, 11m51s.
- Kotlin/JVM: **118/118 passed**.
- `assembleDebug` and `assembleDebugAndroidTest`: passed.
- `lintDebug`: **0 errors / 213 warnings**.
- `git diff --check`: passed.
- JUnit: `test-evidence/2026-12-04/ct30-sync-health/full-suite-after-accessibility-cleanup.xml` (ignored local evidence).
- Focused supplier JUnit: `test-evidence/2026-12-04/ct30-sync-health/focused-supplier-node-recycling.xml`.

## Troubleshooting history

A preceding full run passed 163/164, failing only the Quick Sale Udhar picker to find its dialog item. The test passed in isolation. Another run became unresponsive during the supplier-directory screen and the AVD later showed Android startup/launcher instability. The two helpers both traversed accessibility hierarchies without recycling root/child snapshots. After the cleanup and a non-wiping cold AVD restart, the focused supplier test and full suite passed. This is consistent with test-side resource pressure, although the Android system/launcher instability was also observed and cannot be ruled out as a contributing factor. A separate earlier 157/164 run had seven unrelated UI failures; each was individually rerun successfully, and the latest full suite is green.

## Scope limits

This qualifies the current API 37 emulator tests only. It does not prove physical Bluetooth routing, speech recognition, real-shop behavior, independent security review, production data safety, or deployment readiness. The full product implementation remains incomplete.
