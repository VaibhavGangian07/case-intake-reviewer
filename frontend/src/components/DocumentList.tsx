import type { DocumentSummary } from '../api/types';
import { flagText } from '../review/model';
import { OutputStatusBadge } from './Badges';

interface Props {
  documents: DocumentSummary[];
  selectedId: string | null;
  onSelect: (id: string) => void;
}

function caseCountText(count: number | null): string {
  if (count === null) return 'cases unknown';
  return count === 1 ? '1 case' : `${count} cases`;
}

/** Everything about a document's processing that is not "valid output from a usable, current recording". */
function warnings(d: DocumentSummary): string[] {
  const w: string[] = [];
  if (d.run_status !== 'ok') w.push(`run ${d.run_status}`);
  if (d.text_available && !d.recording_usable) w.push('recording not usable');
  if (d.drift) w.push('drift');
  return w;
}

export function DocumentList({ documents, selectedId, onSelect }: Props) {
  if (documents.length === 0) {
    return <p className="state-message state-empty">No documents to review.</p>;
  }
  return (
    <ul className="document-list">
      {documents.map((d) => {
        const selected = d.id === selectedId;
        const w = warnings(d);
        return (
          <li key={d.id}>
            <a
              href={`#${encodeURIComponent(d.id)}`}
              className={`document-item${selected ? ' is-selected' : ''}`}
              aria-current={selected ? 'page' : undefined}
              onClick={(e) => {
                e.preventDefault();
                onSelect(d.id);
              }}
            >
              <span className="document-item-top">
                <span className="document-id">{d.id}</span>
                {d.stretch && <span className="tag">stretch</span>}
                <OutputStatusBadge status={d.output_status} />
              </span>
              <span className="document-title">{d.title}</span>
              <span className="document-meta">
                <span>{caseCountText(d.case_count)}</span>
                {(d.flags ?? []).map((f) => (
                  <span key={f} className="tag">
                    {flagText(f)}
                  </span>
                ))}
                {w.map((text) => (
                  <span key={text} className="tag tag-warning">
                    {text}
                  </span>
                ))}
              </span>
            </a>
          </li>
        );
      })}
    </ul>
  );
}
