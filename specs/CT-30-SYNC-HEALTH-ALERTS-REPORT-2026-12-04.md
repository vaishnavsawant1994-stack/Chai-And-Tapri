# CT-30 Sync Health Alerts ? 4 December 2026

## Delivered

Business Alerts now reports aggregate local sync outbox counts for pending, blocked-contract, conflict, and acknowledged records, together with a non-sensitive WorkManager state. It does not display event IDs or payloads. Pending events are described as waiting for sync, not as server receipt. The Cloud Sync navigation action is shown to the owner role only. The outbox summary runs through the persistence write-admission guard and does not mutate financial records.

## Verification

- Kotlin/JVM: **118/118 passed**.
- Focused API 37 instrumentation: **1/1 passed**; the same test also passed in the broad run.
- `assembleDebug` and `assembleDebugAndroidTest`: passed.
- `lintDebug`: **0 errors / 213 warnings**.
- Full current-source API 37 instrumentation: **157/164 passed, 7 failed, 0 errors, 0 skipped**. This is a failed broad regression gate, not a full-suite qualification. The seven failures included expectation/UI failures for recovery, permission refresh, owner price adjustment, refund cancellation, split sale, plus launcher ANR symptoms affecting staff management and shift flows. The Pixel Launcher became unresponsive during the run; focused reruns of two affected UI tests passed, which suggests instability but does not erase the failed suite result.
- JUnit copy: `../../test-evidence/2026-12-04/ct30-sync-health/full-run-164-seven-ui-failures.xml` from this report directory.
- Lint report: `android/app/build/reports/lint-results-debug.txt`.
- Prototype Node and backend suites were not rerun for this Android-only slice.

The earlier 164/164 full run on 4 December applies to the preceding source and is superseded for the current source by the 157/164 run.

## Scope and limits

This implements local visibility into the existing outbox and worker state. It does not implement or qualify remote event delivery, provider acknowledgments, conflict resolution, automatic retry policy, sync security, or server reconciliation. Counts are aggregate operational hints; an acknowledged local event is not proof of a bank/provider settlement. CT-30 remains partial. Credit due-date alerts, configurable alert preferences, and automated replenishment remain open. Bluetooth hardware, shop field, independent security, visual authorization, and production deployment gates are unaffected.

## Next work

Investigate the seven full-suite UI failures in isolated serial runs, repair demonstrated source or test defects, and rerun the entire API 37 suite before claiming current-source regression qualification. Then continue the next Wave 2 vertical slice from the execution plan.
