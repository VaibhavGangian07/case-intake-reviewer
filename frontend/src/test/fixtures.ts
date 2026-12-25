import { vi } from 'vitest';
import type { Catalog, DocumentDetail, DocumentSummary, FieldResult, Provenance } from '../api/types';

/**
 * Test data, independent of the committed catalog and outputs: the field ids, labels and sections are made up, so a
 * test that passes shows the UI renders whatever the catalog says.
 */

export const catalog: Catalog = {
  catalog_version: '9.9',
  statuses: { extracted: 'Found.', unknown: 'Not stated.', conflict: 'Stated twice, differently.' },
  confidence_levels: ['sure', 'fairly_sure', 'unsure'],
  sections: [
    { id: 'who', label: 'Who it is about' },
    { id: 'what', label: 'What happened' },
  ],
  fields: [
    { id: 'person_code', label: 'Person code', section: 'who', type: 'string' },
    { id: 'person_years', label: 'Years lived', section: 'who', type: 'integer' },
    {
      id: 'shade',
      label: 'Shade',
      section: 'who',
      type: 'coded',
      options: [
        { code: 'light', label: 'Light' },
        { code: 'dark', label: 'Dark' },
      ],
    },
    { id: 'thing_taken', label: 'Thing taken', section: 'what', type: 'string' },
    { id: 'when_it_began', label: 'When it began', section: 'what', type: 'date' },
    {
      id: 'how_bad',
      label: 'How bad',
      section: 'what',
      type: 'coded_multi',
      options: [
        { code: 'mild', label: 'Mild' },
        { code: 'severe', label: 'Severe' },
        { code: 'fatal', label: 'Fatal' },
      ],
    },
    { id: 'what_was_felt', label: 'What was felt', section: 'what', type: 'string_list' },
  ],
};

/** Code-point offsets of `quote` in `text`, as the backend reports them. */
export function cp(text: string, quote: string, from = 0): Provenance {
  const at = text.indexOf(quote, from);
  if (at < 0) throw new Error(`"${quote}" is not in the text`);
  const start = [...text.slice(0, at)].length;
  return { quote, start, end: start + [...quote].length };
}

/** Text with characters outside the Basic Multilingual Plane before the quotes, so offsets and indexes differ. */
export const emojiText =
  'Note 😀🎉 from the desk of Dr 𝔸.\n' +
  'Person: XY, 42 years old, shade dark.\n' +
  'Took Zorbanol on 2026-03-01. Felt dizzy 😵‍💫 and sick.\n' +
  'Later the age was given as 24.\n';

function extracted(value: unknown, confidence: string, ...provenance: Provenance[]): FieldResult {
  return { status: 'extracted', value, confidence, provenance };
}

const allStates: DocumentDetail = {
  id: 'T01',
  title: 'A report with every state',
  stretch: false,
  text_available: true,
  source_file: null,
  text: emojiText,
  output: {
    document_id: 'T01',
    catalog_version: '9.9',
    model: 'test/model',
    flags: [],
    cases: [
      {
        case_index: 0,
        label: 'Person XY',
        fields: {
          person_code: extracted('XY', 'sure', cp(emojiText, 'Person: XY')),
          person_years: {
            status: 'conflict',
            note: '42 in one place, 24 in another.',
            provenance: [cp(emojiText, '42 years old'), cp(emojiText, 'given as 24')],
          },
          shade: extracted('dark', 'fairly_sure', cp(emojiText, 'shade dark')),
          thing_taken: extracted('Zorbanol', 'sure', cp(emojiText, 'Took Zorbanol')),
          when_it_began: { status: 'unknown' },
          how_bad: extracted(['mild', 'severe'], 'unsure', cp(emojiText, 'dizzy 😵‍💫 and sick')),
          // what_was_felt is missing on purpose.
        },
      },
    ],
  },
  output_status: 'invalid',
  output_problems: [
    { path: '/cases/0/fields/thing_taken/value', message: 'not one of the allowed values' },
    { path: '/cases/0/fields', message: "the case has no field 'what_was_felt'" },
  ],
  run: {
    status: 'ok',
    output_written: true,
    mode: 'replay',
    source: 'replayed',
    fixture: 'T01/extract/attempt-0001.json',
    catalog_version: '9.9',
    notes: [],
    problems: [],
  },
  recording: { fixture: 'T01/extract/attempt-0001.json', usable: true, drift: [], problems: [] },
};

const twoText = 'Two people.\nFirst: AA took Zorbanol.\nSecond: BB took Zorbanol too.\n';

const twoCases: DocumentDetail = {
  ...allStates,
  id: 'T02',
  title: 'A report about two people',
  text: twoText,
  output_status: 'valid',
  output_problems: [],
  output: {
    document_id: 'T02',
    catalog_version: '9.9',
    model: 'test/model',
    flags: ['multiple_patients'],
    cases: [
      { case_index: 0, label: 'First person', fields: { person_code: extracted('AA', 'sure', cp(twoText, 'AA')) } },
      { case_index: 1, label: 'Second person', fields: { person_code: extracted('BB', 'sure', cp(twoText, 'BB')) } },
    ],
  },
};

const noCases: DocumentDetail = {
  ...allStates,
  id: 'T03',
  title: 'A complaint about packaging',
  text: 'The box was dented. Nobody was harmed.\n',
  output_status: 'valid',
  output_problems: [],
  output: { document_id: 'T03', catalog_version: '9.9', model: 'test/model', flags: ['no_adverse_event'], cases: [] },
  recording: {
    fixture: 'T03/extract/attempt-0001.json',
    usable: true,
    drift: ['the prompt changed since recording'],
    problems: [],
  },
};

const malformed: DocumentDetail = {
  ...allStates,
  id: 'T04',
  title: 'A report whose output is broken',
  text: 'Some text.\n',
  output: null,
  output_status: 'malformed',
  output_problems: [{ path: '', message: 'not valid JSON' }],
};

export const details: Record<string, DocumentDetail> = { T01: allStates, T02: twoCases, T03: noCases, T04: malformed };

export const summaries: DocumentSummary[] = Object.values(details).map((d) => ({
  id: d.id,
  title: d.title,
  stretch: false,
  text_available: d.text_available,
  source_file: d.source_file,
  case_count: d.output ? d.output.cases.length : null,
  flags: d.output ? d.output.flags : null,
  output_status: d.output_status,
  run_status: d.run.status,
  recording_usable: d.recording?.usable ?? false,
  drift: (d.recording?.drift.length ?? 0) > 0,
}));

type Route = unknown | ((url: string) => Response | Promise<Response>);

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

/**
 * Replaces fetch with the test API. `overrides` maps a path to a body to answer with, or to a function returning a
 * Response. Returns the mock, so a test can count the requests it made.
 */
export function mockApi(overrides: Record<string, Route> = {}) {
  const routes: Record<string, Route> = {
    '/api/health': { status: 'ok', catalog_version: '9.9', documents: summaries.length },
    '/api/catalog': catalog,
    '/api/documents': summaries,
    '/api/duplicates': { status: 'valid', problems: [], groups: [] },
    ...Object.fromEntries(Object.values(details).map((d) => [`/api/documents/${d.id}`, d])),
    ...overrides,
  };
  const fetchMock = vi.fn(async (input: RequestInfo | URL, _init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.pathname : input.url;
    const route = routes[url];
    if (route === undefined) return json({ error: 'not_found', message: `no document '${url}'` }, 404);
    return typeof route === 'function' ? route(url) : json(route);
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}
