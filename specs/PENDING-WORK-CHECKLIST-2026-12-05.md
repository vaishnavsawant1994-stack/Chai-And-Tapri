# Chai And Tapri OS - Master Pending Work and Qualification Checklist

**Audit date:** 5 December 2026 (Asia/Kolkata)  
**Repository:** `vaishnavsawant1994-stack/Chai-And-Tapri`  
**Plan basis:** the supplied six-wave execution plan and `specs/MASTER-IMPLEMENTATION-TRACKER.md`  
**Purpose:** an evidence-based list of incomplete, unverified, blocked, and not-started work. This is not a claim that any pending item has been completed.

## 1. Evidence baseline and current repository state

### Source and Git state at audit

- GitHub `main` was at `8679776` (`Document current emulator regression status`) when this checklist was prepared.
- The local working tree also contains uncommitted CAT-052 cash drawer movement sync/dashboard changes. Do not treat them as pushed or released until a commit, push, CI result, and any required live integration run are recorded.
- The repository remote is `https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri.git`.
- Use the repository and current tracker as the status authority. Historical audit counts and pasted progress summaries are not current-source test evidence.

### Exact test evidence currently available

- **Historical broad Android:** API 37 instrumentation **174/174** on source commit `7e6848a`. It predates the newer wrong-secret recovery UI assertion and supplier-payment test synchronization.
- **Later focused Android:** wrong-recovery-secret rejection followed by retry with the correct secret passed **1/1**; supplier partial-payment flow passed **1/1** after waiting for the committed-payment confirmation.
- **Latest broad Android attempt:** interrupted after QEMU/AVD stopped responding. No aggregate result was produced. It is neither a pass nor a countable failure result.
- **Current local Kotlin/JVM:** **123/123** passed in the cash-movement slice.
- **Current local backend Node:** **45 passed, 0 failed, 10 PostgreSQL-dependent skipped**. The Docker executable exists but Docker's Linux engine was unavailable; this run did not provide PostgreSQL integration evidence.
- **Current local Android build:** debug APK and instrumentation APK builds passed; lint passed with **0 errors**. This is build qualification, not a runtime or UI qualification for new changes.
- **Current-source CAT-052 drawer cash-in/out live E2E:** added and compiled, but **not executed** against PostgreSQL/Android Emulator.
- **Current green hosted CI evidence:** GitHub Actions run `47494496095` is for commit `1c779b7` and predates the cash-movement feature and checklist. It cannot qualify the current uncommitted changes.

### Important status definitions

- **Implemented** means source code exists.
- **Unit-tested** means the named automated unit/contract cases passed.
- **Build-qualified** means the requested APK or bundle task completed.
- **Emulator-qualified** means the named Android workflow actually ran on the emulator.
- **Integration-qualified** means the real Android/backend/database path ran against a disposable test service.
- **Security-reviewed**, **device-qualified**, **field-qualified**, and **production-ready** require their own evidence. None follows automatically from an APK build or unit suite.

## 2. Six-wave delivery status

### Wave 1 - CAT-051B encrypted recovery and security

**Status: Partial.** SQLCipher, a Keystore-wrapped device-local key, encrypted backup format, SAF UI, a synthetic same-emulator clean-install restore, shop checks, a write barrier, selected fault handling, and process-crash recovery paths are documented. The wrong-secret/no-replacement/retry UI path has focused evidence. The broadest current-source regression is not green after the latest changes.

- [ ] Run a full exact-source API 37 serial instrumentation suite and retain JUnit/HTML artifacts after the latest test/code changes.
- [ ] Run the actual current app UI export and restore flow with a complete synthetic dataset and reconcile all order, tender, credit, refund, repayment, stock, movement, audit, idempotency, and outbox records.
- [ ] Re-run clean-install restore for the current schema and exact source revision; verify new device-local Keystore material and shop identity.
- [ ] Exercise failure injection for malformed/truncated backup, wrong secret, invalid authentication tag, unsupported schema, wrong-shop backup, cancellation, duplicate/retry, missing key, simulated key invalidation, and staged replacement failure.
- [ ] Exercise write barrier races against every present mutation path: sales, typed/voice commands, fulfillment, payments, refunds, customer credit/repayment, catalogue, stock, purchasing, supplier payment/return, expenses, drawer movement, close, background workers, and sync acknowledgments.
- [ ] Exercise interrupted export, each restore journal transition, rollback, post-replacement verification, low-storage behavior, sidecar collisions, and process death. Fault-injection is not proof of physical power loss or true storage exhaustion.
- [ ] Review cleanup of plaintext temporary files/WAL/journal/backup artifacts and error/log redaction.
- [ ] Complete a second-device and second-person recovery drill when an authorized separate device/installation and recovery holder are available.
- [ ] Obtain an independent security review. Internal self-review is not independent review.
- [ ] Keep physical hardware key invalidation, hard power-loss, actual low-storage, OEM transfer, cross-device/person, and production security gates explicitly open until evidenced.

### Wave 2 - Android shopkeeper application, CT-01 through CT-32

