import type { Catalog, DocumentDetail, DocumentSummary, Duplicates, Health } from './types';
import { checkCatalog, checkDocumentDetail, checkDocumentList, checkDuplicates, checkHealth } from './validate';

/**
 * The backend API. Requests go to relative /api/... URLs by default: in development Vite's proxy forwards them to
 * Spring Boot (vite.config.ts). VITE_API_BASE_URL can point a build at another origin. Read-only: GET only.
 */
const BASE_URL: string = (import.meta.env.VITE_API_BASE_URL ?? '').replace(/\/+$/, '');

/** A request that did not produce a usable response. `status` is the HTTP status, or null if none arrived. */
export class ApiError extends Error {
  readonly status: number | null;

  constructor(message: string, status: number | null) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
  }
}

async function getJson<T>(path: string, check: (json: unknown) => T, signal?: AbortSignal): Promise<T> {
  let response: Response;
  try {
    response = await fetch(`${BASE_URL}${path}`, { headers: { Accept: 'application/json' }, signal });
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') throw e;
    throw new ApiError('The server cannot be reached. Is the backend running?', null);
  }
  let body: unknown;
  try {
    body = await response.json();
  } catch {
    throw new ApiError(`The server answered ${response.status} without JSON.`, response.status);
  }
  if (!response.ok) {
    const message =
      typeof body === 'object' && body !== null && typeof (body as { message?: unknown }).message === 'string'
        ? (body as { message: string }).message
        : `HTTP ${response.status}`;
    throw new ApiError(message, response.status);
  }
  return check(body);
}

export const api = {
  health: (signal?: AbortSignal): Promise<Health> => getJson('/api/health', checkHealth, signal),
  catalog: (signal?: AbortSignal): Promise<Catalog> => getJson('/api/catalog', checkCatalog, signal),
  documents: (signal?: AbortSignal): Promise<DocumentSummary[]> =>
    getJson('/api/documents', checkDocumentList, signal),
  document: (id: string, signal?: AbortSignal): Promise<DocumentDetail> =>
    getJson(`/api/documents/${encodeURIComponent(id)}`, checkDocumentDetail, signal),
  duplicates: (signal?: AbortSignal): Promise<Duplicates> => getJson('/api/duplicates', checkDuplicates, signal),
};
