/**
 * The shapes the backend API returns (Checkpoint 11). Property names are the API's own snake_case, so a
 * response is used as it arrives. `output` is the committed extraction output, unchanged
 * (schema/extraction.schema.json); every other property describes that output beside it.
 */

// --- catalog (catalog/field_catalog.json, served unchanged by GET /api/catalog) ---

export type FieldType = 'string' | 'integer' | 'number' | 'date' | 'coded' | 'coded_multi' | 'string_list';

export const FIELD_TYPES: readonly FieldType[] = [
  'string', 'integer', 'number', 'date', 'coded', 'coded_multi', 'string_list',
];

export interface CatalogOption {
  code: string;
  label: string;
}

export interface CatalogField {
  id: string;
  label: string;
  section: string;
  type: FieldType;
  options?: CatalogOption[];
  validation?: { pattern?: string; min?: number; max?: number };
  guidance?: string;
}

export interface CatalogSection {
  id: string;
  label: string;
}

export interface Catalog {
  catalog_version: string;
  description?: string;
  /** Status code to its meaning, e.g. extracted, unknown, conflict. */
  statuses: Record<string, string>;
  confidence_levels: string[];
  sections: CatalogSection[];
  fields: CatalogField[];
}

// --- extraction output (out/<id>.json) ---

export interface Provenance {
  quote: string;
  /** Unicode code-point offset into the document text, inclusive. */
  start: number;
  /** Unicode code-point offset, exclusive. */
  end: number;
  page?: number;
}

export type FieldStatusCode = 'extracted' | 'unknown' | 'conflict';

export interface FieldResult {
  status: FieldStatusCode;
  value?: unknown;
  confidence?: string;
  provenance?: Provenance[];
  note?: string;
}

export interface OutputCase {
  case_index: number;
  label: string;
  fields: Record<string, FieldResult>;
}

export interface ExtractionOutput {
  document_id: string;
  catalog_version: string;
  model: string;
  flags: string[];
  cases: OutputCase[];
}

// --- the API's own descriptions ---

/** valid: passes the whole contract; invalid: served with problems; malformed: not served; missing: no file. */
export type OutputStatus = 'valid' | 'invalid' | 'malformed' | 'missing';

export const OUTPUT_STATUSES: readonly OutputStatus[] = ['valid', 'invalid', 'malformed', 'missing'];

/** A place where the output breaks the contract; `path` is a JSON Pointer into the output. */
export interface Problem {
  path: string;
  message: string;
}

/** The pipeline's last status file. `status` is ok, failed, missing (no file) or unreadable. */
export interface RunStatus {
  status: string;
  output_written: boolean | null;
  mode: string | null;
  source: string | null;
  fixture: string | null;
  catalog_version: string | null;
  notes: string[];
  problems: string[];
}

export interface Recording {
  fixture: string | null;
  usable: boolean;
  drift: string[];
  problems: string[];
}

export interface DocumentSummary {
  id: string;
  title: string;
  stretch: boolean;
  case_count: number | null;
  flags: string[] | null;
  output_status: OutputStatus;
  run_status: string;
  recording_usable: boolean;
  drift: boolean;
}

export interface DocumentDetail {
  id: string;
  title: string;
  stretch: boolean;
  /** The document text. Provenance offsets count its Unicode code points. */
  text: string;
  output: ExtractionOutput | null;
  output_status: OutputStatus;
  output_problems: Problem[];
  run: RunStatus;
  recording: Recording;
}

export interface Health {
  status: string;
  catalog_version: string;
  documents: number;
}