**Status: Partial.** Many native screens and selected persistent workflows exist. The tracker describes each as partial; it does not claim the full CT suite or all-day operation is done.

#### Onboarding, access, home

- [ ] **CT-01 Welcome:** qualify first-run, existing shop, local login, recoverable unreadable-store state, no accidental new-owner enrollment, and restore entry after process restart.
- [ ] **CT-02 Shop Setup:** connect identity, business type, locale/currency, catalogue and opening stock setup; validate required fields, edits, audit and restart persistence.
- [ ] **CT-03 Login/Staff:** close role/permission matrix for every sensitive action; add safe PIN reset/revocation, lifecycle policy, background timeout semantics, cloud identity binding, lockout recovery, and audited denial tests.
- [ ] **CT-04 Permissions:** qualify allow, deny, permanent deny, revocation, API-level variation, fallback, camera/microphone/Bluetooth/notification behavior on supported real Android devices and OEMs.
- [ ] **CT-05 Shop Home:** complete actionable, date-scoped views with explicit device-clock limitations, low-stock, open orders, pending UPI, customer dues, expenses and closing navigation; do not imply profit or verified collections.

#### Sales, orders, payment, correction

- [ ] **CT-06 Quick Sale:** complete accessible fast checkout, product/cart edge cases, offline operation, repeated sale, errors, cancellation/retry, correct stock event, role checks, receipt, customer credit and complete tender test matrix. Physical barcode/camera and end-to-end shop-day testing remain separate.
- [ ] **CT-07 Voice Counter:** qualify actual supported language/provider matrix, review/edit/reject, aliases, ambiguity, duplicate transcripts, pause/stop, permission failure, typed fallback and session interruption. Current segmented SpeechRecognizer path is not continuous Mode B2.
- [ ] **CT-08 Live Orders:** complete multi-order conflict/error/search/filter/empty/loading states, partial handover and concurrent revision recovery; usability and accessibility review.
- [ ] **CT-09 Order Details:** finish all edit/refund/correction paths, reason capture, role matrix, post-fulfillment constraints, stale revision, audit and returnability policy; avoid unauthorized discounts/repricing.
- [ ] **CT-10 Payment:** complete all cash/UPI-pending/observed-UPI/split/partial/Udhar/refund/repayment combinations, customer selection/creation, receipts, retry, no fabricated provider verification and live sync projection. Current focused partial Udhar tests do not qualify every tender path.
- [ ] **CT-11 Sales History:** improve filter/date semantics, payment/refund details, local-clock/undated legacy disclosure, export/reopen, accessibility and broader current-source regression.
- [ ] **CT-12 Refund/Correction:** finish all refund allocation combinations across cash, receivable, pending UPI, observed collections and previous refunds; stock returnability; manager/owner authorization; stale revisions; interrupted writes; history and reports.

#### Products, stock, procurement

- [ ] **CT-13 Product Catalogue:** full category/brand/variant, tax where applicable, units/conversion, inactive/archive, duplicate detection, permissions, import/export and safe sync behavior.
- [ ] **CT-14 Product Editor:** complete price/cost/aliases/barcode and unit conversion constraints, validation, migrations, access, cost history and sync; current purchase conversion is constrained (integer factors/base-unit cost), with no lot/expiry or recipe cost layers.
- [ ] **CT-15 Inventory:** movement drilldown and actionable reorder workflows, count uncertainty, waste/damage/returns, accurate unknown versus zero stock, multi-unit clarity, and audit.
- [ ] **CT-16 Stock Count:** multi-session/staged count, interruption/resume, variance approval, export and sync reconciliation, staff attribution; real stock-count accuracy requires shop trials.
- [ ] **CT-17 Purchase Orders:** edit/save drafts, supplier confirmation/channel, short/rejected delivery, returns/corrections, price history and role controls.
- [ ] **CT-18 Receive Stock:** accepted/rejected quantities, corrections/returns, duplicate invoices, reconciliation and cost allocation; OCR is absent and must remain draft-plus-verification if added.
- [ ] **CT-19 Dealer Directory:** dedupe/matching, role policy, contacts/consent, cloud identity mapping and full ledger navigation.
- [ ] **CT-20 Dealer Details:** due dates, payment corrections, receipt/refund/return reconciliation, attachment policy and provider verification boundaries.

#### Customers, credit, expenses, drawer, operations

- [ ] **CT-21 Customer Directory:** safe deduplication, profile deletion/retention, consent revocation evidence, dates, messaging consent and synced opaque identity lifecycle.
- [ ] **CT-22 Customer Details:** complete privacy, correction, profile deletion, local/cloud history and trusted-time behavior.
- [ ] **CT-23 Udhar Ledger:** dated dues, adjustments/corrections, exports, aging policy, reversal, reminders and reconciled balances.
- [ ] **CT-24 Repayment:** all tender splits, FIFO allocation, refund/reversal interaction, duplicate payment, receipts, provider status and role tests.
- [ ] **CT-25 Expenses:** recurring/attachments/approval/staff attribution/sync and reliable date handling. Do not include unverified costs in profit.
- [ ] **CT-26 Cash Register:** multiple drawers, full sale/expense/refund/adjustment linkage, exact expected-versus-counted reconciliation, authorization and session/day boundaries. Current drawer is single-session; cash entries remain declarations.
- [ ] **CT-27 Staff Shifts:** authenticate recipient identity end-to-end, remove reliance on free-text receiver labels, multiple drawers, role/cloud identity, attendance only if separately specified, handover and variance audit.
- [ ] **CT-28 Daily Closing:** true business-day calendar/timezone policy, full cash/UPI/credit/expense/refund/stock reconciliation, unresolved discrepancies and owner approval; estimates must remain visibly estimated and separate from sales.

