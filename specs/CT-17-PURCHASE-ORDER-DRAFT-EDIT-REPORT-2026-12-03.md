# CT-17/18 Purchase Order Draft Editing — 3 December 2026

## Delivered

Added an Android workflow to edit an existing purchase-order draft before it is sent. The edit can change supplier, product lines, ordered quantities and estimated unit costs. The screen exposes edit only for `DRAFT` orders and records the change as a revisioned, audited business command.

The transaction engine requires a current expected revision, an existing supplier, active configured products, positive bounded quantities and costs, matching quantity/cost keys, and a changed draft with no receipts. Sent, partially received, received, empty, stale, malformed and duplicate updates are rejected. The update changes no stock, receipt, purchase history or supplier payable. It does not imply a supplier order was transmitted.

SQLite snapshot persistence now replaces the stored line set for the edited draft (updating retained product IDs, inserting added ones, and deleting removed ones) within the existing atomic snapshot write. No schema change was needed. Supplier draft planning remains local; this increment does not add a server projection or claim cloud synchronization of drafts.

## Verification

- Prototype Node tests: **52/52 passed**.
- Kotlin JVM tests: **110/110 passed**, including revision, audit, duplicate, validation, persistence-failure rollback, sent-order rejection and reopen behavior.
- API 37 emulator instrumentation: **2/2 focused tests passed**. One exercises encrypted SQLite draft line replacement and reopen; the other edits a draft in the actual Android screen, then sends it, posts two partial receipts, records a supplier payment and returns stock.
- Debug APK and Android instrumentation APK: **built successfully**.
- `lintDebug`: **0 errors, 211 warnings**.
- `git diff --check`: **passed**.

The first run of the extended screen test revealed an old assertion still expected 48 units after the scenario had been changed to 60. The assertion was corrected to reflect the edited order; the fresh APK test then passed. No application behavior was changed to conceal the mismatch.

## Evidence limits and remaining work

The emulator evidence covers synthetic local data and the specified UI/persistence path. The complete Android instrumentation suite was not rerun for this increment. Backend PostgreSQL tests were not rerun because this slice is Android-local. No real supplier transmission, cloud projection of draft changes, shop trial, physical Bluetooth, independent security review or production qualification is claimed. Existing backup/recovery and synchronization gates remain as listed in the current project audit.

## Files changed

- `android/app/src/main/java/com/chaiandtapri/counter/CounterModel.kt`
- `android/app/src/main/java/com/chaiandtapri/counter/SqliteCounterPersistence.kt`
- `android/app/src/main/java/com/chaiandtapri/counter/ProcurementActivity.kt`
- `android/app/src/test/java/com/chaiandtapri/counter/CounterModelTest.kt`
- `android/app/src/androidTest/java/com/chaiandtapri/counter/SqliteCounterPersistenceTest.kt`

This is a connected CT-17/18 workflow increment, not completion of procurement, purchasing or the six-wave product plan.
