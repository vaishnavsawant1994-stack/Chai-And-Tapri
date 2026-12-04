import test from 'node:test';
import assert from 'node:assert/strict';
import { collectOwnerAuditPages } from '../../owner-web/audit-export.mjs';

const fixture = (revision) => ({
  serverRevision: 205,
  shopId: 'synthetic-shop',
  shopName: 'Synthetic Tapri',
  events: [{ serverRevision: revision, eventId: `event-${revision}`, receivedAt: null, actorDisplayName: null, actorRole: null,
    changeCounts: { orders: 1, stock: 0, stockMovements: 0, paymentEntries: 0, customerCredits: 0, repayments: 0, expenses: 0, purchaseReceipts: 0, supplierPayments: 0, purchaseReturns: 0 } }],
  hasMore: false,
  nextBeforeRevision: null,
  evidence: { scope: 'Accepted events.', source: 'Server journal.', exclusions: 'No payloads.', limitation: 'Not a full audit trail.' }
});

test('owner audit export follows every descending page without duplicate rows', async () => {
  const cursors = [];
  const all = Array.from({ length: 205 }, (_, index) => 205 - index);
  const report = await collectOwnerAuditPages(async ({ limit, beforeRevision }) => {
    cursors.push(beforeRevision);
    const eligible = beforeRevision === null ? all : all.filter((revision) => revision < beforeRevision);
    const selected = eligible.slice(0, limit);
    const page = fixture(selected[0] ?? 0);
    page.serverRevision = 205;
    page.events = selected.map((revision) => ({ ...fixture(revision).events[0] }));
    page.hasMore = eligible.length > limit;
    page.nextBeforeRevision = page.hasMore ? selected.at(-1) : null;
    return page;
  });
  assert.deepEqual(cursors, [null, 106, 6]);
  assert.equal(report.returnedEventCount, 205);
  assert.equal(report.events[0].serverRevision, 205);
  assert.equal(report.events.at(-1).serverRevision, 1);
  assert.equal(new Set(report.events.map((event) => event.eventId)).size, 205);
});

test('owner audit export rejects cursor stalls, duplicate IDs and out-of-order revisions', async () => {
  await assert.rejects(() => collectOwnerAuditPages(async () => ({ ...fixture(5), hasMore: true, nextBeforeRevision: 4 }), { limit: 1 }), /pagination cursor/);
  await assert.rejects(() => collectOwnerAuditPages(async ({ beforeRevision }) => {
    if (beforeRevision === null) return { ...fixture(5), hasMore: true, nextBeforeRevision: 5 };
    return { ...fixture(5), hasMore: false };
  }, { limit: 1 }), /duplicate or out-of-order/);
  await assert.rejects(() => collectOwnerAuditPages(async () => {
    const page = fixture(5);
    page.serverRevision = 6;
    page.events.push({ ...page.events[0], serverRevision: 6, eventId: 'event-6' });
    return page;
  }), /duplicate or out-of-order/);
});

test('owner audit export enforces a page-consistent shop and the configured size limit', async () => {
  await assert.rejects(() => collectOwnerAuditPages(async ({ beforeRevision }) => {
    const page = { ...fixture(beforeRevision === null ? 5 : 3), hasMore: beforeRevision === null, nextBeforeRevision: beforeRevision === null ? 5 : null };
    if (beforeRevision !== null) page.shopId = 'other-shop';
    return page;
  }), /changed shop identity/);
  await assert.rejects(() => collectOwnerAuditPages(async ({ beforeRevision }) => {
    const revision = beforeRevision === null ? 3 : beforeRevision === 3 ? 2 : 1;
    const page = fixture(revision);
    page.serverRevision = 3;
    page.hasMore = revision > 1;
    page.nextBeforeRevision = page.hasMore ? revision : null;
    return page;
  }, { limit: 1, maxEvents: 2 }), /safety limit/);
});
