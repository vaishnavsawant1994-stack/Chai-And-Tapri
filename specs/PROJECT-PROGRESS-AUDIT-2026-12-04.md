# Chai And Tapri OS - current-source progress audit

**Date:** 4 December 2026  
**Repository:** `vaishnavsawant1994-stack/Chai-And-Tapri`  
**Scope:** Current source through the CT-27 verified handover-recipient UI change, OW-05 product-loading status UTF-8 correction, and CT-21 generated customer IDs/legacy credit linking.

## Current source addendum - OW-06 inventory labels

The owner inventory and movement tables now show the accepted product name and stable ID where the accepted catalogue provides a name. Syntax and label tests (2/2), backend (44 passed, 10 PostgreSQL-dependent skipped) and browser prototype (52/52) checks passed. Visual browser review and local PostgreSQL integration remain unverified. OW-06 is still partial. Details: [OW-06 report](OW-06-INVENTORY-PRODUCT-LABELS-REPORT-2026-12-04.md).

## Current source addendum - CAT-051B interrupted archive collision

Startup recovery now fails closed if an earlier `.restore-interrupted` database family already exists, preserving active, previous, interrupted and journal state. Focused synthetic API 37 instrumentation passed 1/1 across the database and each SQLite sidecar collision; Kotlin/JVM passed 123/123 and APK/lint tasks passed (0 lint errors / 218 warnings). Full instrumentation, physical power-loss/storage failure, key invalidation, cross-device recovery and independent security review remain pending. Details: [CAT-051B report](CAT-051B-IMPLEMENTATION-REPORT.md).

## Additional Android workflow — CT-21 customer profiles

New customer profiles receive a generated opaque ID, and existing unprofiled credit IDs can be selected for explicit profile linking. Kotlin/JVM **123/123**, debug/instrumentation APK builds pass, lint **0 errors / 218 warnings**. GitHub Actions [run 47277806833](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47277806833) passed browser, PostgreSQL backend, and Android JVM/build/lint jobs. API 37 UI attempts were blocked by a recurring Pixel Launcher ANR overlay; no UI success or full instrumentation pass is claimed. CT-21 remains partial. See [CT-21 report](CT-21-CUSTOMER-PROFILE-ACCOUNT-FLOW-REPORT-2026-12-04.md).

## Additional owner-web correction — OW-05

The Product performance loading status contained one mojibaked ellipsis. It now renders valid UTF-8, with a source-level regression assertion. The local backend suite passed **44 tests**, failed **0**, and skipped **10** PostgreSQL-dependent tests because no database was configured for this invocation. GitHub Actions [run 47274192072](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47274192072) passed browser prototype, PostgreSQL backend, and Android JVM/build/lint jobs for the code commit. No browser visual review was performed. This text correction does not complete OW-05. See [OW-05 UTF-8 status report](OW-05-OWNER-UTF8-STATUS-REPORT-2026-12-04.md).

This addendum updates the six-wave execution plan; it does not replace the full screen/module inventory or imply that a wave is complete.

## Current implementation slice

CT-27 shift handover now has an explicit verified-account chooser. Same-name staff are distinguishable by stable local account ID. The focused API 37 journey passed **1/1**, selecting the second same-name account and asserting the persisted ID. Manual recipient text remains unverified and the transaction revalidates an account selected from the current local account list.

Verification on this source:

- Kotlin/JVM: **121/121 passed**.
- Debug APK, instrumentation APK, and lint task group: **PASS**; lint **0 errors / 215 warnings**.
- Focused CT-27 UI journey: **1/1 passed**.
- A 169-test API 37 run had **168 passed / 1 failed** due to an unrelated Payment History activity-launch timeout; that case passed **1/1** on focused retry.
- A later 169-test run had **149 passed / 20 failed** amid Pixel Launcher ANRs and unavailable accessibility controls. It is not a passing broad regression. A post-reboot standalone instrumentation retry did not start because the instrumentation process crashed before test discovery.
- Node/backend tests were not rerun for this Android-only slice.

Detailed source and evidence scope: [CT-27 report](CT-27-HANDOVER-RECIPIENT-DISAMBIGUATION-REPORT-2026-12-04.md). The focused UI scenario is qualified on the API 37 emulator; the broad current-source suite remains unstable.

## Remote CI for this source

GitHub Actions [run 47272638256](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47272638256) passed all configured jobs for commit `350daa4`: browser prototype **52/52**, backend with PostgreSQL **53/53**, and Android JVM/build/lint job successful. CI does not run emulator instrumentation, so it does not resolve the unstable broad API 37 result above.
## Six-wave status

