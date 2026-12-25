import { useMemo, useState } from 'react';
import { api } from '../api/client';
import type {
  Agreement,
  CasePair,
  CaseSide,
  Catalog,
  CatalogField,
  DocumentDetail,
  Duplicates,
  FieldResult,
} from '../api/types';
import { CodePointIndex, locateQuote } from '../review/offsets';
import { formatHash } from '../selection';
import { useLoad } from '../useLoad';
import { SourceText, type Highlight, type QuoteRef } from './SourceText';
import { EmptyMessage, ErrorMessage, Loading } from './StateMessage';

interface Props {
  catalog: Catalog;
  duplicates: Duplicates;
  /** From 1. */
  groupNumber: number;
}

/** A field's value as text for the comparison table; option codes are shown by their catalog label. */
export function valueText(field: CatalogField, result: FieldResult | undefined): string {
  if (result === undefined) return 'not in the output';
  if (result.status !== 'extracted') return result.status;
  const label = (code: unknown) => field.options?.find((o) => o.code === code)?.label ?? String(code);
  const v = result.value;
  if (Array.isArray(v)) return v.length === 0 ? 'none' : v.map((x) => (field.options ? label(x) : String(x))).join(', ');
  return field.options ? label(v) : String(v);
}

function agreementText(a: Agreement, pair: CasePair): string {
  switch (a) {
    case 'same':
      return 'Same';
    case 'overlap':
      return 'Partly the same';
    case 'different':
      return 'Differs';
    case 'only_first':
      return `Only in ${pair.first.document_id}`;
    case 'only_second':
      return `Only in ${pair.second.document_id}`;
    case 'neither':
      return 'Neither';
  }
}

const sideName = (s: CaseSide) => `${s.document_id} case ${s.case_index + 1}`;

/** One document's text with its case's evidence: every quote faint, the selected field's strong. */
function SideText({
  catalog,
  side,
  detail,
  selectedFieldId,
  request,
  onPick,
}: {
  catalog: Catalog;
  side: CaseSide;
  detail: DocumentDetail;
  selectedFieldId: string | null;
  request: number;
  onPick: (fieldId: string) => void;
}) {
  const text = detail.text ?? '';
  const index = useMemo(() => new CodePointIndex(text), [text]);
  const kase = detail.output?.cases[side.case_index];
  const highlights: Highlight[] = catalog.fields.flatMap((f) =>
    (kase?.fields[f.id]?.provenance ?? []).flatMap((p, quote) => {
      const l = locateQuote(index, text, p);
      return l.kind === 'located' ? [{ start: l.start, end: l.end, fieldId: f.id, quote }] : [];
    }),
  );
  const first = highlights.find((h) => h.fieldId === selectedFieldId);
  const active: QuoteRef | null = first ? { fieldId: first.fieldId, quote: first.quote } : null;
  const headingId = `side-${side.document_id}`;
  return (
    <section className="pane source-pane" aria-labelledby={headingId}>
      <div className="pane-head">
        <h3 id={headingId} className="pane-title">
          {sideName(side)}
          {side.label && ` · ${side.label}`}
        </h3>
        <a className="button button-small" href={formatHash({ documentId: side.document_id, caseNumber: side.case_index + 1 })}>
          Review this case
        </a>
      </div>
      <p className="side-title">{side.title}</p>
      {kase === undefined && <p className="field-warning">This document has no case {side.case_index + 1} now.</p>}
      <SourceText
        text={text}
        highlights={highlights}
        selectedFieldId={selectedFieldId}
        active={active}
        scrollRequest={request}
        onPick={(q) => onPick(q.fieldId)}
        labelOf={(id) => catalog.fields.find((f) => f.id === id)?.label ?? id}
      />
    </section>
  );
}

