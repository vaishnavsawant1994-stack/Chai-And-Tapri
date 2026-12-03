# CAT-051B — Unreadable Store Startup Recovery Guard

## Delivered

`LocalAccessActivity` now distinguishes a readable database with no owner from a database that cannot be opened. The previous fallback converted every storage exception to `false`, which could present first-run owner enrollment over an unreadable existing store. Storage failure now clears any in-memory local session and shows a recovery-only screen with retry and Backup & Recovery navigation. It does not expose owner enrollment, staff sign-in, or counter access in that state.

Backup & Recovery opens in unauthenticated recovery mode, where restore is available but creating an export from the unreadable local store is not. Restore continues to require the encrypted backup secret, authenticated archive validation, shop-identity checks and explicit replacement confirmation. After restore, the existing flow returns to local authentication before opening the counter.

## Verification

- API 37 instrumentation: **1/1 passed** for a synthetic unreadable encrypted-store startup. The test asserts that owner setup/login controls are absent, the active local session remains unauthenticated, restore is reachable, local backup export is unavailable, and the damaged source file remains byte-for-byte unchanged before and after opening recovery.
- Kotlin JVM suite: **110/110 passed**.
- `assembleDebug`, `assembleDebugAndroidTest`, and `lintDebug`: **PASS**; lint reported **0 errors / 211 warnings**.
- Prototype/backend source was unchanged in this increment. The preceding commit's GitHub Actions run **47133328311** passed all three CI jobs; this increment requires its own post-push CI run.

The instrumentation test uses synthetic invalid database bytes to exercise the fail-closed startup path. It is not a test of physical flash failure, hardware Keystore invalidation, cross-device recovery, or independent security review.

## Remaining CAT-051B gates

This closes a local startup/UI fallback gap only. Physical low-storage and power-loss behavior, hardware key invalidation, second-device/person recovery, OEM transfer behavior and independent security review remain open as recorded in the CAT-051B implementation report. No production or full security qualification is claimed.
