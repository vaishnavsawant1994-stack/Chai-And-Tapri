# Current-source update - CT-30 opt-in periodic reminders - 4 December 2026

Business Alerts can schedule a generic local reminder after explicit opt-in. The 12-hour WorkManager check may be deferred, reads the encrypted local store under a business-operation lease, and does not mutate or upload records. Opt-out is available in the same screen. Latest qualification: API 37 full suite **168/168**, Kotlin/JVM **75/75**, prototype Node **52/52**, backend **39 passed / 10 PostgreSQL-dependent skipped**, builds PASS, lint **0 errors / 215 warnings**. See [implementation report](CT-30-PERIODIC-REMINDER-REPORT-2026-12-04.md). This remains emulator-only and best-effort; no physical-device, production security, Bluetooth, field or full-product claim is made.

Business Alerts can send a user-requested generic Android notification for current locally derived alerts. It reveals no business details and returns to the existing manager-gated screen. Permission denial or Android notification disablement keeps in-app alerts available. Current verification: focused CT-04/CT-30 tests 2/2; Node 52/52; Kotlin/JVM 75/75; API 37 instrumentation 166/166; APK assembly passed; lint 0 errors / 215 warnings. An earlier headless full run failed under System UI ANRs and a stale test assertion; the corrected source then passed the complete windowed run after a non-wiping AVD restart. Evidence: `../test-evidence/2026-12-04/ct30-private-notifications/full-windowed-api37.xml`. This does not qualify automated delivery, physical devices, production security, or the six-wave plan. See [report](CT-30-PRIVATE-NOTIFICATION-REPORT-2026-12-04.md).
# Chai And Tapri OS — Project Progress Audit

## Current-source update ? CT-04 notification permission ? 4 December 2026

Added an explicit Android 13+ notification permission request and status/fallback explanation. System delivery of business events is not implemented; in-app alerts remain available. Visible API 37 focused tests passed 2/2 after the final copy/button update. Kotlin/JVM 118/118, debug/test APK assembly and lint passed (0 errors / 214 warnings); prototype Node 52/52 passed. A 165-test full Android attempt on a headless AVD had 44 UI failures showing `System UI isn't responding`; it is not a full-suite qualification. See [CT-04 report](CT-04-NOTIFICATION-PERMISSION-REPORT-2026-12-04.md).


## Current-source update ? API 37 instrumentation ? 4 December 2026

The final serial-pinned API 37 run passed **164/164, 0 failures/errors/skips** after fixing accessibility-node recycling in the Quick Sale Udhar and supplier-directory instrumentation helpers. Kotlin/JVM **118/118**, APK assembly, and lint (**0 errors / 213 warnings**) also passed. The preceding 157/164 and 163/164 runs were failed attempts and are superseded by this current-source full pass; one intermediate run stalled during emulator launcher/startup instability. See [the regression report](ANDROID-REGRESSION-2026-12-04-ACCESSIBILITY-CLEANUP.md) and ignored JUnit evidence `../test-evidence/2026-12-04/ct30-sync-health/full-suite-after-accessibility-cleanup.xml`. No shop data was used or wiped. This does not qualify Bluetooth hardware, noisy-shop operation, production security, cross-device recovery, or release deployment.

## Current-source update ? CT-30 sync-health alerts ? 4 December 2026

The local outbox/worker summary and owner-only Cloud Sync route are implemented with aggregate, privacy-minimized status. Focused API 37 alert test **1/1** and final full instrumentation **164/164, 0 failures/errors/skips** passed; Kotlin/JVM **118/118**, APK builds passed, lint **0 errors / 213 warnings**. Earlier same-day failures are superseded by the final pass after test-helper node cleanup and a non-wiping AVD restart. Remote sync delivery is not qualified. See [CT-30 report](CT-30-SYNC-HEALTH-ALERTS-REPORT-2026-12-04.md) and [regression cleanup report](ANDROID-REGRESSION-2026-12-04-ACCESSIBILITY-CLEANUP.md).

## Earlier 4 December verification on preceding source (superseded by current-source result above)

