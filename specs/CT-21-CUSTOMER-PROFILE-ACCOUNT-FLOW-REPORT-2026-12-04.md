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
- The full Android instrumentation suite was not run. The separate create-new-customer form was not exercised in this focused run.

## Remaining work

Retry both customer-directory UI journeys after the API 37 AVD is stable. Confirm new-account creation can then be used by the Quick Sale Udhar picker and that linking preserves the credit/payment history. This is a connected workflow improvement, not completion of CT-21/22, Wave 2, or the six-wave product.