function PairComparison({ catalog, pair }: { catalog: Catalog; pair: CasePair }) {
  const [firstDoc, retryFirst] = useLoad(pair.first.document_id, (s) => api.document(pair.first.document_id, s));
  const [secondDoc, retrySecond] = useLoad(pair.second.document_id, (s) => api.document(pair.second.document_id, s));
  const [selected, setSelected] = useState<{ fieldId: string; request: number } | null>(null);
  const [differencesOnly, setDifferencesOnly] = useState(false);
  const select = (fieldId: string) => setSelected((s) => ({ fieldId, request: (s?.request ?? 0) + 1 }));

  if (firstDoc.state === 'loading' || secondDoc.state === 'loading') return <Loading what="the two documents" />;
  if (firstDoc.state === 'failed') {
    return <ErrorMessage title={`${pair.first.document_id} could not be loaded`} message={firstDoc.message} onRetry={retryFirst} />;
  }
  if (secondDoc.state === 'failed') {
    return <ErrorMessage title={`${pair.second.document_id} could not be loaded`} message={secondDoc.message} onRetry={retrySecond} />;
  }
  const a = firstDoc.value.output?.cases[pair.first.case_index];
  const b = secondDoc.value.output?.cases[pair.second.case_index];
  const byId = new Map(pair.fields.map((f) => [f.field_id, f]));
  const counts = new Map<Agreement, number>();
  pair.fields.forEach((f) => counts.set(f.agreement, (counts.get(f.agreement) ?? 0) + 1));
  const differs = (ag: Agreement | undefined) => ag !== 'same' && ag !== 'overlap' && ag !== 'neither';

  return (
    <>
      <div className="comparison">
        <div className="field-toolbar">
          <ul className="state-counts" aria-label="Fields by comparison">
            {(['same', 'overlap', 'different', 'only_first', 'only_second', 'neither'] as Agreement[])
              .filter((ag) => counts.has(ag))
              .map((ag) => (
                <li key={ag}>
                  <span className={`badge badge-agree-${ag}`}>{agreementText(ag, pair)}</span> {counts.get(ag)}
                </li>
              ))}
          </ul>
          <label className="toggle">
            <input type="checkbox" checked={differencesOnly} onChange={(e) => setDifferencesOnly(e.target.checked)} />
            Differences only
          </label>
        </div>
        <table className="comparison-table">
          <caption className="visually-hidden">
            Each catalog field in {sideName(pair.first)} and {sideName(pair.second)}
          </caption>
          <thead>
            <tr>
              <th scope="col">Field</th>
              <th scope="col">{sideName(pair.first)}</th>
              <th scope="col">Comparison</th>
              <th scope="col">{sideName(pair.second)}</th>
            </tr>
          </thead>
          {catalog.sections.map((section) => {
            const fields = catalog.fields
              .filter((f) => f.section === section.id)
              .filter((f) => !differencesOnly || differs(byId.get(f.id)?.agreement));
            if (fields.length === 0) return null;
            return (
              <tbody key={section.id}>
                <tr className="comparison-section">
                  <th scope="rowgroup" colSpan={4}>
                    {section.label}
                  </th>
                </tr>
                {fields.map((f) => {
                  const cmp = byId.get(f.id);
                  const isSelected = selected?.fieldId === f.id;
                  return (
                    <tr key={f.id} className={`agree-${cmp?.agreement ?? 'neither'}${isSelected ? ' is-selected' : ''}`}>
                      <th scope="row">
                        <button
                          type="button"
                          className="field-label"
                          aria-pressed={isSelected}
                          onClick={() => select(f.id)}
                        >
                          {f.label}
                        </button>
                      </th>
                      <td>{valueText(f, a?.fields[f.id])}</td>
                      <td>
                        {cmp ? (
                          <span className={`badge badge-agree-${cmp.agreement}`}>{agreementText(cmp.agreement, pair)}</span>
                        ) : (
                          <span className="hint">not compared</span>
                        )}
                        {cmp?.agreement === 'overlap' && cmp.shared.length > 0 && (
                          <span className="hint"> shared: {cmp.shared.join(', ')}</span>
                        )}
                      </td>
                      <td>{valueText(f, b?.fields[f.id])}</td>
                    </tr>
                  );
                })}
              </tbody>
            );
          })}
        </table>
        <p className="hint">
          Values are compared after ignoring case, spaces and punctuation; lists also ignore word order and hyphens.
          Only values both documents extracted are compared.
        </p>
      </div>
      <div className="review-split duplicate-split">
        {[{ side: pair.first, doc: firstDoc.value }, { side: pair.second, doc: secondDoc.value }].map(({ side, doc }) => (
          <SideText
            key={side.document_id}
            catalog={catalog}
            side={side}
            detail={doc}
            selectedFieldId={selected?.fieldId ?? null}
            request={selected?.request ?? 0}
            onPick={select}
          />
        ))}
      </div>
    </>
  );
}

