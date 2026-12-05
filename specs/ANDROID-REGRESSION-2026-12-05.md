# Android current-source regression - 5 December 2026

## Result

`Tapri_Recovery_Isolated` (API 37) completed `connectedDebugAndroidTest` successfully: **174 passed, 0 failed, 0 errors, 0 skipped**, Gradle `BUILD SUCCESSFUL` in 18m06s. The suite includes the current CT-10 Payment UI partial-Udhar case `paymentUiRecordsUdharAgainstSavedCustomerProfile`; that path was also run separately and passed 1/1. JUnit XML: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`; HTML report: `android/app/build/reports/androidTests/connected/debug/index.html`.

GitHub Actions [run 47489907533](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47489907533) completed successfully for commit `7e6848a` with browser prototype, PostgreSQL backend integration, and Android JVM/APK/lint jobs. The local emulator instrumentation suite is additional evidence; hosted CI does not run it.

## Current-source CAT-051B wrong-secret UI retry - focused follow-up

After the full-suite run, the SAF UI recovery test was extended and rerun by itself. `ownerBackupMenuCreatesEncryptedSyntheticBackupThroughSafUi` passed **1/1** (test case 81.615 seconds) on API 37. It exported a real synthetic encrypted archive through Android's Save picker, then tried restoring it with an incorrect secret. The UI reported verification failure; the test confirmed the global write barrier was released and the active two orders, customer-credit balance and tea stock count were unchanged. It then reopened the same file through the Open picker, supplied the correct secret, and completed the actual restore with the existing ledger assertions. This focused test is newer than the 174/174 full run above; a full suite has not yet been rerun after this test-only extension. JUnit at the same XML path above was replaced by the focused result, so the earlier 174-case XML is not retained there.

## Scope

This qualifies the current source for the exercised API 37 emulator test cases, including synthetic shopkeeper workflows, persistence, recovery and transaction tests. It does not qualify real Bluetooth microphone/headset behavior, noisy-shop or field use, physical-device/OEM behavior, hard power loss, actual storage exhaustion, a second physical device/person recovery, independent security review, all six product waves, or production release. CT-10, CAT-051B and the overall product remain partial.
