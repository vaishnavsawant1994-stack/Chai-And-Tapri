# CT-30 Sync Health Alerts ? 4 December 2026

## Delivered

Business Alerts reports aggregate local sync outbox counts for pending, blocked-contract, conflict, and acknowledged records, together with a non-sensitive WorkManager state. It does not display event IDs or payloads. Pending events are described as waiting for sync, not server receipt. The Cloud Sync action is owner-only. The outbox summary runs through the persistence write-admission guard and does not mutate financial records.

## Verification

- Kotlin/JVM: **118/118 passed**.
- Focused API 37 sync-alert instrumentation: **1/1 passed**.
- Full serial-pinned API 37 instrumentation after instrumentation-helper cleanup: **164/164 passed, 0 failures, 0 errors, 0 skipped** in 11m51s.
- `assembleDebug` and `assembleDebugAndroidTest`: passed.
- `lintDebug`: **0 errors / 213 warnings**.
- `git diff --check`: passed.
- Prototype Node and backend suites were not rerun for this Android-only work.
- Final JUnit copy: `test-evidence/2026-12-04/ct30-sync-health/full-suite-after-accessibility-cleanup.xml` (ignored local evidence).

Earlier same-day instrumentation runs recorded 157/164 and 163/164, and one intermediate run stalled during emulator launcher/startup instability. All reported failing UI tests were rerun individually and passed. Accessibility snapshots in the Quick Sale Udhar and supplier-directory instrumentation helpers were then made lifecycle-safe; after a non-wiping cold AVD restart, the full suite passed 164/164. These earlier failures remain troubleshooting history and are superseded by the final complete run. See [the regression cleanup report](ANDROID-REGRESSION-2026-12-04-ACCESSIBILITY-CLEANUP.md).

## Scope and limits

This implements local visibility into the existing outbox and worker state. It does not implement or qualify remote event delivery, provider acknowledgments, conflict resolution, automatic retry policy, sync security, or server reconciliation. Counts are aggregate operational hints; an acknowledged local event is not proof of a bank/provider settlement. CT-30 remains partial. Credit due-date alerts, configurable alert preferences, and automated replenishment remain open. Bluetooth hardware, shop field, independent security, visual authorization, and production deployment gates are unaffected.

## Next work

Continue the next Wave 2 vertical slice from the execution plan. Keep physical-device, field, independent security, and production gates open until separately tested.
