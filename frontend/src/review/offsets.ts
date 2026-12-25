import type { Provenance } from '../api/types';

/**
 * Provenance offsets count Unicode code points (as the output schema, the checker and Python's str do). JavaScript
 * strings index UTF-16 code units, where a character outside the Basic Multilingual Plane, such as an emoji, takes
 * two. This maps one to the other, so that `slice()` and highlighting land on the quoted text whatever the document
 * contains. A lone surrogate counts as one code point, as it does in Java and Python.
 */
export class CodePointIndex {
  /** utf16[cp] is the UTF-16 index where code point cp starts; utf16[length] is text.length. */
  private readonly utf16: Uint32Array;

  constructor(text: string) {
    const starts: number[] = [];
    let unit = 0;
    for (const ch of text) {
      starts.push(unit);
      unit += ch.length;
    }
    starts.push(unit);
    this.utf16 = Uint32Array.from(starts);
  }

  /** The number of code points in the text. */
  get length(): number {
    return this.utf16.length - 1;
  }

  /** The UTF-16 index of code-point offset `cp`, or null if it is not an offset in the text (0..length). */
  toUtf16(cp: number): number | null {
    if (!Number.isInteger(cp) || cp < 0 || cp > this.length) return null;
    return this.utf16[cp];
  }
}

/** A quote that was found at its positions: [start, end) in UTF-16 units, ready for slice(). */
export interface LocatedQuote {
  kind: 'located';
  start: number;
  end: number;
}

/** A quote that cannot be shown in the text, with the reason. Nothing is highlighted for it. */
export interface UnlocatedQuote {
  kind: 'out_of_range' | 'mismatch';
  message: string;
}

export type QuoteLocation = LocatedQuote | UnlocatedQuote;

/**
 * The checker's comparison: case is ignored and every run of whitespace counts as one space. The backend applies the
 * same rule before it calls an output valid; the UI repeats only this comparison, to decide whether to highlight.
 */
export function sameQuote(found: string, quote: string): boolean {
  const normal = (s: string) => s.replace(/\s+/gu, ' ').trim().toLowerCase();
  return normal(found) === normal(quote);
}

/** Where a provenance item is in the text, in UTF-16 units, or why it cannot be shown. */
export function locateQuote(index: CodePointIndex, text: string, provenance: Provenance): QuoteLocation {
  const start = index.toUtf16(provenance.start);
  const end = index.toUtf16(provenance.end);
  if (start === null || end === null || provenance.end < provenance.start) {
    return {
      kind: 'out_of_range',
      message: `Positions ${provenance.start}–${provenance.end} are outside the text (${index.length} characters).`,
    };
  }
  if (!sameQuote(text.slice(start, end), provenance.quote)) {
    return { kind: 'mismatch', message: 'The text at these positions is not the quoted text.' };
  }
  return { kind: 'located', start, end };
}