| Wave | Current assessment | Evidence boundary / remaining work |
| --- | --- | --- |
| 1 - CAT-051B recovery and security | Partial | Encrypted SAF backup/restore and selected synthetic recovery paths exist. Physical key loss, hard interruption/storage failure, cross-device/person recovery and independent security review remain open. |
| 2 - Android shopkeeper CT-01-32 | Partial | Connected Android workflows exist across sales, orders, products, stock, purchasing, customer credit, shifts, close, reports and settings. This CT-27 slice qualifies one focused path; complete screen/module workflows and a stable broad regression remain outstanding. |
| 3 - CAT-052 backend and sync | Partial | Authenticated backend and local outbox/sync slices exist. Production service operation, broad multi-device accounting/conflict recovery and deployment qualification remain open. |
| 4 - Owner web OW-01-20 | Partial | Selected connected dashboard/report/configuration screens exist. Complete dashboard coverage and authorized browser visual qualification remain open. |
| 5 - Selling modes and automation | Partial | Quick Sale, scan-to-catalogue flow and reviewed single-utterance voice paths exist. Streaming/continuous Bluetooth hardware, real shop noise, and field qualification remain open. |
| 6 - Integration and release qualification | Partial | CI action maintenance is documented in [the Wave 6 report](WAVE-6-CI-ACTION-UPGRADE-REPORT-2026-12-04.md). The current full emulator regression is unstable; security, performance, browser visual, field, signing/deployment and release gates remain open. |

## Next executable work

Continue Wave 2 with a connected shopkeeper workflow and current-source regression evidence. First stabilize the API 37 instrumentation environment/test harness enough to run broad qualification without conflating launcher ANRs with product failures; then prioritize the next unfinished CT workflow from the tracker. Do not claim full Wave 2, Phase 0, physical Bluetooth, field, independent security, or production qualification from this focused CT-27 result.

## Superseding CT-21 UI evidence - 4 December 2026

After rebooting the isolated API 37 emulator, the synthetic existing-credit-account profile-linking journey passed **1/1**. The test verifies the manager-gated directory, explicit selection of an unlinked account, saved profile association, and persistence across encrypted-store reopen while preserving the account balance, order count, and stock. An initial test retry failed because its accessibility matcher treated Android's uppercase `ADD CUSTOMER` label as different text; the matcher now ignores case. This focused result does not supersede the still-pending create-new-profile UI test or constitute a full instrumentation regression. See the [CT-21 report](CT-21-CUSTOMER-PROFILE-ACCOUNT-FLOW-REPORT-2026-12-04.md).

## Superseding API 37 regression - 4 December 2026

The full current-source Android instrumentation suite passed **171/171**, 0 failures/errors/skips, after the focused CT-21 profile-link journey passed **1/1**. The broad suite included both the existing customer-profile creation screen flow and customer credit/profile history cases. Kotlin/JVM **123/123**, debug and instrumentation APK assembly, and lint passed (0 errors / 218 warnings). GitHub Actions [run 47285702867](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47285702867) passed configured browser, PostgreSQL backend, and Android JVM/build/lint jobs; hosted CI does not run emulator instrumentation. Full product and release gates remain open.

## CT-21 to Quick Sale customer-link integration - 4 December 2026

A further focused API 37 test passed **1/1** for the complete new-profile Udhar path: from staged cart, open customer picker and directory, create an opaque-ID profile, return to the cart, select the new customer, and post the receivable. Encrypted persistence assertions verified sale amount/tender, customer balance, and one stock decrement. This new test was added after the 171/171 full regression; no new full-suite result is claimed. The Payment-screen profile path and full feature scope remain unqualified.

## Current-source CT-10 Payment-screen Udhar with a saved customer profile - 5 December 2026

Focused API 37 instrumentation passed **1/1** for a completed, unpaid synthetic order: select an existing profile in CT-10 Payment, record the full due as Udhar, then reopen encrypted storage after closing the Payment activity and verify zero due, the customer receivable balance, and matching ledger entry. The screen displayed the saved result; an earlier concurrent test reader observed stale state, so the qualified test reads only after the activity closes. Current checks: prototype Node **52/52**, backend local **44 passed / 10 PostgreSQL-dependent skipped / 0 failed**, Kotlin/JVM **123/123**, debug and instrumentation APK builds, unit test and lint passed (**0 errors / 218 warnings**). The full instrumentation suite was not rerun. This does not qualify profile creation from Payment, all CT-10 tender paths, all six waves, physical hardware, independent security review, or production release. See [CT-21 flow report](CT-21-CUSTOMER-PROFILE-ACCOUNT-FLOW-REPORT-2026-12-04.md).