#### Reporting, alerts, settings

- [ ] **CT-29 Daily Reports:** date/timezone/accounting semantics, full tender/refund/expense/credit/supplier/stock coverage, reconciliation and exports; no profit/tax claims without complete inputs.
- [ ] **CT-30 Alerts:** due dates, preferences, background delivery guarantees, sync/recovery failures, low-stock policy, privacy and physical/OEM/battery tests.
- [ ] **CT-31 Voice Settings:** provider capability, real mixed language/local vocabulary, confirmation policy, privacy, device routing and actual continuous mode settings.
- [ ] **CT-32 Shop Settings:** device management, roles, branches, locale/timezone, sync, backup, compliance and settings audit; current profile editor covers a subset only.

### Wave 3 - CAT-052 backend and authenticated synchronization

**Status: Partial.** A local PostgreSQL backend, authenticated sessions/devices, tenant scoping, append-only event journal, revision conflict records, Android encrypted outbox, retry/background work, catalogue pull, and selected owner projections/E2Es exist. The backend is not a full server-authoritative accounting ledger, and production sync is not qualified.

- [ ] Re-run all restricted-role PostgreSQL integration tests on a disposable fresh PostgreSQL instance with all migrations and runtime grants; current local 10 PostgreSQL-dependent tests were skipped because Docker's engine is unavailable.
- [ ] Run the Android-to-PostgreSQL E2E for the current uncommitted cash drawer movement slice; verify shift linkage, duplicate protection, role checks, no private reason/ID leakage and owner view.
- [ ] Reconcile the supported event allow-list with every persisted Android business mutation; enumerate supported, blocked, ignored and intentionally local-only event types in one contract matrix.
- [ ] Complete server validation and projections for the needed financial, inventory, purchase, supplier, customer, shift, expense, cash and refund records without treating an event journal as an authoritative ledger.
- [ ] Complete the relevant unsynced data behavior, server revision base persistence, retries/backoff/airplane mode/ack loss, restart recovery, outbox retention, batch limits and idempotent server replay tests.
- [ ] Complete two-device offline overlapping sale/stock/payment tests; define conflict resolution with audit and no last-write-wins loss; implement owner/operator conflict review and safe repair.
- [ ] Link local owner/staff identities to cloud identities without trusting local role claims; test device registration, invitation acceptance, revocation, session expiry, and least privilege.
- [ ] Validate current server catalog prices at sync or explicitly define a safe conflict/price history contract; offline price policy remains a business decision.
- [ ] Test tenant/shop/branch isolation across every route, not just core sync and selected dashboards; verify revocation and wrong-shop denial.
- [ ] Add rate limiting/abuse controls, operational secrets, deployment TLS, monitoring, database backup/restore and incident recovery before any deployment.
- [ ] Execute all live Android/backend tests only against disposable synthetic PostgreSQL/HTTPS fixtures; never use production data.
- [ ] Keep deployed service, full domain projection, all-domain parity, multi-device resolution, production identity/security, and production operational gates open.

### Wave 4 - Owner dashboard, OW-01 through OW-20

**Status: Partial.** Current web dashboard/API provides selected projections and owner controls. Visual review remains pending; several views are projections of accepted sync events only and omit unsynced/local records.

