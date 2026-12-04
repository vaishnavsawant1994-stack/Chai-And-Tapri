# OW-06 Owner inventory product labels

**Date:** 4 December 2026  
**Repository:** `vaishnavsawant1994-stack/Chai-And-Tapri`

## Change

The owner inventory snapshot already returns product names from the latest accepted catalogue event. The inventory table had shown only opaque product IDs, making stock and movement records harder to read. Both the stock snapshot and recent movement table now render the accepted product name followed by its stable ID, for example `Chai (chai)`. When no accepted name exists, the ID remains the fallback. This uses DOM text content and does not change the backend contract, stock quantity semantics, or financial calculations.

## Verification

- `node --check owner-web/app.js`: **PASS**.
- Owner inventory label tests: **2/2 passed** (accepted name plus ID; missing-name fallback).
- Backend Node suite: **44 passed, 10 PostgreSQL-dependent skipped, 0 failed**.
- Browser prototype suite: **52/52 passed**.
- Browser visual review: **not performed**.
- PostgreSQL integration: **not run locally**; the skipped cases require configured PostgreSQL.

OW-06 remains partial. This is a display improvement over the existing accepted catalogue projection, not a complete inventory-management workflow or visual qualification.
