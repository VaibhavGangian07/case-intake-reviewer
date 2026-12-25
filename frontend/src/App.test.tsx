import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';
import { catalog, details, emojiText, mockApi } from './test/fixtures';

beforeEach(() => {
  window.location.hash = '';
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

async function openDocument(id: string) {
  render(<App />);
  fireEvent.click(await screen.findByRole('link', { name: new RegExp(`^${id}`) }));
  return screen.findByRole('heading', { level: 2, name: new RegExp(`^${id}`) });
}

/** The row of the field with this label: its label is the row's toggle button. */
function fieldRow(label: string): HTMLElement {
  const button = [...document.querySelectorAll<HTMLButtonElement>('.field-label')].find((b) => b.textContent === label);
  if (!button) throw new Error(`no field labelled ${label}`);
  return button.closest('li') as HTMLElement;
}

function fieldButton(label: string): HTMLButtonElement {
  return fieldRow(label).querySelector('.field-label') as HTMLButtonElement;
}

function activeHighlight(): string {
  return [...document.querySelectorAll('mark.quote.is-active')].map((m) => m.textContent).join('');
}

/** The value shown for the field labelled "Person code". */
function personCode(): string | null {
  return screen.getByLabelText('Person code value').textContent;
}

function input(el: HTMLElement): HTMLInputElement {
  return el as HTMLInputElement;
}

describe('document list', () => {
  it('lists every document with its id, title, cases, flags and output status', async () => {
    mockApi();
    render(<App />);
    expect(screen.getByText('Loading documents…')).toBeTruthy();

    const links = await screen.findAllByRole('link');
    expect(links.map((l) => l.querySelector('.document-id')?.textContent)).toEqual(['T01', 'T02', 'T03', 'T04']);

    const t02 = within(links[1]);
    expect(t02.getByText('A report about two people')).toBeTruthy();
    expect(t02.getByText('2 cases')).toBeTruthy();
    expect(t02.getByText('multiple patients')).toBeTruthy();
    expect(t02.getByText('Valid')).toBeTruthy();

    expect(within(links[0]).getByText('Invalid output')).toBeTruthy();
    expect(within(links[2]).getByText('drift')).toBeTruthy();
    expect(within(links[3]).getByText('Malformed output')).toBeTruthy();
    expect(within(links[3]).getByText('cases unknown')).toBeTruthy();
    expect(screen.getByText('Catalog 9.9')).toBeTruthy();
  });

  it('asks for a document until one is selected, then marks the selection and the URL', async () => {
    mockApi();
    render(<App />);
    expect(await screen.findByText('Select a document')).toBeTruthy();

    fireEvent.click(await screen.findByRole('link', { name: /^T02/ }));
    expect(await screen.findByRole('heading', { level: 2, name: /T02 A report about two people/ })).toBeTruthy();
    expect(screen.getByRole('link', { name: /^T02/ }).getAttribute('aria-current')).toBe('page');
    expect(window.location.hash).toBe('#T02');
  });

  it('opens the document and case named in the URL', async () => {
    mockApi();
    window.location.hash = '#T02/case-2';
    render(<App />);
    const tab = await screen.findByRole('tab', { name: /Second person/ });
    expect(tab.getAttribute('aria-selected')).toBe('true');
    expect(screen.getByRole('tabpanel', { name: /Second person/ })).toBeTruthy();
  });
});

describe('cases', () => {
  it('switches between cases by click and by arrow keys, keeping the document', async () => {
    mockApi();
    await openDocument('T02');
    const tabs = screen.getAllByRole('tab');
    expect(tabs.map((t) => t.textContent)).toEqual(['Case 1First person', 'Case 2Second person']);
    expect(personCode()).toBe('AA');

    fireEvent.click(tabs[1]);
    expect(personCode()).toBe('BB');
        expect(window.location.hash).toBe('#T02/case-2');
    expect(screen.getByRole('heading', { level: 2, name: /^T02/ })).toBeTruthy();

    fireEvent.keyDown(screen.getAllByRole('tab')[1], { key: 'ArrowRight' });
    expect(screen.getAllByRole('tab')[0].getAttribute('aria-selected')).toBe('true');
    expect(document.activeElement).toBe(screen.getAllByRole('tab')[0]);
    expect(personCode()).toBe('AA');
  });

  it('starts a new case with no field selected', async () => {
    mockApi();
    await openDocument('T02');
    fireEvent.click(fieldButton('Person code'));
    expect(activeHighlight()).toBe('AA');
    fireEvent.click(screen.getAllByRole('tab')[1]);
    expect(activeHighlight()).toBe('');
  });

  it('shows a document with no cases as intentional, with its text and flags', async () => {
    mockApi();
    await openDocument('T03');
    expect(screen.getByText('No cases in this document')).toBeTruthy();
    expect(screen.getAllByText('no adverse event').length).toBeGreaterThan(0);
    expect(screen.getByText(/The box was dented/)).toBeTruthy();
    expect(screen.queryByRole('tablist')).toBeNull();
    expect(screen.queryByRole('tabpanel')).toBeNull();
    expect(screen.getByRole('region', { name: 'Document text' }).textContent).toMatch(/The box was dented/);
    expect(screen.getAllByText('0 cases').length).toBeGreaterThan(0);
  });

  it('says when the URL names a case the document does not have', async () => {
    mockApi();
    window.location.hash = '#T02/case-7';
    render(<App />);
    expect(await screen.findByText('This document has no case 7')).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Go to case 1' }));
    expect(personCode()).toBe('AA');
  });
});

describe('fields', () => {
  it('renders fields from the catalog: its sections, labels, order and controls', async () => {
    mockApi();
    await openDocument('T01');
    // One case: no tabs, so no tab panel either.
    expect(screen.queryByRole('tablist')).toBeNull();
    expect(screen.getByRole('group', { name: 'Person XY' })).toBeTruthy();
    const sections = screen.getAllByRole('heading', { level: 3 }).map((h) => h.textContent);
    expect(sections).toEqual(['Document text', 'Fields', 'Who it is about', 'What happened']);

    const labels = [...document.querySelectorAll('.field-label')].map((b) => b.textContent);
    expect(labels).toEqual(catalog.fields.map((f) => f.label));

    // coded: every option, the chosen one checked.
    const shade = within(fieldRow('Shade'));
    expect(input(shade.getByRole('radio', { name: 'Light' })).checked).toBe(false);
    expect(input(shade.getByRole('radio', { name: 'Dark' })).checked).toBe(true);
    // coded_multi: a multi-select of every option.
    const boxes = within(fieldRow('How bad')).getAllByRole('checkbox').map(input);
    expect(boxes.map((c) => [c.value, c.checked])).toEqual([
      ['mild', true],
      ['severe', true],
      ['fatal', false],
    ]);
    // date: a date control.
    expect(input(within(fieldRow('When it began')).getByLabelText('When it began value')).type).toBe('date');
    // Read-only throughout.
    expect(boxes.every((c) => c.matches(':disabled'))).toBe(true);
  });

  it('renders a date value in its date control', async () => {
    const t02 = structuredClone(details.T02);
    t02.output!.cases[0].fields.when_it_began = {
      status: 'extracted',
      value: '2026-03-01',
      confidence: 'sure',
      provenance: [{ quote: 'AA', start: 19, end: 21 }],
    };
    mockApi({ '/api/documents/T02': t02 });
    await openDocument('T02');
    expect(input(screen.getByLabelText('When it began value')).value).toBe('2026-03-01');
  });

  it('follows a field added to the catalog, with no code for it', async () => {
    mockApi({
      '/api/catalog': {
        ...catalog,
        sections: [...catalog.sections, { id: 'extra', label: 'Added later' }],
        fields: [
          ...catalog.fields,
          {
            id: 'added_field',
            label: 'Route taken',
            section: 'extra',
            type: 'coded',
            options: [
              { code: 'by_mouth', label: 'By mouth' },
              { code: 'by_vein', label: 'By vein' },
            ],
          },
        ],
      },
    });
    await openDocument('T02');
    expect(screen.getByRole('heading', { level: 3, name: 'Added later' })).toBeTruthy();
    const row = within(fieldRow('Route taken'));
    expect(row.getByText('Missing')).toBeTruthy();
    expect(input(row.getByRole('radio', { name: 'By vein' })).checked).toBe(false);
  });

  it('shows each state distinctly, with confidence, notes and problems', async () => {
    mockApi();
    await openDocument('T01');
    const states: [string, string][] = [
      ['Person code', 'Extracted'],
      ['Years lived', 'Conflict'],
      ['Thing taken', 'Invalid'],
      ['When it began', 'Unknown'],
      ['What was felt', 'Missing'],
    ];
    for (const [label, state] of states) {
      const row = fieldRow(label);
      expect(within(row).getByText(state)).toBeTruthy();
      expect(row.className).toContain(`state-${state.toLowerCase()}`);
    }
    expect(within(fieldRow('Person code')).getByText('sure')).toBeTruthy();
    expect(within(fieldRow('How bad')).getByText('unsure').className).toContain('badge-confidence-bottom');
    expect(within(fieldRow('Years lived')).getByText('42 in one place, 24 in another.')).toBeTruthy();
    expect(within(fieldRow('Thing taken')).getByText('not one of the allowed values')).toBeTruthy();
    expect(within(fieldRow('Thing taken')).getByText('output says extracted')).toBeTruthy();
    expect(screen.getByText("the case has no field 'what_was_felt'")).toBeTruthy();
    expect(screen.getByText(/output breaks the contract/)).toBeTruthy();
  });

  it('counts fields by state and filters to those that need attention', async () => {
    mockApi();
    await openDocument('T01');
    const counts = screen.getByRole('list', { name: 'Fields by state' }).textContent;
    expect(counts).toBe('Invalid 1Missing 1Conflict 1Unknown 1Extracted 3');

    fireEvent.click(screen.getByRole('checkbox', { name: /Needs attention only \(6\)/ }));
    const labels = [...document.querySelectorAll('.field-label')].map((b) => b.textContent);
    expect(labels).toEqual(['Years lived', 'Shade', 'Thing taken', 'When it began', 'How bad', 'What was felt']);
  });
});

describe('evidence', () => {
  it('highlights the quote of a selected field in text with emoji before it', async () => {
    mockApi();
    await openDocument('T01');
    expect(activeHighlight()).toBe('');

    fireEvent.click(fieldButton('Person code'));
    expect(activeHighlight()).toBe('Person: XY');
    expect(fieldButton('Person code').getAttribute('aria-pressed')).toBe('true');
    expect(screen.getByText(/quote 1 of 1/)).toBeTruthy();

    fireEvent.click(fieldButton('How bad'));
    expect(activeHighlight()).toBe('dizzy 😵‍💫 and sick');
  });

  it('steps through several quotes for one field, and back to the field', async () => {
    mockApi();
    await openDocument('T01');
    fireEvent.click(fieldButton('Years lived'));
    expect(activeHighlight()).toBe('42 years old');
    expect(document.querySelectorAll('mark.quote').length).toBe(2);

    fireEvent.click(screen.getByRole('button', { name: 'Next quote' }));
    expect(activeHighlight()).toBe('given as 24');
    expect(screen.getByText(/quote 2 of 2/)).toBeTruthy();

    fireEvent.click(within(fieldRow('Years lived')).getByRole('button', { name: /42 years old/ }));
    expect(activeHighlight()).toBe('42 years old');

    fireEvent.click(screen.getByRole('button', { name: 'Back to field' }));
    expect(document.activeElement).toBe(fieldButton('Years lived'));
  });

  it('scrolls the highlighted quote into view', async () => {
    const scrolled = vi.fn();
    Element.prototype.scrollIntoView = scrolled;
    try {
      mockApi();
      await openDocument('T01');
      fireEvent.click(fieldButton('Shade'));
      expect(scrolled).toHaveBeenCalled();
      expect(scrolled.mock.contexts.at(-1)).toHaveProperty('textContent', 'shade dark');
    } finally {
      delete (Element.prototype as { scrollIntoView?: unknown }).scrollIntoView;
    }
  });

  it('does not highlight a quote that is not at its positions, and says why', async () => {
    const t01 = structuredClone(details.T01);
    const fields = t01.output!.cases[0].fields;
    fields.person_code.provenance = [{ quote: 'Person: XY', start: 0, end: 10 }];
    fields.thing_taken.provenance = [{ quote: 'Took Zorbanol', start: 900, end: 913 }];
    mockApi({ '/api/documents/T01': t01 });
    await openDocument('T01');

    const person = within(fieldRow('Person code'));
    expect(person.getByText(/not the quoted text/)).toBeTruthy();
    expect((person.getByRole('button', { name: /Person: XY/ }) as HTMLButtonElement).disabled).toBe(true);
    expect(within(fieldRow('Thing taken')).getByText(/outside the text/)).toBeTruthy();

    fireEvent.click(fieldButton('Person code'));
    expect(activeHighlight()).toBe('');
    expect(screen.getByText(/no evidence to highlight/)).toBeTruthy();
  });

  it('says when an extracted value cites no evidence', async () => {
    const t02 = structuredClone(details.T02);
    t02.output!.cases[0].fields.person_code.provenance = [];
    mockApi({ '/api/documents/T02': t02 });
    await openDocument('T02');
    expect(screen.getByText('No evidence is cited for this value.')).toBeTruthy();
  });

  it('renders the text whole, emoji included', async () => {
    mockApi();
    await openDocument('T01');
    fireEvent.click(fieldButton('Years lived'));
    expect(document.querySelector('.source-text')?.textContent).toBe(emojiText);
  });
});

describe('loading, errors and odd data', () => {
  it('shows the server error for the documents, and recovers on retry', async () => {
    let fail = true;
    mockApi({
      '/api/documents': () =>
        fail
          ? new Response(JSON.stringify({ error: 'unavailable', message: 'the catalog cannot be read' }), { status: 503 })
          : new Response(JSON.stringify([]), { status: 200 }),
    });
    render(<App />);
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toMatch(/Documents could not be loaded/);
    expect(alert.textContent).toMatch(/the catalog cannot be read/);

    fail = false;
    fireEvent.click(within(alert).getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('No documents to review.')).toBeTruthy();
  });

  it('shows when the backend cannot be reached', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
    render(<App />);
    const alerts = await screen.findAllByRole('alert');
    expect(alerts.map((a) => a.textContent).join(' ')).toMatch(/cannot be reached/);
    expect(await screen.findByText('API unavailable')).toBeTruthy();
  });

  it('shows an unknown document as an error', async () => {
    mockApi();
    window.location.hash = '#NOPE';
    render(<App />);
    expect(await screen.findByText('Document NOPE could not be loaded')).toBeTruthy();
  });

  it('shows the catalog error instead of fields when the catalog has the wrong shape', async () => {
    mockApi({ '/api/catalog': { catalog_version: '1', fields: 'none' } });
    render(<App />);
    expect(await screen.findByText(/catalog could not be loaded/)).toBeTruthy();
    expect(screen.getByText(/expected an object/)).toBeTruthy();
  });

  it('shows a document response of the wrong shape as an error', async () => {
    mockApi({ '/api/documents/T02': { ...details.T02, text: null } });
    window.location.hash = '#T02';
    render(<App />);
    expect(await screen.findByText('/text: expected a string')).toBeTruthy();
  });

  it('shows a malformed output as nothing to review, keeping the text', async () => {
    mockApi();
    await openDocument('T04');
    expect(screen.getByText('Nothing to review')).toBeTruthy();
    expect(screen.getByText(/output cannot be read, so there is nothing to review/)).toBeTruthy();
    expect(screen.getByText('not valid JSON')).toBeTruthy();
    expect(screen.getByText(/Some text\./)).toBeTruthy();
  });

  it('shows a missing output', async () => {
    mockApi({
      '/api/documents/T04': { ...details.T04, output_status: 'missing', output_problems: [] },
    });
    await openDocument('T04');
    expect(screen.getByText('There is no output for this document.')).toBeTruthy();
    expect(screen.getByText('The pipeline has not written an output.')).toBeTruthy();
  });

  it('shows drift, a recording that cannot be replayed, and a failed run', async () => {
    const t02 = structuredClone(details.T02);
    t02.run = { ...t02.run, status: 'failed', problems: ['the model did not answer'] };
    t02.recording = {
      ...t02.recording!,
      usable: false,
      drift: ['the catalog changed since recording'],
      problems: ['attempt-0001.json cannot be read'],
    };
    mockApi({ '/api/documents/T02': t02 });
    await openDocument('T02');
    expect(screen.getByText(/last pipeline run for this document failed/)).toBeTruthy();
    expect(screen.getByText('the model did not answer')).toBeTruthy();
    expect(screen.getByText(/Drift:/)).toBeTruthy();
    expect(screen.getByText('the catalog changed since recording')).toBeTruthy();
    expect(screen.getByText('attempt-0001.json cannot be read')).toBeTruthy();
  });

  it('shows a loading state while a document loads', async () => {
    let release: (r: Response) => void = () => {};
    mockApi({ '/api/documents/T02': () => new Promise<Response>((r) => (release = r)) });
    window.location.hash = '#T02';
    render(<App />);
    expect(await screen.findByText('Loading document T02…')).toBeTruthy();
    await act(async () => release(new Response(JSON.stringify(details.T02))));
    await waitFor(() => expect(screen.getByRole('heading', { level: 2, name: /^T02/ })).toBeTruthy());
  });
});
