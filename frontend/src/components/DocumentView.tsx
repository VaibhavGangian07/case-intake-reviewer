import { useMemo, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import type { Catalog, DocumentDetail, OutputCase } from '../api/types';
import { documentProblems, flagText, reviewCase, type FieldReview } from '../review/model';
import { CodePointIndex, locateQuote, type LocatedQuote } from '../review/offsets';
import { OutputStatusBadge } from './Badges';
import { FieldPanel, fieldRowId } from './FieldPanel';
import { SourceText } from './SourceText';
import { EmptyMessage } from './StateMessage';

interface Props {
  catalog: Catalog;
  document: DocumentDetail;
  caseNumber: number;
  onSelectCase: (caseNumber: number) => void;
}

/** Banners for anything that makes the output less trustworthy than "valid, from a usable, current recording". */
function Conditions({ document }: { document: DocumentDetail }) {
  const { run, recording, output_status: status } = document;
  const docProblems = documentProblems(document.output_problems);
  const banners: { tone: 'error' | 'warning'; title: string; lines: string[] }[] = [];

  if (status === 'missing') {
    banners.push({ tone: 'error', title: 'There is no output for this document.', lines: [] });
  }
  if (status === 'malformed') {
    banners.push({
      tone: 'error',
      title: 'The output cannot be read, so there is nothing to review.',
      lines: document.output_problems.map((p) => (p.path ? `${p.path}: ${p.message}` : p.message)),
    });
  }
  if (status === 'invalid') {
    banners.push({
      tone: 'error',
      title: 'The output breaks the contract. Problems are shown at the fields they affect.',
      lines: docProblems.map((p) => (p.path ? `${p.path}: ${p.message}` : p.message)),
    });
  }
  if (run.status !== 'ok') {
    banners.push({
      tone: run.status === 'failed' ? 'error' : 'warning',
      title:
        run.status === 'failed'
          ? 'The last pipeline run for this document failed. The output shown is from an earlier run.'
          : `The pipeline's status for this document is ${run.status}.`,
      lines: [...run.problems, ...run.notes],
    });
  }
  if (recording.drift.length > 0) {
    banners.push({
      tone: 'warning',
      title: 'Drift: the recording that produced this output was made with a different setup.',
      lines: recording.drift,
    });
  }
  if (!recording.usable) {
    banners.push({
      tone: 'warning',
      title: 'The recording behind this output cannot be replayed.',
      lines: recording.problems,
    });
  }

  if (banners.length === 0) return null;
  return (
    <div className="conditions">
      {banners.map((b) => (
        <div key={b.title} className={`banner banner-${b.tone}`} role={b.tone === 'error' ? 'alert' : 'status'}>
          <p className="banner-title">{b.title}</p>
          {b.lines.length > 0 && (
            <ul>
              {b.lines.map((line, i) => (
                <li key={i}>{line}</li>
              ))}
            </ul>
          )}
        </div>
      ))}
    </div>
  );
}

function ProcessingDetails({ document }: { document: DocumentDetail }) {
  const { run, recording } = document;
  const rows: [string, string][] = [
    ['Pipeline run', run.status],
    ['Mode', run.mode ?? '—'],
    ['Source', run.source ?? '—'],
    ['Catalog version', run.catalog_version ?? '—'],
    ['Recording', recording.fixture ?? '—'],
    ['Replayable', recording.usable ? 'yes' : 'no'],
  ];
  if (document.output) rows.splice(1, 0, ['Model', document.output.model]);
  return (
    <details className="processing">
      <summary>Processing details</summary>
      <dl>
        {rows.map(([k, v]) => (
          <div key={k}>
            <dt>{k}</dt>
            <dd>{v}</dd>
          </div>
        ))}
      </dl>
    </details>
  );
}

function CaseTabs({
  cases,
  caseNumber,
  onSelectCase,
}: {
  cases: OutputCase[];
  caseNumber: number;
  onSelectCase: (n: number) => void;
}) {
  const tabs = useRef<(HTMLButtonElement | null)[]>([]);
  const move = (e: KeyboardEvent, n: number) => {
    const last = cases.length;
    const next =
      e.key === 'ArrowRight' ? (n % last) + 1
      : e.key === 'ArrowLeft' ? ((n + last - 2) % last) + 1
      : e.key === 'Home' ? 1
      : e.key === 'End' ? last
      : null;
    if (next === null) return;
    e.preventDefault();
    onSelectCase(next);
    tabs.current[next - 1]?.focus();
  };
  return (
    <div className="case-tabs" role="tablist" aria-label="Cases">
      {cases.map((c, i) => {
        const n = i + 1;
        const selected = n === caseNumber;
        return (
          <button
            key={i}
            ref={(el) => {
              tabs.current[i] = el;
            }}
            type="button"
            role="tab"
            id={`case-tab-${n}`}
            aria-selected={selected}
            aria-controls="case-panel"
            tabIndex={selected ? 0 : -1}
            className="case-tab"
            onClick={() => onSelectCase(n)}
            onKeyDown={(e) => move(e, n)}
          >
            <span className="case-tab-number">Case {n}</span>
            <span className="case-tab-label">{c.label}</span>
          </button>
        );
      })}
    </div>
  );
}

interface FieldSelection {
  fieldId: string;
  quote: number | null;
  /** Counts the reviewer's requests, so asking for the same quote again scrolls to it again. */
  request: number;
}

/** One case: its fields beside the text. Keyed by document and case, so a new case starts with nothing selected. */
function CaseReviewer({
  catalog,
  document,
  kase,
  position,
  index,
  inTabs,
}: {
  catalog: Catalog;
  document: DocumentDetail;
  kase: OutputCase;
  position: number;
  index: CodePointIndex;
  /** Whether case tabs control this view; a document with one case has none. */
  inTabs: boolean;
}) {
  const [selection, setSelection] = useState<FieldSelection | null>(null);
  const [attentionOnly, setAttentionOnly] = useState(false);
  const review = useMemo(
    () => reviewCase(catalog, kase, position, document.output_problems),
    [catalog, kase, position, document.output_problems],
  );
  const locate = (f: FieldReview) => (f.result?.provenance ?? []).map((p) => locateQuote(index, document.text, p));

  const selectedField =
    selection === null
      ? null
      : (review.sections.flatMap((s) => s.fields).find((f) => f.field.id === selection.fieldId) ?? null);
  const locations = selectedField ? locate(selectedField) : [];
  const located = locations
    .map((l, i) => ({ l, i }))
    .filter((x): x is { l: LocatedQuote; i: number } => x.l.kind === 'located');
  const activePosition = located.findIndex((x) => x.i === selection?.quote);

  const select = (fieldId: string, quote: number | null) =>
    setSelection((s) => ({ fieldId, quote, request: (s?.request ?? 0) + 1 }));
  const step = (by: number) => {
    if (!selectedField || located.length === 0) return;
    const next = located[(activePosition + by + located.length) % located.length];
    select(selectedField.field.id, next.i);
  };
  const backToField = () => {
    if (!selectedField) return;
    const row = globalThis.document.getElementById(fieldRowId(selectedField.field.id));
    if (row && typeof row.scrollIntoView === 'function') row.scrollIntoView({ block: 'center' });
    row?.querySelector<HTMLButtonElement>('.field-label')?.focus();
  };

  return (
    <div
      className="review-split"
      {...(inTabs
        ? { id: 'case-panel', role: 'tabpanel', 'aria-labelledby': `case-tab-${position + 1}` }
        : { 'aria-label': kase.label, role: 'group' })}
    >
      <section className="pane source-pane" aria-labelledby="source-heading">
        <div className="pane-head">
          <h3 id="source-heading" className="pane-title">
            Document text
          </h3>
          {selectedField && (
            <div className="evidence-bar" aria-live="polite">
              {located.length > 0 ? (
                <>
                  <span>
                    <strong>{selectedField.field.label}</strong>: quote {activePosition + 1} of {located.length}
                  </span>
                  {located.length > 1 && (
                    <>
                      <button type="button" className="button button-small" onClick={() => step(-1)}>
                        Previous quote
                      </button>
                      <button type="button" className="button button-small" onClick={() => step(1)}>
                        Next quote
                      </button>
                    </>
                  )}
                </>
              ) : (
                <span>
                  <strong>{selectedField.field.label}</strong>: no evidence to highlight
                </span>
              )}
              <button type="button" className="button button-small" onClick={backToField}>
                Back to field
              </button>
            </div>
          )}
        </div>
        <SourceText
          text={document.text}
          highlights={located.map((x) => x.l)}
          active={activePosition >= 0 ? activePosition : null}
          scrollRequest={selection?.request ?? 0}
        />
      </section>
      <section className="pane fields-pane" aria-labelledby="fields-heading">
        <div className="pane-head">
          <h3 id="fields-heading" className="pane-title">
            Fields
          </h3>
        </div>
        <FieldPanel
          catalog={catalog}
          review={review}
          locate={locate}
          selectedFieldId={selection?.fieldId ?? null}
          activeQuote={selection?.quote ?? null}
          attentionOnly={attentionOnly}
          onAttentionOnlyChange={setAttentionOnly}
          onSelectField={select}
        />
      </section>
    </div>
  );
}

/** The text alone, for a document with no case to review beside it. */
function TextOnly({ text, children }: { text: string; children: ReactNode }) {
  return (
    <div className="review-split">
      <section className="pane source-pane" aria-labelledby="source-heading">
        <div className="pane-head">
          <h3 id="source-heading" className="pane-title">
            Document text
          </h3>
        </div>
        <SourceText text={text} highlights={[]} active={null} scrollRequest={0} />
      </section>
      <section className="pane fields-pane">{children}</section>
    </div>
  );
}

export function DocumentView({ catalog, document, caseNumber, onSelectCase }: Props) {
  const index = useMemo(() => new CodePointIndex(document.text), [document.text]);
  const { output } = document;
  const cases = output?.cases ?? [];
  const kase = cases[caseNumber - 1];

  let body: ReactNode;
  if (output === null) {
    body = (
      <TextOnly text={document.text}>
        <EmptyMessage title="Nothing to review">
          <p>{document.output_status === 'missing' ? 'The pipeline has not written an output.' : 'The output cannot be read.'}</p>
        </EmptyMessage>
      </TextOnly>
    );
  } else if (cases.length === 0) {
    body = (
      <TextOnly text={document.text}>
        <EmptyMessage title="No cases in this document">
          <p>
            The extraction found no reportable case: a case needs an identifiable patient, a reporter, a suspect drug
            and an adverse event.
          </p>
          {output.flags.length > 0 && (
            <p>
              Flagged:{' '}
              {output.flags.map((f) => (
                <span key={f} className="tag">
                  {flagText(f)}
                </span>
              ))}
            </p>
          )}
        </EmptyMessage>
      </TextOnly>
    );
  } else if (kase === undefined) {
    body = (
      <EmptyMessage title={`This document has no case ${caseNumber}`}>
        <p>It has {cases.length === 1 ? '1 case' : `${cases.length} cases`}.</p>
        <button type="button" className="button" onClick={() => onSelectCase(1)}>
          Go to case 1
        </button>
      </EmptyMessage>
    );
  } else {
    body = (
      <CaseReviewer
        key={`${document.id}/${caseNumber}`}
        catalog={catalog}
        document={document}
        kase={kase}
        position={caseNumber - 1}
        index={index}
        inTabs={cases.length > 1}
      />
    );
  }

  return (
    <article className="document-view" aria-labelledby="document-heading">
      <header className="document-header">
        <div className="document-heading-row">
          <h2 id="document-heading" className="document-heading">
            <span className="document-id">{document.id}</span> {document.title}
          </h2>
          <OutputStatusBadge status={document.output_status} />
        </div>
        <div className="document-meta">
          <span>{cases.length === 1 ? '1 case' : `${cases.length} cases`}</span>
          {(output?.flags ?? []).map((f) => (
            <span key={f} className="tag">
              {flagText(f)}
            </span>
          ))}
          <ProcessingDetails document={document} />
        </div>
        <Conditions document={document} />
        {cases.length > 1 && <CaseTabs cases={cases} caseNumber={caseNumber} onSelectCase={onSelectCase} />}
      </header>
      {body}
    </article>
  );
}