- [ ] **OW-01 Overview:** complete daily/shop-local date filters, full accepted and unsynced reconciliation, accurate collections and stock scope, loading/empty/error states, visual review.
- [ ] **OW-02 Sales:** local timezone, refunds, credits, tender states, date completeness, sync freshness, accessible charts/table and visual testing.
- [ ] **OW-03 Profit:** proper cost layers, opening inventory, recipes, returns, all attributable expenses, time period, tax rules and reconciliation before calculating profit; otherwise keep profit explicitly unavailable.
- [ ] **OW-04 Cashflow:** include drawer sessions, cash-in/out, opening/closing, customer credit, refunds, supplier payments, cash versus UPI settlements, and sync boundaries; clearly separate accepted staff declarations from verified money.
- [ ] **OW-05 Product Performance:** date attribution, units, cost completeness, inventory linkage, return handling, pagination and visual qualification.
- [ ] **OW-06 Inventory:** unit metadata, purchase cost/valuation policy, inventory status/unknowns, full stock movement and reorder rules; current visual and integration qualification is open.
- [ ] **OW-07 Supplier Analysis:** contacts/detail only under approved privacy scope, full receipt/payment/return/correction ledger and reconciliation; no bank verification claims.
- [ ] **OW-08 Customer Balances:** complete ledger/reversals/aging and consent/privacy; no customer PII in projections by default.
- [ ] **OW-09 Staff/Permissions:** Android/cloud identity binding, least-privilege operation matrix, email verification/delivery decision, complete audit and browser visual tests.
- [ ] **OW-10 Shifts/Attendance:** authenticated employee identity and attendance policy; do not call anonymous cash sessions attendance/payroll.
- [ ] **OW-11 Approvals:** not started; define approvable operations, separation of duties, revisions, audit and rejection/expiry flows.
- [ ] **OW-12 Audit:** complete business-action audit scope, integrity/tamper evidence, actor mapping and event detail drill-down; current accepted-sync metadata is not a full employee audit.
- [ ] **OW-13 Owner Insights:** deterministic/source-linked data only; forecasting and generative AI are unbuilt; uncertainty/missing data, permission, privacy and action-approval requirements.
- [ ] **OW-14 Branches:** branch switching, consolidated reports/transfers and cross-branch accounting; test isolation and revoke sessions. Current directory/create/revoke does not consolidate finances.
- [ ] **OW-15 Reports/Exports:** full reconciled export scope, local dates, account/tax suitability, page completeness, download/browser tests and privacy.
- [ ] **OW-16 Configuration:** complete language, timezone, product, permissions, integrations, compliance and sync settings; currently only business/branch names are editable in the tracked slice.
- [ ] **OW-17 Subscriptions:** not started; product packaging, pricing validation, provider, entitlement, cancellation/refund and billing security decisions.
- [ ] **OW-18 Integrations:** not started; provider contracts, least-privilege scopes, credentials, webhook verification, retry and revoke flows.
- [ ] **OW-19 Backup/Recovery:** not started for cloud dashboard; design must not confuse with Android local encrypted backup or device-bound keys.
- [ ] **OW-20 Help/Support:** not started; support intake, redacted diagnostics, consent, retention and no sensitive payment/recovery secrets.
- [ ] Run authorized browser visual/usability/accessibility tests across desktop, phone-width, keyboard, screen-reader semantics, loading, empty, error, session-expiry and download paths. The earlier CAT-046 authorization restriction remains; do not bypass it.

### Wave 5 - four selling modes and automation

- [ ] **Mode A Quick Sale:** complete counter-time usability, tap latency, offline commit, cart recovery, fast repeats, stock boundaries and complete payment combinations.
- [ ] **Mode B1 Voice:** qualify actual microphone/provider/language/device behavior, Hindi/Marathi/English/Hinglish/Devanagari, local alias conflicts, confirmation, correction and typed fallback.
- [ ] **Mode B2 Continuous Bluetooth:** native audio source routing, foreground session lifecycle, explicit start/pause/resume/stop, actual headset microphone, call interruption, disconnection/reconnect, process death, screen lock, command boundaries, multiple numbered order safety, battery and thermal use. Current re-armed single-utterance recognizer is not continuous recognition.
- [ ] **Mode C Barcode/QR:** qualify camera permission and real image decode on physical devices, unknown/duplicate codes, product versus payment QR distinction, low light, damaged labels, latency and cart integration. Current synthetic/keyboard test coverage is not physical camera qualification.
- [ ] **Mode D Reconciliation:** opening/closing count, estimates and recorded sales separation, stock variance versus waste/damage/theft/count error, approvals, no inferred product details and cash/UPI reconciliation. Do not manufacture transactions from totals.
- [ ] Test every mode against the same shared business command engine, price catalogue, transaction IDs, idempotency and audit trail.
- [ ] Keep AI forecasts/invoice OCR/purchases as proposals pending explicit owner confirmation; no money transfers or supplier orders by prediction alone.

### Wave 6 - integration, quality, security and release

- [ ] Complete end-to-end synthetic journeys listed in Section 5.
- [ ] Establish one reproducible clean environment CI covering prototype, backend unit + restricted-role PostgreSQL integration, Android JVM, APKs, lint, instrumentation where possible, owner web tests and static/security checks.
- [ ] Re-run current-source Android full regression after focused additions; archive exact XML/HTML and logs per commit; investigate AVD/QEMU instability separately from app defects.
- [ ] Add cross-language transaction differential tests that compare final ledgers and invariants, not just parsed intents.
- [ ] Test all database migrations from supported historical versions and interrupted upgrades with preservation assertions.
- [ ] Add load/performance/battery/storage/network interruption tests appropriate to release scope.
- [ ] Run accessibility and responsive UI verification after authorized browser review.
- [ ] Perform dependency/SBOM/vulnerability review, secret scan, data-retention review, tenant isolation review, permission/authorization audit and independent security review.
- [ ] Define production infrastructure, backup/restore, monitoring, incident response, upgrade/rollback, data export/deletion and support operations. No production deployment has been authorized or qualified.
- [ ] Verify Android signing and release artifact provenance; separate debug from release; test upgrade path, backup exclusions and Play policy only if distribution is planned.
- [ ] Complete real-device compatibility and low-end Android performance tests.
- [ ] Complete real-shop pilot with owner/staff consent and synthetic or explicitly authorized shop data; measure speed, correction/error rate, missed transactions, reconciliation variance, adoption, battery and support needs.
- [ ] Keep real Bluetooth, noisy-counter, physical recovery, independent review and deployment gates open until proven.

