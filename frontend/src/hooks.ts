// The only two pieces of "state management" the UI needs: polling a REST endpoint and listening
// to a Server-Sent Events stream. Plain useState/useEffect, no libraries.
import { useCallback, useEffect, useRef, useState } from 'react';
import { errorMessage } from './api';

export interface Polled<T> {
  data: T | undefined;
  /** Message of the last failed call; cleared by the next successful one. */
  error: string | undefined;
  /** Fetch now (e.g. right after a user action) instead of waiting for the next tick. */
  refresh: () => void;
}

/**
 * Calls `load` now and then every `intervalMs`, keeping the latest result. Changing `deps`
 * (e.g. the selected user) restarts it and clears the old data. Pass `enabled = false` to pause.
 */
export function usePolling<T>(load: () => Promise<T>, intervalMs: number, deps: unknown[] = [], enabled = true): Polled<T> {
  const [data, setData] = useState<T>();
  const [error, setError] = useState<string>();
  // Keep the newest `load` without restarting the timer on every render.
  const loadRef = useRef(load);
  loadRef.current = load;
  // The current run function, so refresh() can fetch now without clearing what is on screen.
  const runRef = useRef<() => void>(() => {});

  useEffect(() => {
    setData(undefined);
    setError(undefined);
    if (!enabled) return;
    let cancelled = false; // ignore answers that arrive after deps changed / unmount
    const run = () => {
      loadRef.current().then(
        (result) => { if (!cancelled) { setData(result); setError(undefined); } },
        (e) => { if (!cancelled) setError(errorMessage(e)); },
      );
    };
    runRef.current = run;
    run();
    const timer = setInterval(run, intervalMs);
    return () => { cancelled = true; clearInterval(timer); };
    // `deps` is spread on purpose: callers list what `load` depends on, as with useEffect.
  }, [intervalMs, enabled, ...deps]); // eslint-disable-line react-hooks/exhaustive-deps

  const refresh = useCallback(() => runRef.current(), []);
  return { data, error, refresh };
}

/** Pause before reopening a stream the browser gave up on. */
const RECONNECT_MS = 3000;

/**
 * Opens an EventSource on `url` (or nothing when url is undefined) and calls `onEvent` with the
 * parsed JSON of every event called `eventName`. Returns whether the stream is connected.
 *
 * The stream is reopened after any failure (see below). bet-service only sends changes made *after* a
 * client connects, so `onOpen` fires on every (re)connect: use it to reload the full list and
 * never miss a change that happened while disconnected.
 */
export function useEventSource<T>(
  url: string | undefined, eventName: string, onEvent: (data: T) => void, onOpen?: () => void,
): boolean {
  const [connected, setConnected] = useState(false);
  const onEventRef = useRef(onEvent);
  const onOpenRef = useRef(onOpen);
  onEventRef.current = onEvent;
  onOpenRef.current = onOpen;

  useEffect(() => {
    if (!url) return;
    let source: EventSource | undefined;
    let retry: ReturnType<typeof setTimeout> | undefined;
    let stopped = false;

    const open = () => {
      source = new EventSource(url);
      source.onopen = () => { setConnected(true); onOpenRef.current?.(); };
      source.onerror = () => {
        setConnected(false);
        // After a dropped connection the browser retries by itself (readyState CONNECTING). But an
        // HTTP error response (e.g. 502 from the proxy while bet-service is down) closes the
        // EventSource for good, so reopen it ourselves after a short pause.
        if (source?.readyState === EventSource.CLOSED && !stopped) {
          retry = setTimeout(open, RECONNECT_MS);
        }
      };
      source.addEventListener(eventName, (e) => onEventRef.current(JSON.parse((e as MessageEvent).data) as T));
    };
    open();

    return () => { stopped = true; clearTimeout(retry); source?.close(); setConnected(false); };
  }, [url, eventName]);

  return connected;
}
