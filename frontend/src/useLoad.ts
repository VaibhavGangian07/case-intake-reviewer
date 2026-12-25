import { useCallback, useEffect, useState } from 'react';

/** A request's state as the UI shows it. */
export type Loadable<T> =
  | { state: 'loading' }
  | { state: 'loaded'; value: T }
  | { state: 'failed'; message: string };

/**
 * Runs `load` when `key` changes, cancels the request it replaces, and offers `retry`. A null key loads nothing
 * and stays loading, for a view that has nothing selected.
 */
export function useLoad<T>(
  key: string | null,
  load: (signal: AbortSignal) => Promise<T>,
): [Loadable<T>, () => void] {
  const [result, setResult] = useState<{ key: string | null; attempt: number; value: Loadable<T> }>({
    key,
    attempt: 0,
    value: { state: 'loading' },
  });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (key === null) return;
    const controller = new AbortController();
    load(controller.signal).then(
      (value) => setResult({ key, attempt, value: { state: 'loaded', value } }),
      (e: unknown) => {
        if (controller.signal.aborted) return;
        const message = e instanceof Error ? e.message : String(e);
        setResult({ key, attempt, value: { state: 'failed', message } });
      },
    );
    return () => controller.abort();
    // `load` is a new function on every render; the request depends only on the key and the attempt.
  }, [key, attempt]);

  const retry = useCallback(() => setAttempt((n) => n + 1), []);
  const current = result.key === key && result.attempt === attempt ? result.value : { state: 'loading' as const };
  return [current, retry];
}
