import { useEffect, useRef, type ReactNode } from 'react';

/** A highlighted range of the text, in UTF-16 units (see review/offsets.ts). */
export interface Highlight {
  start: number;
  end: number;
}

interface Props {
  text: string;
  highlights: Highlight[];
  /** The highlight to emphasise and scroll into view, by index in `highlights`; null for none. */
  active: number | null;
  /** Changes whenever the reviewer asks to see a quote, so that asking again scrolls to it again. */
  scrollRequest: number;
}

/**
 * Splits the text at every highlight boundary, so overlapping quotes still render as one pass over the text. Each
 * piece is marked if any highlight covers it, and active if the active highlight does.
 */
function pieces(text: string, highlights: Highlight[], active: number | null): ReactNode[] {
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
    const covering = highlights.map((h, n) => (h.start <= from && to <= h.end ? n : -1)).filter((n) => n >= 0);
    const piece = text.slice(from, to);
    if (covering.length === 0) {
      out.push(piece);
      continue;
    }
    const isActive = active !== null && covering.includes(active);
    out.push(
      <mark
        key={from}
        className={isActive ? 'quote is-active' : 'quote'}
        data-active-start={isActive && firstActive ? '' : undefined}
      >
        {piece}
      </mark>,
    );
    if (isActive) firstActive = false;
  }
  return out;
}

export function SourceText({ text, highlights, active, scrollRequest }: Props) {
  const container = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const mark = container.current?.querySelector('[data-active-start]');
    // Not every environment implements scrollIntoView (jsdom does not).
    if (mark instanceof HTMLElement && typeof mark.scrollIntoView === 'function') {
      mark.scrollIntoView({ block: 'center' });
    }
  }, [scrollRequest]);

  return (
    // Focusable so the text scrolls by keyboard; the section around it names it ("Document text").
    <div className="source-text" ref={container} tabIndex={0}>
      {pieces(text, highlights, active)}
    </div>
  );
}
