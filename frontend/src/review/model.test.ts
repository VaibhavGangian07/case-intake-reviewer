import { describe, expect, it } from 'vitest';
import type { Catalog } from '../api/types';
import { catalog, details } from '../test/fixtures';
import { documentProblems, flagText, pointerSegments, reviewCase } from './model';

const t01 = details.T01;
const t01Output = t01.output!;

function stateById(review: ReturnType<typeof reviewCase>) {
  return Object.fromEntries(review.sections.flatMap((s) => s.fields).map((f) => [f.field.id, f.state]));
}

describe('reviewCase', () => {
  it('follows the catalog: its sections, in its order, with its fields in its order', () => {
    const review = reviewCase(catalog, t01Output.cases[0], 0, t01.output_problems);
    expect(review.sections.map((s) => s.label)).toEqual(['Who it is about', 'What happened']);
    expect(review.sections[0].fields.map((f) => f.field.label)).toEqual(['Person code', 'Years lived', 'Shade']);
    expect(review.sections[1].fields.map((f) => f.field.id)).toEqual([
      'thing_taken',
      'when_it_began',
      'how_bad',
      'what_was_felt',
    ]);
  });

  it('gives every field one of the five states', () => {
    const review = reviewCase(catalog, t01Output.cases[0], 0, t01.output_problems);
    expect(stateById(review)).toEqual({
      person_code: 'extracted',
      person_years: 'conflict',
      shade: 'extracted',
      thing_taken: 'invalid',
      when_it_began: 'unknown',
      how_bad: 'extracted',
      what_was_felt: 'missing',
    });
  });

  it('puts problems at their field, and the rest of the case problems beside the fields', () => {
    const review = reviewCase(catalog, t01Output.cases[0], 0, t01.output_problems);
    const thing = review.sections[1].fields[0];
    expect(thing.problems.map((p) => p.message)).toEqual(['not one of the allowed values']);
    expect(review.caseProblems.map((p) => p.message)).toEqual(["the case has no field 'what_was_felt'"]);
    // The problems belong to case 0 only.
    expect(reviewCase(catalog, t01Output.cases[0], 1, t01.output_problems).caseProblems).toEqual([]);
  });

  it('needs attention for anything but an extracted value at the highest confidence', () => {
    const review = reviewCase(catalog, t01Output.cases[0], 0, t01.output_problems);
    const attention = review.sections.flatMap((s) => s.fields).filter((f) => f.needsAttention);
    expect(attention.map((f) => f.field.id)).toEqual([
      'person_years',
      'shade',
      'thing_taken',
      'when_it_began',
      'how_bad',
      'what_was_felt',
    ]);
    expect(review.attentionCount).toBe(6);
  });

  it('shows a field added to the catalog, as missing, and a field the catalog dropped, by name', () => {
    const changed: Catalog = {
      ...catalog,
      fields: [
        ...catalog.fields.filter((f) => f.id !== 'shade'),
        { id: 'brand_new', label: 'A brand new field', section: 'elsewhere', type: 'string' },
      ],
    };
    const review = reviewCase(changed, t01Output.cases[0], 0, []);
    const last = review.sections[review.sections.length - 1];
    expect(last).toMatchObject({ id: 'elsewhere', label: 'elsewhere' });
    expect(last.fields.map((f) => [f.field.label, f.state])).toEqual([['A brand new field', 'missing']]);
    expect(review.fieldsNotInCatalog).toEqual(['shade']);
  });

  it('calls a status the catalog does not define invalid', () => {
    const kase = { case_index: 0, label: 'x', fields: { person_code: { status: 'guessed' } } };
    const review = reviewCase(catalog, kase as never, 0, []);
    expect(review.sections[0].fields[0].state).toBe('invalid');
  });

  it('reads escaped JSON Pointer segments', () => {
    expect(pointerSegments('/cases/0/fields/a~1b~0c')).toEqual(['cases', '0', 'fields', 'a/b~c']);
    expect(pointerSegments('')).toEqual([]);
  });

  it('separates problems with the whole output from those in a case', () => {
    const problems = [
      { path: '', message: 'whole' },
      { path: '/flags/0', message: 'flag' },
      { path: '/cases', message: 'cases' },
      { path: '/cases/0/label', message: 'in case' },
    ];
    expect(documentProblems(problems).map((p) => p.message)).toEqual(['whole', 'flag', 'cases']);
  });
});

describe('flagText', () => {
  it('reads a flag code as words and leaves free text alone', () => {
    expect(flagText('no_adverse_event')).toBe('no adverse event');
    expect(flagText('Looks like a fax_copy')).toBe('Looks like a fax_copy');
  });
});