## 3. All 52 planned screens - pending acceptance checklist

All 52 screens are **partial or not started**, not production-complete. The CT list below gives each screen's next meaningful completion checks; OW checks are in Wave 4.

| Screen | Status | Pending acceptance checks |
| --- | --- | --- |
| CT-01 Welcome | Partial | First-run/existing-shop routing, fail-closed recovery, return from restore, auth and process restart. |
| CT-02 Shop Setup | Partial | Full catalogue/opening stock setup, validation, restart, audit and onboarding completion. |
| CT-03 Access | Partial | Complete permission matrix, reset/revocation, identity binding and all sensitive-action tests. |
| CT-04 Permissions | Partial | Denial/permanent denial/API/OEM/device tests and fallback qualification. |
| CT-05 Home | Partial | Accurate actionable owner day view, date semantics, reconciliation and accessibility. |
| CT-06 Quick Sale | Partial | Complete sale journey, offline/retry/errors/a11y, all tenders, stock, shop-day field test. |
| CT-07 Voice | Partial | Actual multilingual device qualification and native B2 continuous mode. |
| CT-08 Orders | Partial | Concurrent-order, conflict, queue and accessibility/error qualification. |
| CT-09 Details | Partial | Full edits/refunds/authorization/stale revision/audit matrix. |
| CT-10 Payment | Partial | All split/partial/tender/credit/refund paths and live sync; no provider verification invention. |
| CT-11 History | Partial | Complete filter/date/export/legacy semantics and current-source regression. |
| CT-12 Refund | Partial | Full allocation matrix, stock return policy, role, interruption and audit. |
| CT-13 Catalogue | Partial | Variants/categories/tax/archival/import/permissions/sync. |
| CT-14 Product Editor | Partial | Cost/alias/barcode/unit migration and conversion, lots/expiry/recipe integration. |
| CT-15 Inventory | Partial | Full movement drilldown, waste/damage/reorder and unit clarity. |
| CT-16 Count | Partial | Resume/stage/approval/sync and real count accuracy. |
| CT-17 Purchase Orders | Partial | Draft edit, short delivery, supplier confirmation and corrections. |
| CT-18 Receive Stock | Partial | Accepted/rejected quantities, costs, receipt correction/return and invoice lifecycle. |
| CT-19 Dealers | Partial | Dedupe, permission, cloud identity, contact and full ledger. |
| CT-20 Dealer Details | Partial | Due dates, payment corrections, return reconciliation and provider state. |
| CT-21 Customers | Partial | Dedupe, privacy lifecycle, consent evidence, dated history and messaging policy. |
| CT-22 Customer Details | Partial | Full profile lifecycle, correction, consent and trusted dates. |
| CT-23 Udhar | Partial | Due policy, corrections, reminders, aging and exports. |
| CT-24 Repayment | Partial | All tenders, refund interactions, duplicates, receipt and provider state. |
| CT-25 Expenses | Partial | Recurrence, attachments, approvals, actors, sync and complete date treatment. |
| CT-26 Cash Register | Partial | Multi-drawer/role/day scope, full cash event reconciliation and device tests. |
| CT-27 Shifts | Partial | Verified receiver identity, cloud role/actor, multiple registers and complete shift rules. |
| CT-28 Close | Partial | Full business-day close, UPI/expense/stock/credit reconciliation and approval. |
| CT-29 Reports | Partial | Complete reconciled daily/period reports, dates, export and no unsupported profit/tax. |
| CT-30 Alerts | Partial | Due-date/preferences/reliability/privacy/OEM/battery and actionable resolution. |
| CT-31 Voice Settings | Partial | Real provider/device capabilities, alias validation and B2 privacy/session config. |
| CT-32 Shop Settings | Partial | Device, branch, locale/timezone, compliance, permissions, backup and sync settings. |
| OW-01 Overview | Partial | Reconciled scope/date/filter, all records and browser review. |
| OW-02 Sales | Partial | Full date semantics/refunds/credits/tender freshness and visual test. |
| OW-03 Profit | Partial | Complete cost/expense/valuation method or keep profit unavailable. |
| OW-04 Cashflow | Partial | Drawer/open-close/credit/supplier/refund/payment scope and verified-vs-declared labels. |
| OW-05 Products | Partial | Date/cost/returns/units and complete browser test. |
| OW-06 Inventory | Partial | Unit/valuation/reorder/full movements and browser test. |
| OW-07 Suppliers | Partial | Full reconciled ledger, approved identities and corrections. |
| OW-08 Customers | Partial | Complete receivable/reversal/aging without unnecessary PII. |
| OW-09 Staff | Partial | Verified identity, least privilege, complete audit and visual workflow. |
| OW-10 Shifts | Partial | Authenticated attendance policy; never imply anonymous summaries are attendance. |
| OW-11 Approvals | Not started | Define approvals, separation of duties, expiry, rejection, audit and revision handling. |
| OW-12 Audit | Partial | Complete actor/action integrity and details beyond accepted sync-event metadata. |
| OW-13 Insights | Partial | Source-grounded only; predictions/AI unbuilt and visual review open. |
| OW-14 Branches | Partial | Branch switching, transfers, consolidated accounting/reports and cross-branch tests. |
| OW-15 Exports | Partial | Complete reconciled report files, date/privacy/download/browser verification. |
| OW-16 Configuration | Partial | All business settings; names only currently qualified. |
| OW-17 Subscription | Not started | Commercial model, entitlements, billing provider, cancellation/security. |
| OW-18 Integrations | Not started | Provider contracts, credentials, verification, webhooks, revoke/retry. |
| OW-19 Cloud Recovery | Not started | Separate cloud recovery model, authorization and recovery lifecycle. |
| OW-20 Support | Not started | Redacted diagnostics, consent, access, retention and support operations. |

