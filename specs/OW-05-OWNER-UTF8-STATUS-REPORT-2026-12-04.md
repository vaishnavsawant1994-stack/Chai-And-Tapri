# OW-05 owner UI UTF-8 status correction — 4 December 2026

## Change

Corrected the Product performance loading status in `owner-web/app.js` from the mojibaked text `recordsâ€¦` to the valid UTF-8 ellipsis `records…`. The HTML page's Devanagari brand mark and other reviewed Unicode strings are valid UTF-8; PowerShell's default output encoding had made some of them appear corrupted during inspection.

Added a backend test assertion that reads the actual owner application source and checks both the expected user-facing string and absence of this known mojibake sequence.

## Verification

- `node --test backend/test/*.test.mjs`: **44 passed, 0 failed, 10 skipped**. The skipped cases require a PostgreSQL test database and were not run in this local command.
- No Android source, business records, API contracts, or transaction behavior changed.
- Browser visual review was not performed; the existing authorization/review gate remains open.

This is a small owner UI text-quality correction. It does not complete OW-05 or Wave 4.