A current-source API 37 instrumentation run passed **164/164, 0 failures/errors/skips** in 22m55s after System UI recovery and an isolated AVD RAM increase to 2,048 MiB (no data wipe). The cancellation UI workflow passed alone and in the full suite. Kotlin/JVM **114/114**, debug/test APK assembly, lint (**0 errors / 213 warnings**), and prototype Node **52/52** passed. JUnit is at `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`; ignored copy `test-evidence/2026-12-04/android-system-ui-anr/full-run-164-passed.xml`. Earlier 30-minute ADB timeout and partial 29-test/11-failure attempts are retained as troubleshooting history and superseded by the full pass. CI run [47175538117](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47175538117) predates the new test-only accessibility diagnostic and must rerun after push. Physical Bluetooth/shop testing, independent security review, cross-device recovery and production qualification remain open. See [4 Dec report](ANDROID-REGRESSION-ATTEMPT-2026-12-04-ADB-HANG.md).

## Current-source CAT-051B secret cleanup — 3 December 2026

Restore and backup verification now erase supplied recovery-secret arrays even if maintenance admission is interrupted before their callbacks execute. API 37 focused test **1/1** passed; Kotlin/JVM **114/114**; unit-test/build/lint passed (0 lint errors / 213 warnings). Full Android and Node/backend suites were not rerun. This does not establish physical memory erasure, key-loss/power-loss recovery, or independent security review. See [report](CAT-051B-RECOVERY-SECRET-CLEANUP-REPORT-2026-12-03.md).

## Current-source CT-28 → CT-29 workflow — 3 December 2026

CT-28 now displays a device-date local ledger summary for net sales, staff-declared cash, pending UPI, refunds, expenses, and current receivables, then links to CT-29 for that session's local close date. The date projection is clearly separate from drawer cash reconciliation. Focused API 37 UI instrumentation passed **1/1**; Kotlin/JVM **114/114**; `assembleDebug`, unit-test and lint tasks passed (0 lint errors / 213 warnings). Full Android and Node/backend suites were not rerun. Date totals use device timestamps; this is not verified settlement or a completed calendar-day close. See [route report](CT-28-29-SESSION-REPORT-ROUTE-2026-12-03.md).

## Latest current-source regression — 3 December 2026

After the CT-03 background session-lock change, the full serial-pinned API 37 instrumentation suite passed **161/161**, 0 failures/errors/skips, on `Tapri_Recovery_Isolated` (42m33s). Kotlin/JVM passed **114/114**; debug APK, instrumentation APK and lint tasks passed; lint reported 0 errors / 213 warnings. GitHub Actions run [47144505234](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47144505234) passed its PostgreSQL backend, browser prototype, and Android JVM/build/lint jobs. The CI workflow does not run emulator instrumentation. Full evidence and scope: [Android regression report](ANDROID-REGRESSION-2026-12-03.md).

The complete product remains in development. Physical Bluetooth and shop testing, independent security review, real cross-device recovery, full planned screen/module coverage, and production deployment remain unqualified. Node/backend tests were not rerun locally for this Android-only change.

### CAT-051B current-source clean-install recovery drill

On the separate API 37 `Tapri_Recovery_Clean_2026` AVD, current-source SAF export/restore passed **1/1**, followed by clean-install restore from the preserved encrypted Downloads artifact **1/1**. The app package was absent before Gradle installed a fresh copy. The restore assertions reconciled the synthetic order, tender/refund/credit/repayment, pending UPI, stock, audit, payment, outbox, idempotency and local-key state. Archive size: 303,228 bytes; SHA-256 `2014FEBBFD5AF16B1191F6732B450C0D2E3FD50089058172E7F6B4E20E01BB80`; local ignored evidence under `test-evidence/2026-12-03/cat051b-clean-install/`. The artifact is not committed. This qualifies the tested same-AVD synthetic recovery path only; see [CAT-051B implementation report](CAT-051B-IMPLEMENTATION-REPORT.md).

### CT-04 follow-up — runtime permission grant UI

The new API 37 focused test `devicePermissionsScreenRefreshesAfterRuntimePermissionGrant` passed **1/1**. It tapped the CT-04 request control, accepted the microphone and Bluetooth system prompts, and verified the screen refreshed to show both permissions granted. The expanded suite now has one additional tested method; the full 161-test run above predates this test-only addition. Audio capture, Bluetooth microphone source, and physical device behavior remain unqualified. See [CT-04 report](CT-04-DEVICE-PERMISSIONS-REPORT.md).

## Current-source continuation — CAT-051B unreadable-store startup recovery — 3 December 2026

