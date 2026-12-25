import type { Catalog, CatalogField, FieldResult, OutputCase, Problem } from '../api/types';

/**
 * What the reviewer sees for one catalog field in one case. The first three states are the output's own statuses;
 * the UI adds two that the output cannot say about itself:
 * - missing: the catalog has the field and the case does not (for example a field added to the catalog later);
 * - invalid: the backend's contract check reported a problem at this field.
 */
export type FieldState = 'extracted' | 'unknown' | 'conflict' | 'missing' | 'invalid';

export interface FieldReview {
  field: CatalogField;
  state: FieldState;
  /** The field as the output has it; null when missing. */
  result: FieldResult | null;
  /** Contract problems the backend located at this field or below it. */
  problems: Problem[];
  /** Worth a reviewer's look: anything but an extracted value at the catalog's highest confidence. */
  needsAttention: boolean;
}

export interface SectionReview {
  id: string;
  label: string;
  fields: FieldReview[];
}

export interface CaseReview {
  sections: SectionReview[];
  /** Fields the case has that the catalog does not, by id as the output names them. */
  fieldsNotInCatalog: string[];
  /** Problems located at the case but not at one of its fields, such as a field missing from it. */
  caseProblems: Problem[];
  attentionCount: number;
}

/** A JSON Pointer's segments, unescaped (RFC 6901). */
export function pointerSegments(pointer: string): string[] {
  if (pointer === '') return [];
  return pointer
    .slice(1)
    .split('/')
    .map((s) => s.replace(/~1/g, '/').replace(/~0/g, '~'));
}

/** The problems of one case, by position in `cases`: those at a field, by field id, and the rest. */
function problemsOfCase(problems: Problem[], position: number) {
  const byField = new Map<string, Problem[]>();
  const rest: Problem[] = [];
  for (const problem of problems) {
    const [cases, index, fields, fieldId] = pointerSegments(problem.path);
    if (cases !== 'cases' || index !== String(position)) continue;
    if (fields === 'fields' && fieldId !== undefined) {
      byField.set(fieldId, [...(byField.get(fieldId) ?? []), problem]);
    } else {
      rest.push(problem);
    }
  }
  return { byField, rest };
}

/** Problems not located in any case: about the output as a whole, its flags or its header. */
export function documentProblems(problems: Problem[]): Problem[] {
  return problems.filter((p) => pointerSegments(p.path)[0] !== 'cases' || pointerSegments(p.path).length < 2);
}

function stateOf(catalog: Catalog, result: FieldResult | undefined, problems: Problem[]): FieldState {
  if (result === undefined) return 'missing';
  if (problems.length > 0 || !(result.status in catalog.statuses)) return 'invalid';
  return result.status;
}

/**
 * The review rows of one case, in catalog order, grouped by the catalog's sections. A field whose section the
 * catalog does not list is still shown, in a group named by its section id, after the listed sections.
 */
export function reviewCase(catalog: Catalog, kase: OutputCase, position: number, problems: Problem[]): CaseReview {
  const { byField, rest } = problemsOfCase(problems, position);
  const topConfidence = catalog.confidence_levels[0];
  const sections: SectionReview[] = catalog.sections.map((s) => ({ id: s.id, label: s.label, fields: [] }));
  const sectionById = new Map(sections.map((s) => [s.id, s]));

  for (const field of catalog.fields) {
    const result = Object.hasOwn(kase.fields, field.id) ? kase.fields[field.id] : undefined;
    const fieldProblems = byField.get(field.id) ?? [];
    const state = stateOf(catalog, result, fieldProblems);
    const needsAttention = state !== 'extracted' || result?.confidence !== topConfidence;
    let section = sectionById.get(field.section);
    if (section === undefined) {
      section = { id: field.section, label: field.section, fields: [] };
      sectionById.set(field.section, section);
      sections.push(section);
    }
    section.fields.push({ field, state, result: result ?? null, problems: fieldProblems, needsAttention });
  }

  const catalogIds = new Set(catalog.fields.map((f) => f.id));
  const nonEmpty = sections.filter((s) => s.fields.length > 0);
  return {
    sections: nonEmpty,
    fieldsNotInCatalog: Object.keys(kase.fields).filter((id) => !catalogIds.has(id)),
    caseProblems: [...rest, ...[...byField].filter(([id]) => !catalogIds.has(id)).flatMap(([, p]) => p)],
    attentionCount: nonEmpty.reduce((n, s) => n + s.fields.filter((f) => f.needsAttention).length, 0),
  };
}

/** A flag code as words: "no_adverse_event" reads "no adverse event". Free-text flags are left as written. */
export function flagText(flag: string): string {
  return /^[a-z0-9]+(_[a-z0-9]+)*$/.test(flag) ? flag.replace(/_/g, ' ') : flag;
}
