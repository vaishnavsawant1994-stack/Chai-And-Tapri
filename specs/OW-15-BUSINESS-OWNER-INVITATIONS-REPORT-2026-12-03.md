# OW-15 Business Owner Invitations — 3 December 2026

## Delivered slice

Added business-scoped owner invitations with 256-bit random, one-time secrets. PostgreSQL stores only SHA-256 token hashes; invitations expire after 24 hours, can be revoked, and a new invitation for the same business/email revokes the previous pending invitation. The owner can create/list/revoke invitations in the dashboard. The secret is returned only at creation and is not included in invitation listings.

The public acceptance page submits the secret and account credentials in a POST body. New users are created with the existing scrypt password scheme; existing users must authenticate with their current password. Acceptance atomically adds the business owner principal, owner shop memberships, an initial device on the inviting active branch, an accepted state, and an audit event. Acceptance does not create an unused session; the new owner signs in through the normal authenticated login flow. Invited email ownership is not verified, so the secret must be delivered through a trusted channel.

Migration `010_business_owner_invitations.sql` adds the invitation table, forced RLS policies, lookup-by-hash policy, and audit action values. Runtime grants permit only the required select/insert/update operations. HTTP routes reject unexpected body fields and protect list/create/revoke operations with authenticated owner sessions. Invitation acceptance is one-time: accepted and revoked secrets fail on replay.

## Verification

- Backend Node suite without PostgreSQL: **37 passed, 0 failed, 9 skipped**. All nine skipped tests require a live PostgreSQL service, including the new full invitation integration scenario.
- Dashboard HTTP/static route test passed, covering owner gating, exact request shapes, invitation endpoints, acceptance assets and owner invitation UI markup.
- JavaScript syntax checks passed for changed service, HTTP, tests and owner web scripts.
- `git diff --check` passed.
- PostgreSQL migration/RLS integration has **not yet run locally** in this continuation: Docker Desktop's PostgreSQL engine was unavailable and no local `psql`/PostgreSQL tools were installed. The new table migration and acceptance transaction therefore still require the PostgreSQL-backed CI result before qualification.
- Browser visual review was not performed. No Android, Bluetooth, field, independent security, deployment or production qualification is claimed.

## Remaining limits

This is an invitation/account bootstrap path, not email verification or delivery. Existing non-owner staff membership blocks owner elevation. The public page does not reveal shop details before secret acceptance. A separate owner sign-in is required after acceptance. OW-15 remains implemented with HTTP/static and non-database tests; the database-backed acceptance, RLS, audit and rollback tests remain pending CI.
