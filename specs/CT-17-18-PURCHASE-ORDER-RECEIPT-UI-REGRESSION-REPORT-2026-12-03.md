# CT-17/18 Purchase Order and Receipt UI Regression — 3 December 2026

## Result

The current native Procurement screen's purchase-order and two-step receipt flow passed as part of the full API 37 instrumentation suite: **1 end-to-end case passed**, with the suite aggregate **156/156 passed, 0 failures/errors/skips**.

The test creates an owner-approved draft using purchase units, confirms the 4-crate conversion to 48 cups, and verifies the draft does not change stock or payable. It marks the order sent, records a 2-unit receipt with a manually entered supplier invoice reference, then receives the remaining 46 units. Assertions verify the resulting stock, payable, receipt linkage, order state, receipt count, movement history and audit event. It also submits a zero-value supplier payment and verifies that no payment is recorded.

Evidence:

- Instrumentation method: `procurementPurchaseOrderDraftAndTwoPartialReceiptsUseTheNativeScreen` in `android/app/src/androidTest/java/com/chaiandtapri/counter/SqliteCounterPersistenceTest.kt`.
- Current aggregate JUnit: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`.
- HTML: `android/app/build/reports/androidTests/connected/debug/index.html`.
- Full run and device details: [Android regression report](ANDROID-REGRESSION-2026-12-03.md).

## Limits

The invoice reference is entered manually, not verified against a supplier invoice. The test does not qualify supplier confirmation/messaging, short or rejected deliveries, saved-order editing, payment corrections, real supplier accounts or field procurement workflows. CT-17/18 remain partial modules.