## Current-source CT-10 Payment profile creation, return and Udhar - 5 December 2026

The focused synthetic API 37 workflow `paymentCanCreateProfileAndRecordUdharAfterReturningFromDirectory` passed **1/1**. Through the native UI, an unpaid completed order routed into the customer directory, a new generated-ID profile was created, the operator returned to Payment, selected that profile, and recorded the full amount as Udhar. After the activity closed, encrypted storage verified the receivable ledger entry/customer ID/amount, zero due, order credit, single handover stock movement and one stock decrement. A second focused saved-profile Payment test passed 1/1. The full instrumentation suite was not rerun. CI run 47488320510 passed all configured jobs for the preceding commit `2ac2f88`; this new UI test is not included in that CI run. The six-wave product remains incomplete; physical Bluetooth/shop trials, cross-device recovery, independent security review, and production release gates remain open. See [CT-21 flow report](CT-21-CUSTOMER-PROFILE-ACCOUNT-FLOW-REPORT-2026-12-04.md).

## Current-source CT-10 partial Udhar from Payment - 5 December 2026

Focused API 37 instrumentation `paymentUiRecordsUdharAgainstSavedCustomerProfile` passed **1/1** on `Tapri_Recovery_Isolated`. Starting from an unpaid 1,800-paise synthetic order, the test selected a saved customer and entered 725 paise Udhar. After closing the Payment activity and reopening encrypted storage, assertions verified 725 paise order credit and customer receivable, 1,075 paise remaining due, credit payment state, one handover stock movement, and the expected stock count. JUnit: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`. This is a focused UI qualification only; the full Android suite was not rerun, and it does not complete CT-10, CAT-051B, or any six-wave product/release gate.

## Superseding current-source Android regression - 5 December 2026

The complete API 37 `Tapri_Recovery_Isolated` suite then passed **174/174**, 0 failures/errors/skips, in 18m06s. It includes the partial Udhar Payment case above and current recovery, transaction and shopkeeper UI tests. JUnit and HTML locations and scope limitations are recorded in [Android regression report](ANDROID-REGRESSION-2026-12-05.md). GitHub Actions [run 47489907533](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47489907533) also passed browser prototype, PostgreSQL backend integration, Android JVM, APK builds and lint for `7e6848a`. This does not qualify physical hardware/field behavior, physical key-loss/power/storage failure, second-device/person recovery, independent security review, all six waves or production release.

## CAT-051B incorrect-secret restore retry - focused UI follow-up - 5 December 2026

After that full-suite run, the current SAF export/restore UI test passed **1/1** focused on API 37 (JUnit test duration 81.615 seconds). An incorrect recovery secret was rejected before replacement; the test verified the write barrier was released and existing orders, customer credit and stock remained unchanged. It then reopened the same backup, used the correct secret and completed restore. This test-only addition has focused evidence; a full suite has not been rerun after it. See [current regression and follow-up report](ANDROID-REGRESSION-2026-12-05.md).

## CT-17/18 supplier payment UI test synchronization and broad regression attempt - 5 December 2026

The focused supplier procurement UI case passed **1/1** after adding a wait for the app's committed-payment confirmation before reading the encrypted ledger. GitHub Actions [run 47494496095](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47494496095) passed configured browser, PostgreSQL backend, Android JVM/build/lint jobs for `1c779b7`. A full instrumentation rerun on this source did not complete: QEMU stopped responding during a later UI case, the runner was interrupted, and no aggregate XML was produced. The prior 174/174 run is historical for `7e6848a`; only focused results and CI are current for the newer test-only changes. See [regression report](ANDROID-REGRESSION-2026-12-05.md).

## CAT-052 cash drawer movement sync slice - 5 December 2026

The Android outbox now sends opaque cash movement and shift IDs, direction, and amount in paise while leaving local movement reasons on-device. Server validation restricts the events to owner/manager sessions and accepted open shifts, rejects reused IDs, and exposes them in the owner shift projection. Kotlin/JVM **123/123**, backend Node **45 passed / 10 PostgreSQL-dependent skipped / 0 failed**, APK and instrumentation APK builds pass, lint **0 errors**. The live Android-to-PostgreSQL E2E is implemented and compiled but not run because the local Docker engine is stopped; it requires a disposable PostgreSQL-backed endpoint. See [CAT-052 drawer movement report](CAT-052-DRAWER-MOVEMENT-PROJECTION-REPORT-2026-12-05.md). This is a staff-declared accepted-event projection and is not reconciled cash or a complete CAT-052 implementation.
