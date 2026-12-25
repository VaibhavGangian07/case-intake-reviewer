import type { OutputStatus } from '../api/types';
import type { FieldState } from '../review/model';

/**
 * Small labels for states. Each state has its own colour class and its own word, so that no state is told by colour
 * alone.
 */

const FIELD_STATE_TEXT: Record<FieldState, string> = {
  extracted: 'Extracted',
  unknown: 'Unknown',
  conflict: 'Conflict',
  missing: 'Missing',
  invalid: 'Invalid',
};

export function FieldStateBadge({ state }: { state: FieldState }) {
  return <span className={`badge badge-state-${state}`}>{FIELD_STATE_TEXT[state]}</span>;
}

const OUTPUT_STATUS_TEXT: Record<OutputStatus, string> = {
  valid: 'Valid',
  invalid: 'Invalid output',
  malformed: 'Malformed output',
  missing: 'No output',
};

export function OutputStatusBadge({ status }: { status: OutputStatus }) {
  return <span className={`badge badge-output-${status}`}>{OUTPUT_STATUS_TEXT[status]}</span>;
}

/**
 * Confidence, ranked by the catalog's own order of levels (highest first): the rank picks the style, so the UI
 * follows a catalog that renames or adds levels.
 */
export function ConfidenceBadge({ level, levels }: { level: string; levels: string[] }) {
  const rank = levels.indexOf(level);
  const tone = rank === 0 ? 'top' : rank < 0 ? 'unrecognised' : rank === levels.length - 1 ? 'bottom' : 'middle';
  return (
    <span className={`badge badge-confidence badge-confidence-${tone}`} title="Confidence">
      {level}
      {rank < 0 && ' (not a catalog level)'}
    </span>
  );
}
