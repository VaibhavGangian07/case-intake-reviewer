import {
  AGREEMENTS,
  FIELD_TYPES,
  OUTPUT_STATUSES,
  type Catalog,
  type DocumentDetail,
  type DocumentSummary,
  type Duplicates,
  type Health,
} from './types';

/**
 * Checks that an API response has the shape the UI relies on, before it is used, so that unexpected data shows as an
 * error naming the wrong place instead of failing somewhere in a component. These checks cover structure only; the
 * output's own contract is checked by the backend, which reports what it finds in `output_status` and
 * `output_problems`.
 */
export class UnexpectedDataError extends Error {
  readonly path: string;

  constructor(path: string, expected: string) {
    super(`${path || 'response'}: expected ${expected}`);
    this.name = 'UnexpectedDataError';
    this.path = path;
  }
}

type Json = unknown;

function fail(path: string, expected: string): never {
  throw new UnexpectedDataError(path, expected);
}

function object(value: Json, path: string): Record<string, Json> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) fail(path, 'an object');
  return value as Record<string, Json>;
}

function array(value: Json, path: string): Json[] {
  if (!Array.isArray(value)) fail(path, 'an array');
  return value;
}

function string(value: Json, path: string): string {
  if (typeof value !== 'string') fail(path, 'a string');
  return value;
}

function nullableString(value: Json, path: string): void {
  if (value !== null) string(value, path);
}

function integer(value: Json, path: string): number {
  if (typeof value !== 'number' || !Number.isInteger(value)) fail(path, 'a whole number');
  return value;
}

function boolean(value: Json, path: string): void {
  if (typeof value !== 'boolean') fail(path, 'true or false');
}

function strings(value: Json, path: string): void {
  array(value, path).forEach((s, i) => string(s, `${path}/${i}`));
}

export function checkHealth(json: Json): Health {
  const h = object(json, '');
  string(h.status, '/status');
  string(h.catalog_version, '/catalog_version');
  integer(h.documents, '/documents');
  return json as Health;
}

export function checkCatalog(json: Json): Catalog {
  const c = object(json, '');
  string(c.catalog_version, '/catalog_version');
  const statuses = object(c.statuses, '/statuses');
  Object.entries(statuses).forEach(([k, v]) => string(v, `/statuses/${k}`));
  strings(c.confidence_levels, '/confidence_levels');
  const sections = array(c.sections, '/sections');
  sections.forEach((s, i) => {
    const section = object(s, `/sections/${i}`);
    string(section.id, `/sections/${i}/id`);
    string(section.label, `/sections/${i}/label`);
  });
  array(c.fields, '/fields').forEach((f, i) => {
    const p = `/fields/${i}`;
    const field = object(f, p);
    string(field.id, `${p}/id`);
    string(field.label, `${p}/label`);
    string(field.section, `${p}/section`);
    const type = string(field.type, `${p}/type`);
    if (!(FIELD_TYPES as readonly string[]).includes(type)) fail(`${p}/type`, `one of ${FIELD_TYPES.join(', ')}`);
    if (field.options !== undefined) {
      array(field.options, `${p}/options`).forEach((o, j) => {
        const option = object(o, `${p}/options/${j}`);
        string(option.code, `${p}/options/${j}/code`);
        string(option.label, `${p}/options/${j}/label`);
      });
    }
  });
  return json as Catalog;
}

function checkSummary(json: Json, path: string): void {
  const d = object(json, path);
  string(d.id, `${path}/id`);
  string(d.title, `${path}/title`);
  boolean(d.stretch, `${path}/stretch`);
  boolean(d.text_available, `${path}/text_available`);
  nullableString(d.source_file, `${path}/source_file`);
  if (d.case_count !== null) integer(d.case_count, `${path}/case_count`);
  if (d.flags !== null) strings(d.flags, `${path}/flags`);
  outputStatus(d.output_status, `${path}/output_status`);
  string(d.run_status, `${path}/run_status`);
  boolean(d.recording_usable, `${path}/recording_usable`);
  boolean(d.drift, `${path}/drift`);
}

export function checkDocumentList(json: Json): DocumentSummary[] {
  array(json, '').forEach((d, i) => checkSummary(d, `/${i}`));
  return json as DocumentSummary[];
}

function outputStatus(value: Json, path: string): void {
  const s = string(value, path);
  if (!(OUTPUT_STATUSES as readonly string[]).includes(s)) fail(path, `one of ${OUTPUT_STATUSES.join(', ')}`);
}

