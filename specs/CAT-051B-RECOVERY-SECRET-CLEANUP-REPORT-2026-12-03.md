# CAT-051B recovery-secret cleanup on interrupted maintenance admission

## Finding and fix

`PortableSnapshotBackup.restore` and `verify` previously erased the caller's `CharArray` in their inner operation callbacks. If acquiring the global maintenance barrier was interrupted before those callbacks began, the supplied recovery secret was left intact. Both public methods now erase the supplied characters in an outer `finally`, including barrier-acquisition failure. Existing inner cleanup remains harmless and ensures cleanup close to cryptographic use. Export already had this outer cleanup guarantee.

## Verification

- API 37 test `recoverySecretsAreClearedWhenMaintenanceAdmissionIsInterrupted`: **1/1 passed** on `emulator-5554`.
- The test holds a synthetic business-operation lease, starts restore and verify on worker threads, waits until each is blocked at maintenance admission, interrupts it, and asserts failure, secret zeroization, and no stranded maintenance state.
- `testDebugUnitTest assembleDebug lintDebug`: passed. Kotlin/JVM **114/114**; lint **0 errors / 213 warnings**.
- Full connected Android, Node/backend, real storage exhaustion, physical process/power-loss, and hardware Keystore tests were not run by this change.

JUnit: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`.

## Scope

This closes a memory-cleanup path for caller-provided recovery secrets on local code paths. It does not guarantee cryptographic erasure from runtime copies, JVM/Android internals, caller-side copies, or device memory, and is not independent security review or production qualification. CAT-051B remains partial.
