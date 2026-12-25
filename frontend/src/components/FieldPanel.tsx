import type { Catalog } from '../api/types';
import type { CaseReview, FieldReview, FieldState } from '../review/model';
import type { QuoteLocation } from '../review/offsets';
import { ConfidenceBadge, FieldStateBadge } from './Badges';
import { FieldValue } from './FieldValue';

interface Props {
  catalog: Catalog;
  review: CaseReview;
  /** Where each quote of a field is in the text, in provenance order. */
  locate: (field: FieldReview) => QuoteLocation[];
  selectedFieldId: string | null;
  activeQuote: number | null;
  attentionOnly: boolean;
  onAttentionOnlyChange: (value: boolean) => void;
  onSelectField: (fieldId: string, quote: number | null) => void;
}

const STATE_ORDER: FieldState[] = ['invalid', 'missing', 'conflict', 'unknown', 'extracted'];

/** The sections and fields the panel shows, in order: all of them, or only those that need attention. */
export function visibleSections(review: CaseReview, attentionOnly: boolean): CaseReview['sections'] {
  return review.sections
    .map((s) => ({ ...s, fields: attentionOnly ? s.fields.filter((f) => f.needsAttention) : s.fields }))
    .filter((s) => s.fields.length > 0);
}

/** The DOM id of a field's row, so the source panel can lead back to it. */
export function fieldRowId(fieldId: string): string {
  return `field-${fieldId}`;
}

function StateCounts({ review }: { review: CaseReview }) {
  const counts = new Map<FieldState, number>();
  review.sections.forEach((s) => s.fields.forEach((f) => counts.set(f.state, (counts.get(f.state) ?? 0) + 1)));
  return (
    <ul className="state-counts" aria-label="Fields by state">
      {STATE_ORDER.filter((s) => counts.has(s)).map((s) => (
        <li key={s}>
          <FieldStateBadge state={s} /> {counts.get(s)}
        </li>
      ))}
    </ul>
  );
}

function Evidence({
  field,
  locations,
  selected,
  activeQuote,
  onSelect,
}: {
  field: FieldReview;
  locations: QuoteLocation[];
  selected: boolean;
  activeQuote: number | null;
  onSelect: (quote: number) => void;
}) {
  const provenance = field.result?.provenance ?? [];
  if (provenance.length === 0) {
    return field.state === 'extracted' ? <p className="field-warning">No evidence is cited for this value.</p> : null;
  }
  return (
    <ol className="evidence" aria-label={`Evidence for ${field.field.label}`}>
      {provenance.map((p, i) => {
        const where = locations[i];
        const located = where.kind === 'located';
        const current = selected && activeQuote === i;
        return (
          <li key={i} className={`evidence-item${located ? '' : ' is-unlocated'}`}>
            <button
              type="button"
              className={`evidence-button${current ? ' is-current' : ''}`}
              aria-pressed={current}
              disabled={!located}
              onClick={() => onSelect(i)}
            >
              <q className="evidence-quote">{p.quote}</q>
              <span className="evidence-position">
                characters {p.start}–{p.end}
                {p.page !== undefined && `, page ${p.page}`}
              </span>
            </button>
            {!located && <p className="field-warning">{where.message} Not highlighted.</p>}
          </li>
        );
      })}
    </ol>
  );
}

function FieldRow({
  catalog,
  field,
  locations,
  selected,
  activeQuote,
  onSelect,
}: {
  catalog: Catalog;
  field: FieldReview;
  locations: QuoteLocation[];
  selected: boolean;
  activeQuote: number | null;
  onSelect: (quote: number | null) => void;
}) {
  const { result } = field;
  const firstLocated = locations.findIndex((l) => l.kind === 'located');
  const recordedStatus = field.state === 'invalid' && result ? result.status : null;
  return (
    <li
      id={fieldRowId(field.field.id)}
      className={`field-row state-${field.state}${selected ? ' is-selected' : ''}`}
    >
      <div className="field-head">
        <button
          type="button"
          className="field-label"
          aria-pressed={selected}
          onClick={() => onSelect(firstLocated >= 0 ? firstLocated : null)}
        >
          {field.field.label}
        </button>
        <span className="field-badges">
          <FieldStateBadge state={field.state} />
          {recordedStatus && <span className="hint">output says {recordedStatus}</span>}
          {result?.confidence && <ConfidenceBadge level={result.confidence} levels={catalog.confidence_levels} />}
        </span>
      </div>
      <div className="field-value">
        <FieldValue field={field.field} value={result?.status === 'extracted' ? result.value : undefined} />
      </div>
      {field.state === 'missing' && (
        <p className="field-warning">This catalog field is not in the output for this case.</p>
      )}
      {result?.note && <p className="field-note">{result.note}</p>}
      {field.problems.length > 0 && (
        <ul className="problems" aria-label={`Problems with ${field.field.label}`}>
          {field.problems.map((p, i) => (
            <li key={i}>{p.message}</li>
          ))}
        </ul>
      )}
      <Evidence
        field={field}
        locations={locations}
        selected={selected}
        activeQuote={activeQuote}
        onSelect={(quote) => onSelect(quote)}
      />
    </li>
  );
}

export function FieldPanel({
  catalog,
  review,
  locate,
  selectedFieldId,
  activeQuote,
  attentionOnly,
  onAttentionOnlyChange,
  onSelectField,
}: Props) {
  const sections = visibleSections(review, attentionOnly);

  return (
    <div className="field-panel">
      <div className="field-toolbar">
        <StateCounts review={review} />
        <label className="toggle">
          <input
            type="checkbox"
            checked={attentionOnly}
            onChange={(e) => onAttentionOnlyChange(e.target.checked)}
          />
          Needs attention only ({review.attentionCount})
        </label>
      </div>
      {review.caseProblems.length > 0 && (
        <ul className="problems" aria-label="Problems with this case">
          {review.caseProblems.map((p, i) => (
            <li key={i}>{p.message}</li>
          ))}
        </ul>
      )}
      {sections.length === 0 && (
        <p className="state-message state-empty">Every field is extracted at the highest confidence.</p>
      )}
      {sections.map((section) => (
        <section key={section.id} className="field-section" aria-labelledby={`section-${section.id}`}>
          <h3 id={`section-${section.id}`} className="section-title">
            {section.label}
          </h3>
          <ul className="field-list">
            {section.fields.map((f) => (
              <FieldRow
                key={f.field.id}
                catalog={catalog}
                field={f}
                locations={locate(f)}
                selected={f.field.id === selectedFieldId}
                activeQuote={activeQuote}
                onSelect={(quote) => onSelectField(f.field.id, quote)}
              />
            ))}
          </ul>
        </section>
      ))}
      {review.fieldsNotInCatalog.length > 0 && (
        <p className="field-warning">
          The output has fields the catalog does not list: {review.fieldsNotInCatalog.join(', ')}.
        </p>
      )}
    </div>
  );
}