/** The output's shape is checked only as far as the UI reads it; the backend has validated the rest. */
function checkOutput(json: Json, path: string): void {
  const o = object(json, path);
  string(o.document_id, `${path}/document_id`);
  strings(o.flags, `${path}/flags`);
  array(o.cases, `${path}/cases`).forEach((c, i) => {
    const cp = `${path}/cases/${i}`;
    const kase = object(c, cp);
    integer(kase.case_index, `${cp}/case_index`);
    string(kase.label, `${cp}/label`);
    Object.entries(object(kase.fields, `${cp}/fields`)).forEach(([id, f]) => {
      const fp = `${cp}/fields/${id}`;
      const field = object(f, fp);
      string(field.status, `${fp}/status`);
      if (field.confidence !== undefined) string(field.confidence, `${fp}/confidence`);
      if (field.note !== undefined) string(field.note, `${fp}/note`);
      if (field.provenance !== undefined) {
        array(field.provenance, `${fp}/provenance`).forEach((p, j) => {
          const pp = `${fp}/provenance/${j}`;
          const prov = object(p, pp);
          string(prov.quote, `${pp}/quote`);
          integer(prov.start, `${pp}/start`);
          integer(prov.end, `${pp}/end`);
        });
      }
    });
  });
}

export function checkDocumentDetail(json: Json): DocumentDetail {
  const d = object(json, '');
  string(d.id, '/id');
  string(d.title, '/title');
  boolean(d.stretch, '/stretch');
  boolean(d.text_available, '/text_available');
  nullableString(d.source_file, '/source_file');
  if (d.text_available) string(d.text, '/text');
  else if (d.text !== null) fail('/text', 'null when text_available is false');
  if (d.output !== null) checkOutput(d.output, '/output');
  outputStatus(d.output_status, '/output_status');
  array(d.output_problems, '/output_problems').forEach((p, i) => {
    const problem = object(p, `/output_problems/${i}`);
    string(problem.path, `/output_problems/${i}/path`);
    string(problem.message, `/output_problems/${i}/message`);
  });
  const run = object(d.run, '/run');
  string(run.status, '/run/status');
  if (run.output_written !== null) boolean(run.output_written, '/run/output_written');
  ['mode', 'source', 'fixture', 'catalog_version'].forEach((k) => nullableString(run[k], `/run/${k}`));
  strings(run.notes, '/run/notes');
  strings(run.problems, '/run/problems');
  if (d.recording !== null || d.text_available) {
    const recording = object(d.recording, '/recording');
    nullableString(recording.fixture, '/recording/fixture');
    boolean(recording.usable, '/recording/usable');
    strings(recording.drift, '/recording/drift');
    strings(recording.problems, '/recording/problems');
  }
  return json as DocumentDetail;
}

export function checkDuplicates(json: Json): Duplicates {
  const d = object(json, '');
  if (!['valid', 'missing', 'malformed'].includes(string(d.status, '/status'))) {
    fail('/status', 'valid, missing or malformed');
  }
  strings(d.problems, '/problems');
  array(d.groups, '/groups').forEach((g, i) => {
    const at = `/groups/${i}`;
    const group = object(g, at);
    strings(group.document_ids, `${at}/document_ids`);
    nullableString(group.confidence, `${at}/confidence`);
    nullableString(group.reason, `${at}/reason`);
    array(group.pairs, `${at}/pairs`).forEach((p, j) => {
      const pat = `${at}/pairs/${j}`;
      const pair = object(p, pat);
      (['first', 'second'] as const).forEach((side) => {
        const c = object(pair[side], `${pat}/${side}`);
        string(c.document_id, `${pat}/${side}/document_id`);
        string(c.title, `${pat}/${side}/title`);
        integer(c.case_index, `${pat}/${side}/case_index`);
        nullableString(c.label, `${pat}/${side}/label`);
      });
      boolean(pair.supported, `${pat}/supported`);
      nullableString(pair.confidence, `${pat}/confidence`);
      array(pair.fields, `${pat}/fields`).forEach((f, k) => {
        const field = object(f, `${pat}/fields/${k}`);
        string(field.field_id, `${pat}/fields/${k}/field_id`);
        if (!AGREEMENTS.includes(string(field.agreement, `${pat}/fields/${k}/agreement`) as never)) {
          fail(`${pat}/fields/${k}/agreement`, AGREEMENTS.join(', '));
        }
        strings(field.shared, `${pat}/fields/${k}/shared`);
      });
    });
  });
  return json as Duplicates;
}
