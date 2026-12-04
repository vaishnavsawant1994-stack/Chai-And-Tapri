# OW-15 Owner Report Export — 3 December 2026

## Follow-up — all-pages accepted event history export, 4 December 2026

Added a separate owner action that retrieves every cursor page from the authenticated audit endpoint and exports one CSV. The browser uses the API's stable descending server-revision cursor, requires each next cursor to match the last exported event, verifies strictly descending revisions and unique event IDs, checks shop identity on every response, and aborts if session/shop generation changes. It refuses malformed/stalled pages and limits a single export to 100,000 events; no partial CSV is downloaded after an error. The snapshot records the first page's server revision as its high-water label. All-pages export preserves the API's metadata-only scope: it excludes event payloads, customer/product identifiers and monetary amounts, and is explicitly not a complete employee audit trail.

Verification: new Node tests cover multi-page retrieval, stable order and no duplicate rows, stalled cursors, duplicate IDs, ordering errors, changed shop, and the size cap. The backend suite passed **42**, failed **0**, skipped **10** PostgreSQL-dependent tests locally. Both owner web modules passed `node --check`; the backend static-route test verifies that the new helper is served. Database integration and browser visual/download qualification were not performed locally. The post-change GitHub Actions result is tracked separately.

## Implemented slice

The owner web dashboard exports the currently displayed, last successfully loaded server-accepted view as UTF-8 CSV. Supported report snapshots are overview, insights, product performance, inventory, supplier balances, customer balances, sales activity, recorded money movements, profit readiness, accepted-event audit metadata and shift summaries. Each export includes the report name, shop, scope, source description, UTC load time, visible metrics, rendered table rows and the view's evidence/limitations.

CSV fields are quoted and embedded quotes are doubled. Text values beginning with spreadsheet formula prefixes are prefixed with an apostrophe; valid negative numeric values remain numeric. The browser downloads a Blob with a timestamped filename and revokes its temporary object URL. Export data is built from the last successful view snapshot; a failed refresh invalidates that view's prior snapshot and disables export.

Dashboard fetches now capture the current owner-session object, shop ID and a monotonically increasing local session generation. A response is discarded before its JSON is returned to a view if sign-out, shop change or a new session made the captured scope stale. Report snapshots also carry the originating shop and generation; export refuses a snapshot outside the active scope. The guard is defense in depth alongside server-side authorization, not a replacement for it.

## Verification

Backend test command: `npm test` from `backend/`.

- Current-source backend run: **49 tests, 39 passed, 0 failed, 10 PostgreSQL-dependent integration tests skipped** because the local `DATABASE_URL`/test database was not configured.
- GitHub Actions run [47108350145](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47108350145) completed successfully on the implementation commit: browser prototype, restricted-role PostgreSQL backend suite, Android JVM/build/lint jobs all passed. The workflow does not run Android emulator instrumentation or a browser visual review.
- Export serializer tests verify Unicode/UTF-8 BOM, negative numeric values, formula-prefix neutralization in headers/metadata/metric/table cells, commas, quotes, newlines, and invalid row rejection.
- Existing dashboard HTTP/static tests verify owner API authentication and serving of the export module.

The serializer test initially failed because its assertion regex treated a literal plus sign as a regex quantifier; the assertion was corrected to compare generated CSV text directly. The implementation itself passed the corrected coverage. The scope helper is unit-tested for current-session acceptance and sign-out, token, shop and generation mismatches. Static asset serving is checked through the dashboard HTTP test.

## Qualification limits

This slice does not create a complete financial ledger export, statutory/tax statement, profit report, or complete employee audit trail. All-pages audit export includes only accepted sync event metadata and can omit offline/unaccepted actions by design. Browser visual review and manual file-download testing remain pending the existing authorization gate. PostgreSQL integration and production behavior are not claimed from this local run.