export function DuplicatesView({ catalog, duplicates, groupNumber }: Props) {
  const group = duplicates.groups[groupNumber - 1];
  const [pairIndex, setPairIndex] = useState(0);

  if (group === undefined) {
    return (
      <EmptyMessage title={`There is no duplicate group ${groupNumber}`}>
        <p>
          {duplicates.groups.length === 0
            ? 'The pipeline found no documents that describe the same case.'
            : `There ${duplicates.groups.length === 1 ? 'is 1 group' : `are ${duplicates.groups.length} groups`}.`}
        </p>
      </EmptyMessage>
    );
  }
  const pair = group.pairs[Math.min(pairIndex, group.pairs.length - 1)];
  return (
    <article className="document-view duplicate-view" aria-labelledby="duplicate-heading">
      <header className="document-header">
        <div className="document-heading-row">
          <h2 id="duplicate-heading" className="document-heading">
            Possible duplicate: {group.document_ids.join(', ')}
          </h2>
          {group.confidence && <span className="badge badge-confidence">{group.confidence} confidence</span>}
        </div>
        <p className="duplicate-rule">
          The pipeline groups documents that describe the same patient, the same suspect drug and the same reaction,
          with no patient detail or start of treatment that differs. Nothing is merged: each document keeps its own
          output.
        </p>
        {group.reason && (
          <blockquote className="duplicate-reason" aria-label="The pipeline's reason">
            {group.reason}
          </blockquote>
        )}
        {pair && !pair.supported && (
          <div className="banner banner-warning" role="status">
            <p className="banner-title">
              The current outputs of these cases no longer meet the duplicate rules. The comparison shows how they differ.
            </p>
          </div>
        )}
        {duplicates.problems.length > 0 && (
          <div className="banner banner-warning" role="status">
            <p className="banner-title">Some of the groups cannot be compared.</p>
            <ul>
              {duplicates.problems.map((p) => (
                <li key={p}>{p}</li>
              ))}
            </ul>
          </div>
        )}
        {group.pairs.length > 1 && (
          <div className="case-tabs" role="group" aria-label="Pairs in this group">
            {group.pairs.map((p, i) => (
              <button
                key={i}
                type="button"
                className="case-tab"
                aria-pressed={i === pairIndex}
                onClick={() => setPairIndex(i)}
              >
                {p.first.document_id} and {p.second.document_id}
              </button>
            ))}
          </div>
        )}
      </header>
      {pair ? (
        <PairComparison key={`${pair.first.document_id}/${pair.second.document_id}`} catalog={catalog} pair={pair} />
      ) : (
        <EmptyMessage title="Nothing to compare">
          <p>The grouped documents have no cases that can be compared.</p>
        </EmptyMessage>
      )}
    </article>
  );
}

/** The sidebar's list of duplicate groups. */
export function DuplicateList({
  duplicates,
  selectedGroup,
}: {
  duplicates: Duplicates;
  selectedGroup: number | null;
}) {
  if (duplicates.status === 'missing') return <p className="hint">Not detected yet: run the pipeline.</p>;
  if (duplicates.status === 'malformed') {
    return <p className="text-error">out/duplicates.json cannot be read: {duplicates.problems.join('; ')}</p>;
  }
  if (duplicates.groups.length === 0) return <p className="hint">No documents describe the same case.</p>;
  return (
    <ul className="document-list">
      {duplicates.groups.map((g, i) => (
        <li key={i}>
          <a
            href={formatHash({ documentId: null, caseNumber: 1, duplicateGroup: i + 1 })}
            className={`document-item${selectedGroup === i + 1 ? ' is-selected' : ''}`}
            aria-current={selectedGroup === i + 1 ? 'page' : undefined}
          >
            <span className="document-item-top">
              <span className="document-id">{g.document_ids.join(' · ')}</span>
            </span>
            <span className="document-title">Same case, {g.document_ids.length} documents</span>
            {g.confidence && (
              <span className="document-meta">
                <span className="tag">{g.confidence} confidence</span>
              </span>
            )}
          </a>
        </li>
      ))}
    </ul>
  );
}
