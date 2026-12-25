import { useCallback, useEffect, useState } from 'react';
import { api } from './api/client';
import type { Catalog } from './api/types';
import { DocumentList } from './components/DocumentList';
import { DocumentView } from './components/DocumentView';
import { DuplicateList, DuplicatesView } from './components/DuplicatesView';
import { EmptyMessage, ErrorMessage, Loading } from './components/StateMessage';
import { formatHash, parseHash, type Selection } from './selection';
import { useLoad } from './useLoad';

/** Keeps the selection in the URL hash, so reload, back and shared links keep the reviewer's place. */
function useHashSelection(): [Selection, (s: Selection) => void] {
  const [selection, setSelection] = useState(() => parseHash(window.location.hash));
  useEffect(() => {
    const onChange = () => setSelection(parseHash(window.location.hash));
    window.addEventListener('hashchange', onChange);
    return () => window.removeEventListener('hashchange', onChange);
  }, []);
  const select = useCallback((s: Selection) => {
    const hash = formatHash(s);
    if (hash !== window.location.hash) window.location.hash = hash;
    setSelection(s);
  }, []);
  return [selection, select];
}

function SelectedDocument({
  catalog,
  selection,
  onSelect,
}: {
  catalog: Catalog;
  selection: Selection;
  onSelect: (s: Selection) => void;
}) {
  const id = selection.documentId;
  const [detail, retry] = useLoad(id, (signal) => api.document(id ?? '', signal));
  if (id === null) {
    return (
      <EmptyMessage title="Select a document">
        <p>Choose a document from the list to review its fields against its text.</p>
      </EmptyMessage>
    );
  }
  if (detail.state === 'loading') return <Loading what={`document ${id}`} />;
  if (detail.state === 'failed') {
    return <ErrorMessage title={`Document ${id} could not be loaded`} message={detail.message} onRetry={retry} />;
  }
  return (
    <DocumentView
      catalog={catalog}
      document={detail.value}
      caseNumber={selection.caseNumber}
      onSelectCase={(caseNumber) => onSelect({ documentId: id, caseNumber })}
    />
  );
}

export function App() {
  const [selection, select] = useHashSelection();
  const [catalog, retryCatalog] = useLoad('catalog', api.catalog);
  const [documents, retryDocuments] = useLoad('documents', api.documents);
  const [health] = useLoad('health', api.health);
  const [duplicates, retryDuplicates] = useLoad('duplicates', api.duplicates);
  const group = selection.duplicateGroup ?? null;

  return (
    <div className="app">
      <header className="app-header">
        <h1 className="app-title">Case Intake Reviewer</h1>
        <p className="app-status" aria-live="polite">
          {catalog.state === 'loaded' && <span>Catalog {catalog.value.catalog_version}</span>}
          {health.state === 'loaded' && <span>API {health.value.status}</span>}
          {health.state === 'failed' && <span className="text-error">API unavailable</span>}
          <span>Read-only</span>
        </p>
      </header>
      <div className="app-body">
        <nav className="sidebar" aria-labelledby="documents-heading">
          <h2 id="documents-heading" className="sidebar-title">
            Documents
            {documents.state === 'loaded' && <span className="count">{documents.value.length}</span>}
          </h2>
          {documents.state === 'loading' && <Loading what="documents" />}
          {documents.state === 'failed' && (
            <ErrorMessage title="Documents could not be loaded" message={documents.message} onRetry={retryDocuments} />
          )}
          {documents.state === 'loaded' && (
            <DocumentList
              documents={documents.value}
              selectedId={selection.documentId}
              onSelect={(documentId) => select({ documentId, caseNumber: 1 })}
            />
          )}
          <h2 id="duplicates-heading" className="sidebar-title">
            Duplicates
            {duplicates.state === 'loaded' && <span className="count">{duplicates.value.groups.length}</span>}
          </h2>
          {duplicates.state === 'loading' && <Loading what="duplicates" />}
          {duplicates.state === 'failed' && (
            <ErrorMessage title="Duplicates could not be loaded" message={duplicates.message} onRetry={retryDuplicates} />
          )}
          {duplicates.state === 'loaded' && <DuplicateList duplicates={duplicates.value} selectedGroup={group} />}
        </nav>
        <main className="main">
          {catalog.state === 'loading' && <Loading what="the catalog" />}
          {catalog.state === 'failed' && (
            <ErrorMessage
              title="The catalog could not be loaded, so no fields can be shown"
              message={catalog.message}
              onRetry={retryCatalog}
            />
          )}
          {catalog.state === 'loaded' && group === null && (
            <SelectedDocument catalog={catalog.value} selection={selection} onSelect={select} />
          )}
          {catalog.state === 'loaded' && group !== null && duplicates.state === 'loading' && <Loading what="duplicates" />}
          {catalog.state === 'loaded' && group !== null && duplicates.state === 'failed' && (
            <ErrorMessage title="Duplicates could not be loaded" message={duplicates.message} onRetry={retryDuplicates} />
          )}
          {catalog.state === 'loaded' && group !== null && duplicates.state === 'loaded' && (
            <DuplicatesView key={group} catalog={catalog.value} duplicates={duplicates.value} groupNumber={group} />
          )}
        </main>
      </div>
    </div>
  );
}
