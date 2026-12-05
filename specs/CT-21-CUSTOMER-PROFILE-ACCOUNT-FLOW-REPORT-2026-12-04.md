# CT-21 customer profile and credit-account linking — 4 December 2026

## Implementation

The customer directory no longer asks the shopkeeper to invent a technical account ID for a new customer. `Create new customer` now assigns an opaque UUID-backed local ID. `Link an existing credit account` lists only distinct anonymous credit IDs that do not already have a profile, and saving a name/contact profile keeps the selected ledger ID unchanged. A profile link does not post a payment, modify a credit balance, or change stock.

Phone capture remains optional and requires the existing explicit consent checkbox. Existing profile and credit-ledger storage paths are reused.

## Verification

- Kotlin/JVM: **123/123 passed**, including unique opaque-ID generation and filtering of already-profiled, duplicate, and blank legacy account IDs.
- Debug APK and instrumentation APK builds: **PASS**.
- Android lint: **0 errors / 218 warnings**.
- GitHub Actions [run 47277806833](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47277806833) passed browser prototype, PostgreSQL backend, and Android JVM/build/lint jobs for commit `fcf2988`.
- API 37 UI qualification: the original attempt was blocked by a system-owned `Pixel Launcher isn't responding` dialog. After rebooting the AVD, the synthetic `Link an existing credit account` UI journey passed **1/1**. It creates a legacy Udhar account, opens the manager-gated directory, links the profile to that exact account, and reopens encrypted storage to verify the profile name and stable account ID while confirming credit balance, order count, and stock remain unchanged. An initial retry exposed a test-only case-sensitive accessibility label comparison (`ADD CUSTOMER`); the matcher now compares case-insensitively. The app's manager gate remains enabled.
- The complete current-source API 37 instrumentation suite subsequently passed **171/171**, including `customerDirectoryAddProfileDialogSavesContactOnlyAfterConsent` and the new account-link test. No failures, errors, or skipped tests. JUnit output is under `android/app/build/outputs/androidTest-results/connected/`.
- Current verification: Kotlin/JVM **123/123**; focused profile-link UI **1/1**; full API 37 instrumentation **171/171**; `testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug` **PASS**; lint **0 errors / 218 warnings**. GitHub Actions [run 47285702867](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47285702867) passed prototype, PostgreSQL backend, and Android JVM/build/lint jobs. CI does not run emulator instrumentation.

## Remaining work

The directory creation, account-link, and new-profile-to-Quick-Sale Udhar paths are emulator-tested. The equivalent Payment-screen customer profile path, every tender/correction combination, and broader CRM remain open. This is a connected workflow improvement, not completion of CT-21/22, Wave 2, or the six-wave product.

## Connected customer creation to Quick Sale Udhar

The synthetic API 37 journey `quickSaleCanCreateCustomerProfileAndContinueUdharCheckout` passed **1/1**. From a staged Quick Sale, it opens the empty customer picker, opens the customer directory, creates a named profile with an application-generated opaque ID, returns to the still-staged cart, selects the new profile for Udhar, and commits the sale. Reopened encrypted storage confirms the order is credit-tendered, the full amount is attached to that profile's receivable, stock is reduced once, and the ledger status is `receivable`. No production screen logic changed for this test-only slice. It does not qualify every tender path or the complete CT-21/Quick Sale modules.

## Payment-screen Udhar against a saved profile

The focused API 37 instrumentation test `paymentUiRecordsUdharAgainstSavedCustomerProfile` passed **1/1**. It seeds a synthetic completed but unpaid order and an existing profile, opens CT-10 Payment, selects that profile from the Udhar picker, accepts the full due, and confirms the screen reports the receivable. After the Payment activity closes, a newly opened encrypted-store model verifies the order's credit amount, zero remaining due, profile balance, and customer-linked `receivable` ledger entry. The test closes the Payment activity before opening the independent persistence reader; an earlier harness attempt read concurrently while Payment held its model and saw stale state. No production payment logic changed. Creating a new profile from Payment and returning to the payment flow remains unqualified. The full Android instrumentation suite was not rerun after this focused test.

## Payment-screen creation and Udhar completion

The focused API 37 instrumentation test `paymentCanCreateProfileAndRecordUdharAfterReturningFromDirectory` passed **1/1**. Starting with a completed unpaid order and no customer profile, the actual CT-10 Payment screen opened the customer directory, created a profile with a generated `cust-` ID, returned to Payment, selected that profile, and recorded the full due as Udhar. After the Payment activity closed, encrypted-store reopen verified the zero due, order credit, customer balance, receivable event and amount, one handover stock movement, and exactly one unit deducted. This result supersedes the earlier statement above that profile creation from Payment was unqualified. It qualifies only this synthetic API 37 path; broader CT-10 tenders and the full module remain partial. JUnit evidence: `android/app/build/outputs/androidTest-results/connected/debug/TEST-Tapri_Recovery_Isolated(AVD) - 17.xml` (focused test result).
