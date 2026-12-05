# CAT-052 cash drawer movement projection - 5 December 2026

## Delivered slice

The encrypted Android outbox now emits each recorded cash-in/cash-out adjustment as a privacy-minimized `cashDrawerMovements` entry. Each entry contains a stable opaque movement ID, stable opaque shift ID, direction, and positive integer paise amount. The free-text reason and local IDs stay on the device. The corresponding shift summary carries the recalculated expected cash.

The backend validates exact fields and bounded amounts, denies cashier submissions, accepts only owner/manager movement events, requires an accepted open shift, and rejects movement-ID reuse across separate envelopes. The owner shift endpoint returns the accepted per-shift movements; the dashboard displays recorded cash-in and cash-out totals beside opening, expected, and counted cash. The view labels all values as device-reported declarations, not independently reconciled cash.

## Verification

| Check | Result |
| --- | --- |
| Backend Node suite | **45 passed, 0 failed, 10 PostgreSQL-dependent skipped** |
| Kotlin/JVM suite | **123/123 passed** |
| Debug APK | **Built** |
| Instrumentation APK (including opt-in live sync test) | **Built** |
| Android lint | **Passed, 0 errors** |
| JavaScript syntax checks for backend and owner dashboard | **Passed** |
| `git diff --check` | **Passed** |
| Live Android-to-PostgreSQL drawer E2E | **Not run** |
| Emulator UI / owner browser visual qualification | **Not run** |

The current local backend test run skipped its 10 database-dependent integration cases because Docker Desktop's executable is present but its Linux engine is not running, and no PostgreSQL client/service or configured endpoint was available. A new opt-in `LiveBackendSyncE2ETest.androidDrawerCashMovementsReachPrivacyMinimizedOwnerShiftProjection` was added and compiled into the instrumentation APK. It registers a synthetic owner, opens a drawer, records a synthetic cash-in, syncs both events to an isolated backend, verifies the owner shift projection, and checks that the local reason/ID are absent. It still needs execution against a disposable PostgreSQL-backed endpoint.

## Boundaries

This is an accepted-event journal projection, not a server-authoritative drawer ledger. The service does not independently prove that the declared cash was physically added or removed, and the displayed aggregate is not profit, bank balance, or a reconciled closing result. The shift owner/operator is not authenticated by these movement records. Existing physical-device, field, independent security, browser visual authorization, deployed-backend, full Android regression, and production gates remain open.
