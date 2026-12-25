import { describe, expect, it } from 'vitest';
import { formatHash, parseHash } from './selection';

describe('selection in the URL hash', () => {
  it('round-trips a document and case', () => {
    expect(parseHash('#D04/case-2')).toEqual({ documentId: 'D04', caseNumber: 2 });
    expect(formatHash({ documentId: 'D04', caseNumber: 2 })).toBe('#D04/case-2');
    expect(formatHash({ documentId: 'D04', caseNumber: 1 })).toBe('#D04');
  });

  it('starts with nothing selected, and reads a bad case number as the first case', () => {
    expect(parseHash('')).toEqual({ documentId: null, caseNumber: 1 });
    expect(parseHash('#D01/case-0')).toEqual({ documentId: 'D01', caseNumber: 1 });
    expect(parseHash('#D01/whatever')).toEqual({ documentId: 'D01', caseNumber: 1 });
  });

  it('encodes ids that need it, and survives a broken encoding', () => {
    expect(formatHash({ documentId: 'a b/c', caseNumber: 1 })).toBe('#a%20b%2Fc');
    expect(parseHash('#a%20b%2Fc')).toEqual({ documentId: 'a b/c', caseNumber: 1 });
    expect(parseHash('#%E0%A4%A')).toEqual({ documentId: null, caseNumber: 1 });
  });
});
