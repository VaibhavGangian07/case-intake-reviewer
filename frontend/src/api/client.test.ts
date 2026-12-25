import { afterEach, describe, expect, it, vi } from 'vitest';
import { catalog, details, mockApi } from '../test/fixtures';
import { ApiError, api } from './client';
import { UnexpectedDataError } from './validate';

afterEach(() => vi.unstubAllGlobals());

describe('api client', () => {
  it('returns checked responses', async () => {
    mockApi();
    await expect(api.catalog()).resolves.toEqual(catalog);
    await expect(api.document('T02')).resolves.toEqual(details.T02);
    expect((await api.documents()).map((d) => d.id)).toEqual(['T01', 'T02', 'T03', 'T04']);
  });

  it('only reads: every request is a GET to /api', async () => {
    const fetchMock = mockApi();
    await Promise.all([api.health(), api.catalog(), api.documents(), api.document('T01')]);
    for (const [url, init] of fetchMock.mock.calls) {
      expect(String(url)).toMatch(/^\/api\//);
      expect((init as RequestInit | undefined)?.method ?? 'GET').toBe('GET');
    }
  });

  it('encodes the document id', async () => {
    const fetchMock = mockApi();
    await expect(api.document('../catalog')).rejects.toBeInstanceOf(ApiError);
    expect(fetchMock.mock.calls[0][0]).toBe('/api/documents/..%2Fcatalog');
  });

  it("passes on the server's error message and status", async () => {
    mockApi();
    const error = await api.document('NOPE').catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 404, message: "no document '/api/documents/NOPE'" });
  });

  it('says when the server cannot be reached, or answers without JSON', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
    await expect(api.health()).rejects.toMatchObject({ status: null, message: expect.stringMatching(/cannot be reached/) });
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('<html>proxy error</html>', { status: 502 })));
    await expect(api.health()).rejects.toMatchObject({ status: 502 });
  });

  it('rejects data of the wrong shape, naming where it is wrong', async () => {
    mockApi({ '/api/documents': [{ id: 'X', title: 7 }] });
    await expect(api.documents()).rejects.toThrow(new UnexpectedDataError('/0/title', 'a string'));

    mockApi({ '/api/catalog': { ...catalog, fields: [{ ...catalog.fields[0], type: 'colour' }] } });
    await expect(api.catalog()).rejects.toThrow(/\/fields\/0\/type: expected one of/);

    const broken = structuredClone(details.T01);
    (broken.output!.cases[0].fields.person_code.provenance![0] as { start: unknown }).start = '12';
    mockApi({ '/api/documents/T01': broken });
    await expect(api.document('T01')).rejects.toThrow('/output/cases/0/fields/person_code/provenance/0/start');

    mockApi({ '/api/documents/T02': { ...details.T02, output_status: 'fine' } });
    await expect(api.document('T02')).rejects.toThrow(/output_status: expected one of valid, invalid/);
  });
});
