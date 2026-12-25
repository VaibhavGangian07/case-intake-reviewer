import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';
import type { DocumentDetail, Duplicates, OutputCase } from './api/types';
import { checkDuplicates, UnexpectedDataError } from './api/validate';
import { parseHash, formatHash } from './selection';
import { cp, details, mockApi } from './test/fixtures';

beforeEach(() => {
  window.location.hash = '';
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const textA = 'Report A.\nPerson: QR, 61 years old, shade light.\nTook Zorbanol. Felt dizzy.\n';
const textB = 'Report B about QR.\nAge 61. Took Zorbanol daily. Shade dark.\n';

function doc(id: string, text: string, fields: OutputCase['fields']): DocumentDetail {
  return {
    ...details.T02,
    id,
    title: `Report ${id}`,
    text,
    output: { document_id: id, catalog_version: '9.9', model: 'test/model', flags: [], cases: [{ case_index: 0, label: 'QR', fields }] },
  };
}

const e = (value: unknown, text: string, quote: string) => ({ status: 'extracted' as const, value, confidence: 'sure', provenance: [cp(text, quote)] });

const T05 = doc('T05', textA, {
  person_code: e('QR', textA, 'Person: QR'),
  person_years: e(61, textA, '61 years old'),
  shade: e('light', textA, 'shade light'),
  thing_taken: e('Zorbanol', textA, 'Took Zorbanol'),
});
const T06 = doc('T06', textB, {
  person_code: e('QR', textB, 'about QR'),
  person_years: e(61, textB, 'Age 61'),
  shade: e('dark', textB, 'Shade dark'),
  thing_taken: e('zorbanol', textB, 'Took Zorbanol daily'),
});

const side = (id: string) => ({ document_id: id, title: `Report ${id}`, case_index: 0, label: 'QR' });

function duplicates(supported = true): Duplicates {
  return {
    status: 'valid',
    problems: [],
    groups: [
      {
        document_ids: ['T05', 'T06'],
        confidence: 'high',
        reason: 'T05 case 1 (QR) and T06 case 1 (QR): same patient (Person code QR; Years lived 61).',
        pairs: [
          {
            first: side('T05'),
            second: side('T06'),
            supported,
            confidence: supported ? 'high' : null,
            fields: [
              { field_id: 'person_code', agreement: 'same', shared: [] },
              { field_id: 'person_years', agreement: 'same', shared: [] },
              { field_id: 'shade', agreement: 'different', shared: [] },
              { field_id: 'thing_taken', agreement: 'same', shared: [] },
              { field_id: 'when_it_began', agreement: 'neither', shared: [] },
              { field_id: 'how_bad', agreement: 'neither', shared: [] },
              { field_id: 'what_was_felt', agreement: 'neither', shared: [] },
            ],
          },
        ],
      },
    ],
  };
}

function routes(d: Duplicates = duplicates()) {
  return { '/api/duplicates': d, '/api/documents/T05': T05, '/api/documents/T06': T06 };
}

function row(label: string): HTMLElement {
  const button = within(screen.getByRole('table')).getByRole('button', { name: label });
  return button.closest('tr') as HTMLElement;
}

function activeIn(documentId: string): string {
  const pane = screen.getByRole('region', { name: new RegExp(`^${documentId} case 1`) });
  return [...pane.querySelectorAll('mark.is-active')].map((m) => m.textContent).join('');
}

async function openGroup(d?: Duplicates) {
  mockApi(routes(d));
  render(<App />);
  fireEvent.click(await screen.findByRole('link', { name: /T05 · T06/ }));
  return screen.findByRole('heading', { level: 2, name: /Possible duplicate: T05, T06/ });
}

describe('duplicates', () => {
  it('lists the groups in the sidebar and opens one by its own link', async () => {
    await openGroup();
    expect(window.location.hash).toBe('#duplicates:1');
    expect(screen.getByText('high confidence', { selector: '.badge' })).toBeTruthy();
    expect(screen.getByLabelText("The pipeline's reason").textContent).toMatch(/same patient \(Person code QR/);
    expect(screen.getByText(/Nothing is merged/)).toBeTruthy();
  });

  it('shows the fields that match and that differ, side by side, from the catalog', async () => {
    await openGroup();
    const shade = row('Shade');
    expect(within(shade).getByText('Light')).toBeTruthy();
    expect(within(shade).getByText('Dark')).toBeTruthy();
    expect(within(shade).getByText('Differs')).toBeTruthy();
    expect(within(row('Person code')).getByText('Same')).toBeTruthy();
    expect(within(row('When it began')).getByText('Neither')).toBeTruthy();
    // Section headings come from the catalog.
    expect(screen.getByRole('rowheader', { name: 'Who it is about' })).toBeTruthy();

    fireEvent.click(screen.getByRole('checkbox', { name: 'Differences only' }));
    const labels = within(screen.getByRole('table')).getAllByRole('button').map((b) => b.textContent);
    expect(labels).toEqual(['Shade']);
  });

  it('highlights the selected field in both documents, and a click in either text selects it', async () => {
    await openGroup();
    fireEvent.click(within(row('Shade')).getByRole('button', { name: 'Shade' }));
    expect(activeIn('T05')).toBe('shade light');
    expect(activeIn('T06')).toBe('Shade dark');

    const pane = screen.getByRole('region', { name: /^T06 case 1/ });
    const mark = [...pane.querySelectorAll('mark')].find((m) => m.textContent === 'Age 61') as HTMLElement;
    fireEvent.click(mark);
    expect(within(row('Years lived')).getByRole('button', { name: 'Years lived' }).getAttribute('aria-pressed')).toBe('true');
    expect(activeIn('T05')).toBe('61 years old');
    expect(activeIn('T06')).toBe('Age 61');
  });

  it('links each side to the review of its case', async () => {
    await openGroup();
    const links = screen.getAllByRole('link', { name: 'Review this case' }).map((l) => l.getAttribute('href'));
    expect(links).toEqual(['#T05', '#T06']);
  });

  it('warns when the current outputs no longer support the group', async () => {
    await openGroup(duplicates(false));
    expect(screen.getByText(/no longer meet the duplicate rules/)).toBeTruthy();
  });

  it('says when nothing was detected, or the file is missing', async () => {
    mockApi({ '/api/duplicates': { status: 'missing', problems: [], groups: [] } });
    render(<App />);
    expect(await screen.findByText('Not detected yet: run the pipeline.')).toBeTruthy();
    cleanup();

    mockApi();
    render(<App />);
    expect(await screen.findByText('No documents describe the same case.')).toBeTruthy();
  });

  it('shows a group that does not exist as an empty state', async () => {
    mockApi(routes());
    window.location.hash = '#duplicates:4';
    render(<App />);
    expect(await screen.findByText('There is no duplicate group 4')).toBeTruthy();
    expect(screen.getByText('There is 1 group.')).toBeTruthy();
  });
});

describe('duplicate links and data', () => {
  it('keeps a group in the URL hash, apart from any document id', () => {
    expect(parseHash('#duplicates:2')).toEqual({ documentId: null, caseNumber: 1, duplicateGroup: 2 });
    expect(formatHash({ documentId: null, caseNumber: 1, duplicateGroup: 2 })).toBe('#duplicates:2');
    expect(parseHash('#duplicates').documentId).toBe('duplicates');
    expect(parseHash('#duplicates:0').duplicateGroup).toBeUndefined();
  });

  it('rejects a duplicates response of the wrong shape', () => {
    const bad = duplicates();
    (bad.groups[0].pairs[0].fields[0] as { agreement: string }).agreement = 'similar';
    expect(() => checkDuplicates(bad)).toThrow(UnexpectedDataError);
    expect(() => checkDuplicates({ status: 'odd', problems: [], groups: [] })).toThrow(/status/);
    expect(checkDuplicates(duplicates())).toBeTruthy();
  });
});
