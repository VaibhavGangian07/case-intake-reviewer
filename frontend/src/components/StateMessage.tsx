import type { ReactNode } from 'react';

/** Loading, empty and error states, in one consistent form. */

export function Loading({ what }: { what: string }) {
  return (
    <p className="state-message state-loading" role="status">
      Loading {what}…
    </p>
  );
}

export function ErrorMessage({ title, message, onRetry }: { title: string; message: string; onRetry?: () => void }) {
  return (
    <div className="state-message state-error" role="alert">
      <p className="state-title">{title}</p>
      <p>{message}</p>
      {onRetry && (
        <button type="button" className="button" onClick={onRetry}>
          Try again
        </button>
      )}
    </div>
  );
}

export function EmptyMessage({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="state-message state-empty">
      <p className="state-title">{title}</p>
      {children}
    </div>
  );
}
