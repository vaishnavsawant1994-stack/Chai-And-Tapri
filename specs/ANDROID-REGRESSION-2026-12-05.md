# Android current-source regression - 5 December 2026

## Result

`Tapri_Recovery_Isolated` (API 37) completed `connectedDebugAndroidTest` successfully: **174 passed, 0 failed, 0 errors, 0 skipped**, Gradle `BUILD SUCCESSFUL` in 18m06s. The suite includes the current CT-10 Payment UI partial-Udhar case `paymentUiRecordsUdharAgainstSavedCustomerProfile`; that path was also run separately and passed 1/1. JUnit XML: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml`; HTML report: `android/app/build/reports/androidTests/connected/debug/index.html`.

GitHub Actions [run 47489907533](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47489907533) completed successfully for commit `7e6848a` with browser prototype, PostgreSQL backend integration, and Android JVM/APK/lint jobs. The local emulator instrumentation suite is additional evidence; hosted CI does not run it.

## Scope

This qualifies the current source for the exercised API 37 emulator test cases, including synthetic shopkeeper workflows, persistence, recovery and transaction tests. It does not qualify real Bluetooth microphone/headset behavior, noisy-shop or field use, physical-device/OEM behavior, hard power loss, actual storage exhaustion, a second physical device/person recovery, independent security review, all six product waves, or production release. CT-10, CAT-051B and the overall product remain partial.