## 4. Business module inventory - completion still open

No module below should be represented as production-complete. Several have working subsets; remaining module breadth is:

1. [ ] Business onboarding and business/shop identity lifecycle.
2. [ ] Quick sales with complete cashier-speed and operational qualification.
3. [ ] Live order queue, fulfillment, correction and all payment states.
4. [ ] Multilingual voice command and genuine B2 continuous operation.
5. [ ] Product catalogue, variants, pricing, taxes, units and lifecycle.
6. [ ] Inventory movements, expiry/lot, waste, recipes and valuation.
7. [ ] Purchase orders, receiving, rejection, returns and correction.
8. [ ] Supplier/dealer identity, balances, terms, statement and settlement.
9. [ ] Customer profile/privacy lifecycle and transaction history.
10. [ ] Udhar ledger, due/aging/adjustment and repayment/reversal.
11. [ ] Cash/UPI/provider integration, reconciliation and drawer controls.
12. [ ] Expenses, evidence, recurring entries, approval and attribution.
13. [ ] Daily close, estimates, discrepancies and owner signoff.
14. [ ] Full evidence-based sales/stock/finance reports.
15. [ ] Food recipes, ingredient consumption, production and wastage.
16. [ ] Staff identity, access, attendance/shifts and payroll boundaries.
17. [ ] Reconciled accounting/COGS/payables/receivables/cashflow exports.
18. [ ] Procurement recommendations with owner approval.
19. [ ] Owner intelligence/AI with data sufficiency, source links and uncertainty.
20. [ ] Document storage/OCR draft review and compliance tracking.
21. [ ] Alert preferences, due/expiry/sync/recovery workflows.
22. [ ] Multi-shop transactions, transfers and consolidated reports.
23. [ ] Supplier portal/order confirmation.
24. [ ] Optional customer service, ordering/loyalty subject to regulated-product limits.
25. [ ] Authorized payment, messaging, scanner and accounting integrations.
26. [ ] Compliance feature scope, records and jurisdiction review.
27. [ ] System administration, subscriptions, data retention and operations.
28. [ ] Support, diagnostics, incident and recovery operations.

## 5. Required end-to-end test journeys

All use synthetic data and current source. Run at unit, database/integration, Android UI, sync and restart scopes as appropriate.

### A. Cash sale

- [ ] Configure product and opening stock.
- [ ] Open drawer/shift and record opening float.
- [ ] Make one sale through Quick Sale and one through Live Orders.
- [ ] Record staff-declared cash and hand over items.
- [ ] Verify one order, one collection, one stock decrement, audit and outbox entry.
- [ ] Force-stop/reopen and verify exact balances and idempotent retry.
- [ ] Close and count cash; verify expected/count/variance source events.
- [ ] Sync and verify owner dashboard accepted projection remains clearly declared.

### B. Udhar and repayment

- [ ] Create/select profile under consent and access policy.
- [ ] Record sale with partial cash + partial receivable.
- [ ] Verify order due, credit state, customer receivable and payment ledger.
- [ ] Record partial repayment with an allowed method, allocate FIFO, issue receipt.
- [ ] Record refund/credit reversal and prove no over-reversal or duplicate settlement.
- [ ] Restart, export/restore and sync; reconcile local and accepted remote totals.

### C. Purchase and inventory

- [ ] Create supplier and configured product/purchase units.
- [ ] Draft/edit a multi-item order; verify draft alone changes neither stock nor payable.
- [ ] Receive partial and final quantities; test short/rejected delivery and invoice duplicates.
- [ ] Verify unit conversion, stock movements, cost snapshots, supplier payable and audit.
- [ ] Make partial supplier payments/returns and verify payable never becomes inconsistent.
- [ ] Restart and sync; owner supplier/inventory projection reconciles without exposing private notes/contact.

### D. Refund/correction

- [ ] Refund one item of a multi-line sale across collected cash, credit and pending UPI states.
- [ ] Test staff-declared cash refund confirmation, customer credit reversal allocation, eligible stock restock and non-returnable consumed item.
- [ ] Reject excess, repeated, stale-revision, unauthorized and duplicate refunds.
- [ ] Verify original payment records remain and corrections append compensating ledger/audit entries.
- [ ] Verify all balances after crash/reopen/backup restore/sync.

