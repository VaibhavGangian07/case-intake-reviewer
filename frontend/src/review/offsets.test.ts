import { describe, expect, it } from 'vitest';
import { CodePointIndex, locateQuote, sameQuote } from './offsets';

/** Code-point offsets of the first `quote` in `text`, computed independently of the code under test. */
function offsets(text: string, quote: string) {
  const at = text.indexOf(quote);
  const start = Array.from(text.slice(0, at)).length;
  return { quote, start, end: start + Array.from(quote).length };
}

function highlight(text: string, quote: string): string {
  const where = locateQuote(new CodePointIndex(text), text, offsets(text, quote));
  if (where.kind !== 'located') throw new Error(where.message);
  return text.slice(where.start, where.end);
}

describe('CodePointIndex', () => {
  it('maps every offset to itself in ASCII text', () => {
    const index = new CodePointIndex('plain text');
    expect(index.length).toBe(10);
    for (let i = 0; i <= 10; i++) expect(index.toUtf16(i)).toBe(i);
  });

  it('counts a Basic Multilingual Plane character as one unit', () => {
    const index = new CodePointIndex('café, naïve');
    expect(index.length).toBe('café, naïve'.length);
    expect(index.toUtf16(5)).toBe(5);
  });

  it('counts a supplementary character as one code point and two UTF-16 units', () => {
    const text = 'a😀b';
    expect(text.length).toBe(4);
    const index = new CodePointIndex(text);
    expect(index.length).toBe(3);
    expect([0, 1, 2, 3].map((cp) => index.toUtf16(cp))).toEqual([0, 1, 3, 4]);
  });

  it('counts each code point of an emoji sequence, as Python and Java do', () => {
    // Face with spiral eyes: U+1F635 U+200D U+1F4AB, three code points in five UTF-16 units.
    const index = new CodePointIndex('😵‍💫!');
    expect(index.length).toBe(4);
    expect(index.toUtf16(3)).toBe(5);
    expect(index.toUtf16(4)).toBe(6);
  });

  it('counts a lone surrogate as one code point', () => {
    const index = new CodePointIndex('a\uD83Db');
    expect(index.length).toBe(3);
    expect(index.toUtf16(2)).toBe(2);
  });

  it('rejects offsets that are not positions in the text', () => {
    const index = new CodePointIndex('a😀b');
    expect(index.toUtf16(-1)).toBeNull();
    expect(index.toUtf16(4)).toBeNull();
    expect(index.toUtf16(1.5)).toBeNull();
    expect(index.toUtf16(Number.NaN)).toBeNull();
  });

  it('handles empty text', () => {
    const index = new CodePointIndex('');
    expect(index.length).toBe(0);
    expect(index.toUtf16(0)).toBe(0);
    expect(index.toUtf16(1)).toBeNull();
  });
});

describe('locateQuote', () => {
  it('finds a quote after supplementary characters, where code points and UTF-16 units differ', () => {
    const text = '😀🎉 𝔸 Patient AB, 42.';
    const naive = offsets(text, 'Patient AB');
    // Slicing with the code-point offsets directly would land three units early.
    expect(text.slice(naive.start, naive.end)).not.toBe('Patient AB');
    expect(highlight(text, 'Patient AB')).toBe('Patient AB');
  });

  it('finds a quote that itself contains supplementary characters', () => {
    const text = 'x 🎉 felt 😵‍💫 dizzy 🎉 y';
    expect(highlight(text, 'felt 😵‍💫 dizzy')).toBe('felt 😵‍💫 dizzy');
  });

  it('finds quotes in many scripts', () => {
    const text = 'Ελληνικά, 日本語, עברית, 𠀋𠀌 then the quote';
    expect(highlight(text, 'the quote')).toBe('the quote');
    expect(highlight(text, '𠀋𠀌')).toBe('𠀋𠀌');
  });

  it('accepts a quote that differs only in case and runs of whitespace, as the checker does', () => {
    const text = '😀 Took  Drug\nDaily';
    const where = locateQuote(new CodePointIndex(text), text, { quote: 'took drug daily', start: 2, end: 18 });
    expect(where).toEqual({ kind: 'located', start: 3, end: 19 });
  });

  it('reports a quote that is not at its positions', () => {
    const text = 'one two three';
    const where = locateQuote(new CodePointIndex(text), text, { quote: 'three', start: 0, end: 5 });
    expect(where.kind).toBe('mismatch');
  });

  it('reports positions outside the text, and an end before the start', () => {
    const text = 'a😀b';
    const index = new CodePointIndex(text);
    expect(locateQuote(index, text, { quote: 'b', start: 2, end: 9 }).kind).toBe('out_of_range');
    expect(locateQuote(index, text, { quote: 'b', start: -1, end: 1 }).kind).toBe('out_of_range');
    expect(locateQuote(index, text, { quote: '', start: 2, end: 1 }).kind).toBe('out_of_range');
  });

  it('reports UTF-16 offsets that a client mistook for code points', () => {
    const text = '😀 Patient AB';
    const utf16Start = text.indexOf('Patient');
    const where = locateQuote(new CodePointIndex(text), text, {
      quote: 'Patient AB',
      start: utf16Start,
      end: utf16Start + 10,
    });
    expect(where.kind).not.toBe('located');
  });
});

describe('sameQuote', () => {
  it('ignores case and collapses whitespace, and nothing more', () => {
    expect(sameQuote('Age:\n  54', 'age: 54')).toBe(true);
    expect(sameQuote('Age: 54', 'Age: 45')).toBe(false);
    expect(sameQuote('Age 54', 'Age: 54')).toBe(false);
  });
});
