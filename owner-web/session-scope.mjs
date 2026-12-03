/** Captures the owner identity and shop that authorized an in-flight dashboard request. */
export function captureOwnerRequestScope({ session, authorization, shopId, generation }) {
  const token = /^Bearer\s+(.+)$/i.exec(String(authorization ?? ''))?.[1];
  if (!session || !token || token !== session.token || !shopId) return null;
  return { session, token, shopId, generation };
}

/** A response is usable only while its originating owner session and shop stay active. */
export function isOwnerRequestScopeCurrent(scope, current) {
  return Boolean(scope && current
    && scope.session === current.session
    && scope.token === current.session?.token
    && scope.shopId === current.shopId
    && scope.generation === current.generation);
}

export class StaleOwnerResponseError extends Error {
  constructor() {
    super('A response from a previous owner session was discarded.');
    this.name = 'StaleOwnerResponseError';
  }
}