### E. Daily close and shifts

- [ ] Open drawer and authenticated staff shift; record sales, expenses, refunds, cash-in/out and cash-out.
- [ ] Record pending UPI, Udhar and unresolved orders separately.
- [ ] Count denominations, compare expected to counted, and preserve variance without silent adjustment.
- [ ] Verify close review and report date/timezone policy; test owner review and permissions.
- [ ] Sync shift/movements and confirm owner report labels device-reported declarations.

### F. Offline to online and two devices

- [ ] Run airplane-mode sales, credit, repayment, stock, purchase and expenses.
- [ ] Force-stop/reopen while offline; verify no loss and clear outbox state.
- [ ] Reconnect; interrupt after server commit but before acknowledgment; retry with no duplicate.
- [ ] Revoke device/session and verify the behavior for queued and unsent work.
- [ ] Run two devices with stale shared stock/order/customer records; record conflict, no silent merge, safe review and audited resolution.
- [ ] Verify shop/branch/tenant isolation and owner projection only after accepted events.

### G. Backup/recovery

- [ ] Complete a synthetic business day, export through SAF, verify external file and hash.
- [ ] Restore into fresh app-private storage with correct secret and new device key.
- [ ] Reject wrong secret/wrong shop/corrupt/truncated/unsupported archive with no active-data change.
- [ ] Interrupt each stage, restart and verify rollback/finalize and barrier state.
- [ ] Verify all ledgers, revisions, unique IDs, audit, outbox and replay after restore.
- [ ] Separately qualify hardware key loss, real low storage, power loss and cross-device/person recovery.

### H. Voice, scan and counter conditions

- [ ] Feed Hindi, Marathi, English, Hinglish and Devanagari scripts through real microphones on named devices.
- [ ] Add/remove items, name order numbers, mark ready/given, record cash, UPI pending, Udhar/repayment and undo.
- [ ] Test ambiguous two-order phrases, repeated recognition, customer conversation false triggers, noise, no match and cancellation; no unreviewed financial mutation.
- [ ] Test actual Bluetooth microphone routing, calls, disconnection, lock, background restrictions, heat/battery, realistic run duration.
- [ ] Test real barcode/QR in low light, unknown code, damaged label, duplicate code and fast checkout.
- [ ] Run timed counter observations with shopkeeper consent; record speed, corrections, missed sales, latency, adoption and close variance.

## 6. Comprehensive automated and manual test checklist

### Code/unit/contract

- [ ] Prototype business rules and parser tests.
- [ ] Kotlin transaction invariants and parity fixtures against JavaScript.
- [ ] Integer paise, rounding, overflow, stock bounds, state-transition and audit invariants.
- [ ] Idempotency on every command family and on every sync envelope/event ID.
- [ ] Contract allow-list, schema compatibility and privacy/PII exclusion tests.
- [ ] Backend authorization matrix for owner/manager/cashier/wrong-shop/revoked device.
- [ ] Frontend table/chart/export renderers with missing/unknown/error/empty states.
- [ ] Voice normalization, local aliases, confidence/ambiguity and duplicate results.

### Persistence/security/recovery

- [ ] Every schema migration from supported versions, preserving data/counts and encryption.
- [ ] Atomic transactions/rollback for injected database failure.
- [ ] Force-stop/restart offline; power loss (physical qualification separately).
- [ ] SQLCipher ciphertext verification and no plaintext in temp/WAL/export paths.
- [ ] Key missing/invalidation/unavailable fail-closed behavior; no silent reset.
- [ ] Backup wrong secret/tamper/corruption/schema/shop/replay and staged rollback.
- [ ] Write barrier admission, in-flight draining, release after every success/failure/cancel/restart.
- [ ] Secrets/PII absent from logs, analytics, crash reports, screenshots and exports.
- [ ] Auto Backup / device transfer exclusions and restore behavior per Android OS.

### Backend/database/sync

- [ ] Fresh PostgreSQL migrations plus restricted runtime grants/role.
- [ ] RLS and tenant/shop/branch isolation on every route and entity.
- [ ] Auth registration/login/lockout/logout/expiry/device revocation/role change.
- [ ] Idempotent retry after lost acknowledgment; altered event ID/command conflict.
- [ ] Revision conflict, queue ordering, cursor monotonicity and restart recovery.
- [ ] Cashier cannot send owner/manager-only catalog, expense, procurement, refund, cash adjustment or close actions as specified.
- [ ] Two-device stock/order/credit concurrency and review resolution.
- [ ] Event limits, payload limits, rate/abuse protection and timeouts.
- [ ] Dashboard sums reconcile accepted event IDs exactly once and exclude unsupported/unaccepted data.
- [ ] Current new cash movement live E2E; PostgreSQL not run locally yet.

### Android UI/emulator

