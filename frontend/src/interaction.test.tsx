import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';
import type { DocumentDetail } from './api/types';
import { pickQuote } from './components/SourceText';
import { cp, details, mockApi } from './test/fixtures';

beforeEach(() => {
  window.location.hash = '';
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

async function open(id: string, overrides: Record<string, unknown> = {}) {
  mockApi(overrides);
  window.location.hash = `#${id}`;
  render(<App />);
  return screen.findByRole('heading', { level: 2, name: new RegExp(`^${id}`) });
}

function fieldButton(label: string): HTMLButtonElement {
  const button = [...document.querySelectorAll<HTMLButtonElement>('.field-label')].find((b) => b.textContent === label);
  if (!button) throw new Error(`no field labelled ${label}`);
  return button;
}

function selectedField(): string | null {
  return document.querySelector('.field-label[aria-pressed="true"]')?.textContent ?? null;
}

function activeHighlight(): string {
  return [...document.querySelectorAll('mark.is-active')].map((m) => m.textContent).join('');
}

/** The mark that shows exactly this text. */
function mark(text: string): HTMLElement {
  const found = [...document.querySelectorAll<HTMLElement>('.source-text mark')].find((m) => m.textContent === text);
  if (!found) throw new Error(`no highlight "${text}"`);
  return found;
}

function press(key: string, init: Partial<KeyboardEventInit> = {}, target: Element = document.body) {
  fireEvent.keyDown(target, { key, ...init });
}

const overlapText = 'Patient AB, aged 30, took Zorbanol.\n';

/** Two fields whose quotes overlap: "aged 30" lies inside "Patient AB, aged 30". */
const overlapping: DocumentDetail = {
  ...details.T02,
  id: 'T09',
  title: 'Overlapping quotes',
  text: overlapText,
  output: {
    document_id: 'T09',
    catalog_version: '9.9',
    model: 'test/model',
    flags: [],
    cases: [
      {
        case_index: 0,
        label: 'Patient AB',
        fields: {
          person_code: { status: 'extracted', value: 'AB', confidence: 'sure', provenance: [cp(overlapText, 'Patient AB, aged 30')] },
          person_years: { status: 'extracted', value: 30, confidence: 'sure', provenance: [cp(overlapText, 'aged 30')] },
        },
      },
    ],
  },
};

describe('clicking a highlighted quote', () => {
  it('shows the evidence of every field, and a click selects the field it belongs to', async () => {
    await open('T01');
    // Nothing selected: every located quote is there, faintly.
    expect(document.querySelectorAll('mark.quote').length).toBe(0);
    expect(document.querySelectorAll('mark.quote-other').length).toBeGreaterThanOrEqual(4);
    expect(mark('shade dark').title).toBe('Evidence for Shade. Click to select.');

    fireEvent.click(mark('shade dark'));

    expect(selectedField()).toBe('Shade');
    expect(activeHighlight()).toBe('shade dark');
    expect(screen.getByText(/quote 1 of 1/)).toBeTruthy();
    // The field's own quotes now stand out; the others stay faint.
    expect(mark('shade dark').className).toContain('quote is-active');
    expect(mark('Person: XY').className).toContain('quote-other');
  });

  it('selects the very quote that was clicked when a field has several', async () => {
    await open('T01');
    fireEvent.click(mark('given as 24'));
    expect(selectedField()).toBe('Years lived');
    expect(activeHighlight()).toBe('given as 24');
    expect(screen.getByText(/quote 2 of 2/)).toBeTruthy();

    fireEvent.click(mark('42 years old'));
    expect(activeHighlight()).toBe('42 years old');
    expect(screen.getByText(/quote 1 of 2/)).toBeTruthy();
  });

  it('keeps the field list and the text in step both ways', async () => {
    await open('T01');
    fireEvent.click(fieldButton('Thing taken'));
    expect(activeHighlight()).toBe('Took Zorbanol');
    fireEvent.click(mark('Person: XY'));
    expect(selectedField()).toBe('Person code');
    expect(fieldButton('Thing taken').getAttribute('aria-pressed')).toBe('false');
    expect(within(fieldButton('Person code').closest('li') as HTMLElement).getByRole('button', { name: /Person: XY/ })
      .getAttribute('aria-pressed')).toBe('true');
  });

  it('picks the most specific of overlapping quotes, and clicking again moves to the next', async () => {
    await open('T09', { '/api/documents/T09': overlapping });
    fireEvent.click(mark('aged 30'));
    expect(selectedField()).toBe('Years lived');

    fireEvent.click(mark('aged 30'));
    expect(selectedField()).toBe('Person code');
    expect(activeHighlight()).toBe('Patient AB, aged 30');

    // Only the longer quote covers "Patient AB, ".
    fireEvent.click(mark('Patient AB, '));
    expect(selectedField()).toBe('Person code');
  });

  it('does nothing when the reviewer is selecting text', async () => {
    await open('T01');
    vi.spyOn(window, 'getSelection').mockReturnValue({ toString: () => 'shade' } as Selection);
    fireEvent.click(mark('shade dark'));
    expect(selectedField()).toBeNull();
  });
});

describe('pickQuote', () => {
  const h = (fieldId: string, start: number, end: number, quote = 0) => ({ fieldId, start, end, quote });

  it('prefers the shortest quote, then the first, and cycles from the current one', () => {
    const covering = [h('long', 0, 20), h('short', 5, 10), h('same', 3, 8)];
    expect(pickQuote(covering, null)).toEqual({ fieldId: 'same', quote: 0 });
    expect(pickQuote(covering, { fieldId: 'same', quote: 0 })).toEqual({ fieldId: 'short', quote: 0 });
    expect(pickQuote(covering, { fieldId: 'short', quote: 0 })).toEqual({ fieldId: 'long', quote: 0 });
    expect(pickQuote(covering, { fieldId: 'long', quote: 0 })).toEqual({ fieldId: 'same', quote: 0 });
    expect(pickQuote([], null)).toBeNull();
  });
});

describe('keyboard shortcuts', () => {
  it('moves to the next and previous field, focusing it, and stops at the ends', async () => {
    await open('T01');
    const order = [...document.querySelectorAll('.field-label')].map((b) => b.textContent);

    press('j');
    expect(selectedField()).toBe(order[0]);
    expect(document.activeElement).toBe(fieldButton(order[0] as string));
    expect(activeHighlight()).toBe('Person: XY');

    press('j', {}, document.activeElement as Element);
    expect(selectedField()).toBe(order[1]);
    press('k', {}, document.activeElement as Element);
    expect(selectedField()).toBe(order[0]);
    press('k');
    expect(selectedField()).toBe(order[0]);

    order.slice(1).forEach(() => press('j'));
    expect(selectedField()).toBe(order[order.length - 1]);
    press('j');
    expect(selectedField()).toBe(order[order.length - 1]);
  });

  it('moves only through the fields shown when the list is filtered', async () => {
    await open('T01');
    fireEvent.click(screen.getByRole('checkbox', { name: /Needs attention only/ }));
    const shown = [...document.querySelectorAll('.field-label')].map((b) => b.textContent);
    expect(shown.length).toBeLessThan(7);

    shown.forEach(() => press('j'));
    expect(selectedField()).toBe(shown[shown.length - 1]);
    // While the checkbox has focus the keys still work: it takes no typed text.
    press('k', {}, screen.getByRole('checkbox', { name: /Needs attention only/ }));
    expect(selectedField()).toBe(shown[shown.length - 2]);
  });

  it('steps through the quotes of the selected field', async () => {
    await open('T01');
    fireEvent.click(fieldButton('Years lived'));
    expect(activeHighlight()).toBe('42 years old');
    press(']');
    expect(activeHighlight()).toBe('given as 24');
    press(']');
    expect(activeHighlight()).toBe('42 years old');
    press('[');
    expect(activeHighlight()).toBe('given as 24');
    expect(screen.getByRole('button', { name: 'Next quote' }).getAttribute('aria-keyshortcuts')).toBe(']');
  });

  it('switches case and moves focus to its tab', async () => {
    await open('T02');
    expect(screen.getAllByRole('tab')[0].getAttribute('aria-selected')).toBe('true');

    press('.');
    const second = await screen.findByRole('tab', { name: /Case 2/, selected: true });
    expect(document.activeElement).toBe(second);
    expect(window.location.hash).toBe('#T02/case-2');

    press('.');
    expect(window.location.hash).toBe('#T02/case-2');
    press(',');
    expect(await screen.findByRole('tab', { name: /Case 1/, selected: true })).toBeTruthy();
  });

  it('leaves keys alone in text fields, with modifiers, and when nothing would happen', async () => {
    await open('T01');
    const box = document.createElement('input');
    document.body.appendChild(box);
    box.focus();
    press('j', {}, box);
    expect(selectedField()).toBeNull();
    box.remove();

    press('j', { ctrlKey: true });
    press('j', { metaKey: true });
    press('j', { altKey: true });
    expect(selectedField()).toBeNull();

    const event = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true });
    document.body.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(false);
  });

  it('clears the selection with Escape', async () => {
    await open('T01');
    press('j');
    expect(selectedField()).not.toBeNull();
    press('Escape');
    expect(selectedField()).toBeNull();
    expect(activeHighlight()).toBe('');
  });

  it('lists the shortcuts on request, by button or with ?', async () => {
    await open('T01');
    const button = screen.getByRole('button', { name: 'Keyboard shortcuts' });
    expect(button.getAttribute('aria-expanded')).toBe('false');

    fireEvent.click(button);
    const help = screen.getByRole('region', { name: 'Keyboard shortcuts' });
    expect(within(help).getByText('Next field')).toBeTruthy();
    expect(within(help).getByText('Esc')).toBeTruthy();
    expect(button.getAttribute('aria-expanded')).toBe('true');

    press('?');
    expect(screen.queryByRole('region', { name: 'Keyboard shortcuts' })).toBeNull();
    press('?');
    expect(screen.getByRole('region', { name: 'Keyboard shortcuts' })).toBeTruthy();
  });
});
