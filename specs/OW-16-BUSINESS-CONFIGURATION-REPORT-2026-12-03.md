# OW-16 Business Configuration — 3 December 2026

## Delivered slice

Added an owner-only dashboard view for the registered business name and currently authenticated branch name. The view reads the active server-side identity and supports saving both labels through a single configuration request. Other settings (shop language, currency, tax, compliance, product catalogue/prices, sync policy and integrations) are explicitly out of scope for this slice.

`GET /v1/dashboard/configuration?shopId=...` and `PATCH /v1/dashboard/configuration` require an authenticated owner session and business-owner membership. The update requires the exact currently loaded names; stale values return `409 business_configuration_conflict`. Names are validated to 2–120 characters. Business and branch edits are atomic: business edits append `business_profile_updated`, while current-branch edits append the established `branch_renamed` audit action. No event is added for unchanged names. The runtime role receives update permission only for `businesses.display_name`; existing branch display-name permissions remain unchanged.

Migration `011_business_profile_configuration.sql` extends the audit action constraint. The owner dashboard provides a connected Business settings view, reload, save and stale-edit messaging. Static/API tests check authentication, exact request shape, rendered controls and endpoint wiring. PostgreSQL integration tests cover ownership, tenant isolation, both edits, conflict, invalid request and audit contents.

## Verification

- Local backend suite: **37 passed, 0 failed, 10 PostgreSQL-dependent skipped**; the new live-database integration case is among the skips.
- `node --check` passed for service, HTTP and changed backend tests.
- Dashboard route/static test passed with configuration panel and endpoint assertions.
- GitHub Actions run [47102186706](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47102186706) passed: PostgreSQL backend **47/47**, 0 skipped; prototype **52/52**; Android JVM tests, debug/test APK assembly and lint all passed (Gradle task completed in 2m20s). This includes migration 011 and the database-backed authorization, conflict, tenant isolation and audit assertions.
- Local Docker/PostgreSQL is not configured in this environment; the database-backed verification ran in the repository's isolated PostgreSQL 17 CI service.
- Browser visual review remains pending the existing authorization gate.

## Limits and next work

OW-16 is a partial business-profile name editor, not a complete business-settings module. It does not edit regional settings, legal/compliance records, prices, role policies, provider credentials or synchronization configuration. Changes are committed only after the PostgreSQL-backed test passes. Browser visual/usability review, broader settings, security review and production deployment remain open.