- [ ] Clean build `clean assembleDebug testDebugUnitTest assembleDebugAndroidTest lintDebug`.
- [ ] Verify booted AVD in `adb devices -l` before instrumentation.
- [ ] Run serial API 37 `connectedDebugAndroidTest`; record test XML/HTML and device logs.
- [ ] Run every focused CT vertical slice on the current source, not historical artifacts.
- [ ] Test UI taps/back/rotation/process death/permissions/focus/error/empty/loading/maintenance states.
- [ ] Install fresh package for clean-install restore only after preserving valid test backup.
- [ ] Record QEMU/System UI ANR separately from app assertions; do not convert interrupted suites into pass/fail totals.
- [ ] Test supported API levels and low-memory performance; emulator is not physical hardware evidence.

### Owner web and accessibility

- [ ] Run unit/static and PostgreSQL-backed route tests.
- [ ] Authorized Playwright/manual browser review on desktop/tablet/phone widths.
- [ ] Keyboard-only focus order, labels, contrast, zoom, screen reader semantics and no hover-only controls.
- [ ] Loading/empty/error/retry/session expiry/wrong shop/branch and stale data states.
- [ ] CSV encoding, formulas, money/date/timezone, full paging, download completion and privacy.
- [ ] Responsive tables, no clipped amounts/identities, chart text equivalents.

### Release/security/field

- [ ] Dependency vulnerability/SBOM and secret scanning.
- [ ] Independent security assessment; threat model, tenant escape, key/backup and auth review.
- [ ] Privacy and data retention review; customer consent and regulated product controls.
- [ ] Low-cost Android physical performance, battery and offline recovery.
- [ ] Physical headset/mic and noisy shop trial.
- [ ] Shopkeeper pilot and all-day reconciliation.
- [ ] Production deployment approval, secrets, TLS, rate limits, backups, monitoring, alerting, incident and rollback plan.
- [ ] Release signing, upgrade path, artifact integrity and distribution checks.
- [ ] Confirm no unresolved data-loss, accounting, authorization or critical security defects.

## 7. Recommended execution order (dependencies and gates)

1. [ ] **Save and publish the in-progress CAT-052 drawer movement slice** only after reviewing its full diff, rerunning tests, executing PostgreSQL integration when available, recording exact outcomes, then committing/pushing to `vaishnavsawant1994-stack/Chai-And-Tapri` and checking the resulting hosted CI.
2. [ ] **Restore a reliable exact-source Android regression loop:** reboot/recreate only the isolated disposable AVD if its live state is terminal, run targeted tests, then run the serial full suite, archive exact JUnit/HTML/device evidence; do not claim the prior 174/174 on new source.
3. [ ] **Complete CAT-051B current-source recovery matrix:** wrong secret, corrupt/wrong-shop/unsupported file, write barrier race, rollback/restart, clean-install ledger reconciliation; document remaining physical-only and independent-review gates.
4. [ ] **Finish CT-01-12 connected Android workflows** in dependency order and prove cash sale, Udhar/repayment, refund, offline restart and history journeys through actual screens.
5. [ ] **Complete remaining CT-13-32 operational workflows**: product/inventory, receiving/procurement, customers/credit, expenses/cash/shifts/close, reports/alerts/settings.
6. [ ] **Close CAT-052 contracts and live tests:** exact allowed data, role mapping, multi-device conflict workflow, full current event coverage, acknowledgments/retries/outbox and accepted projections.
7. [ ] **Complete OW-01-20 owner views**, prioritizing reconciliation, role/access, audit, reporting, approvals and branch limitations; perform authorized browser usability and accessibility review.
8. [ ] **Qualify Modes A/B1/C/D** using actual supported device/provider and keep Mode B2 separate until real native Bluetooth tests.
9. [ ] **Implement and physically qualify Mode B2** with synthetic command test fixtures before consenting shop trials.
10. [ ] **Run end-to-end Wave 6 matrix**, independent security review, performance/accessibility tests, physical/field trials and release operations; only then evaluate production readiness.

## 8. Explicit blockers and not-yet-qualified claims

- [ ] Docker/PostgreSQL engine unavailable in current local environment; database-dependent local tests skip. Start a disposable local PostgreSQL service or use the existing approved CI integration job, then rerun the current new contract.
- [ ] Current AVD/QEMU has become unresponsive during broad instrumentation. The latest attempt produced no aggregate report. A stable AVD run is required before a current broad Android pass is claimed.
- [ ] Browser visual review has an existing authorization gate. Keep it open unless the authorized review path is explicitly available; do not bypass browser security.
- [ ] No physical Android phone/headset/noisy shop has been tested in this work. Bluetooth microphone, OEM behavior, battery and field adoption are not qualified.
- [ ] Independent security review is not complete.
- [ ] Production cloud backend, production secrets/operations, provider integrations and deployment are not qualified or authorized.
- [ ] Full accounting/profit/tax output is not supported by complete cost layers, dates, expenses and settlement evidence.
- [ ] Broad product completion is not demonstrated: all 28 modules and 52 screens remain partial or unbuilt.

## 9. Completion rule

Do not mark a screen, module, wave, CAT milestone, Phase 0, or product complete until its acceptance checks have direct source/runtime evidence at matching scope, exact-source test outputs, documented limitations, and required hardware/reviewer/authorization gates. Green tests for a narrow slice do not establish completion of the full screen, wave, product, security review, or release.
