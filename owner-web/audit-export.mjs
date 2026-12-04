/** Collect every cursor page of the privacy-limited accepted event history. */
export const OWNER_AUDIT_EXPORT_MAX_EVENTS = 100_000;

export async function collectOwnerAuditPages(fetchPage, { limit = 100, maxEvents = OWNER_AUDIT_EXPORT_MAX_EVENTS } = {}) {
  if (typeof fetchPage !== 'function' || !Number.isInteger(limit) || limit < 1 || limit > 100 ||
      !Number.isSafeInteger(maxEvents) || maxEvents < limit) throw new TypeError('Invalid audit export options.');

  const events = [];
  const eventIds = new Set();
  let beforeRevision = null;
  let firstPage = null;
  let previousRevision = Number.POSITIVE_INFINITY;

  do {
    const page = await fetchPage({ limit, beforeRevision });
    if (!page || !Array.isArray(page.events) || page.events.length > limit || typeof page.hasMore !== 'boolean' ||
        (page.hasMore && page.events.length !== limit) ||
        !Number.isSafeInteger(page.serverRevision) || page.serverRevision < 0 ||
        typeof page.shopId !== 'string' || !page.shopId || typeof page.shopName !== 'string' ||
        (firstPage && (page.shopId !== firstPage.shopId || page.shopName !== firstPage.shopName))) {
      throw new Error('The audit history response was invalid or changed shop identity.');
    }
    firstPage ??= page;
    for (const event of page.events) {
      if (!event || !Number.isSafeInteger(event.serverRevision) || event.serverRevision < 1 ||
          event.serverRevision > firstPage.serverRevision || event.serverRevision >= previousRevision ||
          typeof event.eventId !== 'string' || !event.eventId ||
          eventIds.has(event.eventId)) {
        throw new Error('The audit history cursor returned duplicate or out-of-order events.');
      }
      events.push(event);
      eventIds.add(event.eventId);
      previousRevision = event.serverRevision;
      if (events.length > maxEvents) throw new RangeError(`Audit export exceeds the ${maxEvents} event safety limit.`);
    }

    if (!page.hasMore) {
      if (page.nextBeforeRevision !== null && page.nextBeforeRevision !== undefined) {
        throw new Error('The audit history returned an unexpected final cursor.');
      }
      break;
    }
    const next = page.nextBeforeRevision;
    if (!page.events.length || !Number.isSafeInteger(next) || next < 1 || next !== previousRevision ||
        (beforeRevision !== null && next >= beforeRevision)) {
      throw new Error('The audit history pagination cursor did not advance safely.');
    }
    beforeRevision = next;
  } while (true);

  return { ...firstPage, events, returnedEventCount: events.length, hasMore: false, nextBeforeRevision: null };
}
