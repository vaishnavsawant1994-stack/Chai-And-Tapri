import test from 'node:test';
import assert from 'node:assert/strict';
import { formatInventoryProductLabel } from './inventory-product-label.mjs';

test('inventory product label combines accepted catalogue name with stable ID', () => {
  assert.equal(formatInventoryProductLabel('chai-cutting', 'Cutting Chai'), 'Cutting Chai (chai-cutting)');
});

test('inventory product label falls back to ID when accepted name is absent', () => {
  assert.equal(formatInventoryProductLabel('legacy-product', null), 'legacy-product');
  assert.equal(formatInventoryProductLabel('legacy-product', ''), 'legacy-product');
});
