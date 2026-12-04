export function formatInventoryProductLabel(productId, productName) {
  return productName ? `${productName} (${productId})` : productId;
}
