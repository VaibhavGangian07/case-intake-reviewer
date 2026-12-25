import { useEffect, useRef, type MouseEvent, type ReactNode } from 'react';

/** A quote of one field, as a range of the text in UTF-16 units (see review/offsets.ts). */
export interface Highlight {
  start: number;
  end: number;
  fieldId: string;
  /** The quote's index in the field's provenance. */
  quote: number;
}

/** One quote of one field. */
export interface QuoteRef {
  fieldId: string;
  quote: number;
}

interface Props {
  text: string;
  /** Every quote that can be shown, of every field. */
  highlights: Highlight[];
  /** The field whose quotes stand out; the others are shown faintly. */
  selectedFieldId: string | null;
  /** The quote to emphasise and scroll into view; null for none. */
  active: QuoteRef | null;
  /** Changes whenever the reviewer asks to see a quote, so that asking again scrolls to it again. */
  scrollRequest: number;
  /** A highlight was clicked: select its field. */
  onPick?: (quote: QuoteRef) => void;
  /** A field's label, for the hint on its highlights. */
  labelOf?: (fieldId: string) => string;
}

const same = (a: QuoteRef | null, b: QuoteRef) => a !== null && a.fieldId === b.fieldId && a.quote === b.quote;

/**
 * Which quote a click on a piece of text means. Overlapping quotes share pieces: the shortest, most specific one
 * wins, and clicking again where the current quote is moves on to the next one under the pointer.
 */
export function pickQuote(covering: Highlight[], current: QuoteRef | null): QuoteRef | null {
  if (covering.length === 0) return null;
  const order = [...covering].sort((a, b) => a.end - a.start - (b.end - b.start) || a.start - b.start);
  const at = order.findIndex((h) => same(current, h));
  const next = order[at < 0 ? 0 : (at + 1) % order.length];
  return { fieldId: next.fieldId, quote: next.quote };
}

/**
 * Splits the text at every highlight boundary, so overlapping quotes still render as one pass over the text. A piece
 * is marked if any quote covers it: strongly when a quote of the selected field does, faintly otherwise.
 */
function pieces(text: string, props: Props): ReactNode[] {
  const { highlights, selectedFieldId, active, onPick, labelOf } = props;
  const cuts = new Set<number>([0, text.length]);
  highlights.forEach((h) => {
    if (h.end > h.start) {
      cuts.add(h.start);
      cuts.add(h.end);
    }
  });
  const points = [...cuts].sort((a, b) => a - b);
  const out: ReactNode[] = [];
  let firstActive = true;
  for (let i = 0; i < points.length - 1; i++) {
    const [from, to] = [points[i], points[i + 1]];
    const covering = highlights.filter((h) => h.start <= from && to <= h.end && h.end > h.start);
    const piece = text.slice(from, to);
    if (covering.length === 0) {
      out.push(piece);
      continue;
    }
    const isActive = covering.some((h) => same(active, h));
    const ofSelected = covering.some((h) => h.fieldId === selectedFieldId);
    const labels = [...new Set(covering.map((h) => labelOf?.(h.fieldId) ?? h.fieldId))];
    const pick = (e: MouseEvent) => {
      // A reviewer selecting text to copy it is not choosing a field.
      if ((globalThis.getSelection?.()?.toString() ?? '') !== '') return;
      e.preventDefault();
      const chosen = pickQuote(covering, active);
      if (chosen) onPick?.(chosen);
    };
    out.push(
      <mark
        key={from}
        className={`${ofSelected ? 'quote' : 'quote-other'}${isActive ? ' is-active' : ''}${onPick ? ' is-pickable' : ''}`}
        data-active-start={isActive && firstActive ? '' : undefined}
        data-fields={covering.map((h) => h.fieldId).join(' ')}
        title={onPick ? `Evidence for ${labels.join(', ')}. Click to select.` : undefined}
        onClick={onPick ? pick : undefined}
      >
        {piece}
      </mark>,
    );
    if (isActive) firstActive = false;
  }
  return out;
}

export function SourceText(props: Props) {
  const container = useRef<HTMLDivElement>(null);
  const { scrollRequest } = props;

  useEffect(() => {
    const mark = container.current?.querySelector('[data-active-start]');
    // Not every environment implements scrollIntoView (jsdom does not).
    if (mark instanceof HTMLElement && typeof mark.scrollIntoView === 'function') {
      mark.scrollIntoView({ block: 'center' });
    }
  }, [scrollRequest]);

  return (
    // Focusable so the text scrolls by keyboard; the section around it names it ("Document text"). Highlights are
    // not tab stops (a long report has hundreds): the field list, and its shortcuts, reach every quote by keyboard.
    <div className="source-text" ref={container} tabIndex={0}>
      {pieces(props.text, props)}
    </div>
  );
}