Owner access now fails closed when encrypted storage cannot be opened: it shows recovery-only actions instead of first-owner enrollment, and a synthetic API 37 test verifies no session, no store overwrite and access to backup restore. Focused instrumentation **1/1**, Kotlin JVM **110/110**, APK builds PASS, lint **0 errors / 211 warnings**. Physical storage/key failures, cross-device/person recovery and independent security review remain open. Details: [report](CAT-051B-UNREADABLE-STORE-STARTUP-REPORT-2026-12-03.md).

## Current-source continuation — CT-17/18 editable purchase-order drafts — 3 December 2026

The Android Procurement workflow now permits revision-checked edits to unsent purchase-order drafts, with audit history and atomic SQLite line replacement. It does not change stock/payables or send a supplier order. Verification: prototype Node **52/52**, Kotlin JVM **110/110**, focused API 37 instrumentation **2/2**, APK tasks PASS, lint **0 errors / 211 warnings**. The full connected Android and backend suites were not rerun for this slice. See [report](CT-17-PURCHASE-ORDER-DRAFT-EDIT-REPORT-2026-12-03.md). The draft remains local-only and the broader project remains incomplete.

**As of 3 December 2026** · Current-source continuation update

This audit records the current verified CT-07 improvement and points to the current broader project status. It does not mark any of the six delivery waves or the complete product finished.

## Current increment — CT-07 retry safety

The Android foreground voice prototype now bounds its optional repeated single-utterance capture: after no-match or timeout it waits 1, 2, then 4 seconds; after the next consecutive miss it stops re-arming and tells the operator to tap Listen or use typed input. Explicit Start, Resume and Listen, plus reviewed Apply/Reject, reset the retry count. No recognized command is automatically applied.

Current-source verification for this Android increment:

- Kotlin JVM: **109/109 passed**.
- Isolated API 37 emulator instrumentation: **1/1 passed** for the updated counter session retry test.
- `assembleDebug`, `assembleDebugAndroidTest`, and `lintDebug`: **PASS**, 0 lint errors / 202 warnings.
- The complete connected Android suite was not run for this increment. A Gradle filter attempt started the custom runner's broad suite and was stopped; the targeted test then passed through direct Android instrumentation.
- Prototype and PostgreSQL tests were not rerun for this Android-only increment. The preceding commit's GitHub Actions run [47123323092](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47123323092) passed its configured jobs. A new CI run is required to qualify this commit remotely.

Details: [CT-07 bounded retry report](CT-07-BOUNDED-REARM-REPORT-2026-12-03.md).

## Product and qualification status

- The Android application and several shopkeeper workflows have emulator-tested slices; this does not mean all 32 planned Android screens or all 28 modules are complete.
- CAT-051B backup/recovery has same-emulator synthetic and process-crash evidence, but remains partial for physical storage/power failure, hardware Keystore failure, cross-device/person/OEM behavior, and independent security review.
- CAT-052 includes backend and local sync foundations with selected isolated PostgreSQL/emulator scenarios. It is not a production multi-device service qualification.
- The owner dashboard remains a partial set of connected screens, not all 20 planned owner screens.
- Voice remains reviewed, one-utterance Android recognition with optional bounded re-arming. Bluetooth microphone source, genuinely uninterrupted listening, noisy-shop accuracy, battery endurance, and field trials remain unqualified.
- Browser visual review remains subject to the existing authorization gate. No production deployment or release qualification is claimed.

The authoritative implementation ledger is [MASTER-IMPLEMENTATION-TRACKER.md](MASTER-IMPLEMENTATION-TRACKER.md), with the integrated history in [PROJECT_PLAN.md](../PROJECT_PLAN.md). The broader project remains in development across the six execution waves.

## Current-source continuation — CT-03 background session lock — 3 December 2026

The native app clears its local authenticated session and routes to local access after five minutes in the background. The timeout uses Android Activity resume/pause lifecycle events and a monotonic clock; in-app navigation is not intended to count as background time. API 37 Home/background/return instrumentation passed **1/1**, Kotlin/JVM **114/114**, debug and instrumentation APK builds PASS, lint 0 errors. The complete connected suite was interrupted before completion and is not claimed as passing; Node/backend suites were not rerun for this Android-only change. This is not an inactivity timeout or independent security review. See [CT-03 report](CT-03-BACKGROUND-SESSION-LOCK-REPORT-2026-12-03.md).
