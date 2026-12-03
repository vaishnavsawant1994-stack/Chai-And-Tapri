# OW-15 Owner Report Export — 3 December 2026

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

This slice does not create a complete financial ledger export, statutory/tax statement, profit report, or all-pages audit export. Exports include only the currently loaded projection and current page; the projections can omit offline/unaccepted records and retain their existing evidence limitations. Browser visual review and manual file-download testing remain pending the existing authorization gate. PostgreSQL integration and production behavior are not claimed from this local run.
