# OW-15 Owner Report Export — 3 December 2026

## Implemented slice

The owner web dashboard exports the currently displayed, last successfully loaded server-accepted view as UTF-8 CSV. Supported report snapshots are overview, insights, product performance, inventory, supplier balances, customer balances, sales activity, recorded money movements, profit readiness, accepted-event audit metadata and shift summaries. Each export includes the report name, shop, scope, source description, UTC load time, visible metrics, rendered table rows and the view's evidence/limitations.

CSV fields are quoted and embedded quotes are doubled. Text values beginning with spreadsheet formula prefixes are prefixed with an apostrophe; valid negative numeric values remain numeric. The browser downloads a Blob with a timestamped filename and revokes its temporary object URL. Export data is built from the last successful view snapshot; a failed refresh invalidates that view's prior snapshot and disables export.

## Verification

Backend test command: `npm test` from `backend/`.

- **48 tests reported by the runner:** 38 passed, 0 failed, 10 PostgreSQL-dependent integration tests skipped because the local `DATABASE_URL`/test database was not configured.
- Export serializer tests verify Unicode/UTF-8 BOM, negative numeric values, formula-prefix neutralization in headers/metadata/metric/table cells, commas, quotes, newlines, and invalid row rejection.
- Existing dashboard HTTP/static tests verify owner API authentication and serving of the export module.

The new serializer test initially failed because its assertion regex treated a literal plus sign as a regex quantifier; the assertion was corrected to compare the generated CSV text directly. The implementation itself passed the corrected coverage.

## Qualification limits

This slice does not create a complete financial ledger export, statutory/tax statement, profit report, or all-pages audit export. Exports include only the currently loaded projection and current page; the projections can omit offline/unaccepted records and retain their existing evidence limitations. Browser visual review and manual file-download testing remain pending the existing authorization gate. PostgreSQL integration, full GitHub CI, and production behavior are not claimed from this local run.
