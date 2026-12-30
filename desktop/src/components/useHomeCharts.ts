import { useEffect, useRef, useState } from 'react';
import {
  chartCacheKey, chartSourceExpiresAt, chartSourceIsFresh, CHART_FOCUS_THROTTLE_MS, CHART_POLL_MS,
  CHART_STALE_MS, currentChartServer, fetchChart, getCachedChart, saveCachedChart,
  staleChart, type ChartKind, type ChartSnapshot,
} from '../api/chartsApi';

interface ChartViewState {
  key: string;
  snapshot: ChartSnapshot | null;
  loading: boolean;
  error: boolean;
  unsupported: boolean;
  receivedAt: number | null;
}
const recent = new Map<string, { state: ChartViewState; checkedAt: number }>();
function remember(state: ChartViewState) {
  recent.delete(state.key);
  recent.set(state.key, { state, checkedAt: Date.now() });
  while (recent.size > 8) recent.delete(recent.keys().next().value!);
}
function expired(state: ChartViewState, now = Date.now()): boolean {
  return Boolean(state.snapshot?.items.length && (
    !chartSourceIsFresh(state.snapshot, now) ||
    state.receivedAt === null || state.receivedAt > now || now - state.receivedAt >= CHART_STALE_MS
  ));
}
function recentCheck(key: string) {
  const row = recent.get(key);
  return row && !expired(row.state) && Date.now() - row.checkedAt < CHART_FOCUS_THROTTLE_MS && Date.now() >= row.checkedAt ? row : null;
}
function initialState(server: string, region: string, kind: ChartKind, key: string): ChartViewState {
  const cached = getCachedChart(server, region, kind);
  return recentCheck(key)?.state ?? {
    key, snapshot: staleChart(cached), receivedAt: cached?.verifiedAt ?? null,
    loading: false, error: false, unsupported: false,
  };
}

export function useHomeCharts(region: string, kind: ChartKind) {
  const server = currentChartServer();
  const key = chartCacheKey(server, region, kind);
  const [state, setState] = useState(() => initialState(server, region, kind, key));
  const refresh = useRef<() => void>(() => {});

  useEffect(() => {
    let disposed = false;
    let inFlight: AbortController | null = null;
    const checked = recentCheck(key);
    let lastCheck = checked?.checkedAt ?? -Infinity;
    let current = initialState(server, region, kind, key);
    const publish = (next: ChartViewState) => {
      if (!disposed) {
        current = next;
        setState(next);
      }
    };
    publish(current);
    const run = async (force = false) => {
      if (disposed || inFlight || (!force && Date.now() - lastCheck < CHART_FOCUS_THROTTLE_MS)) return;
      // Background tabs do not make periodic chart requests.
      if (!force && document.visibilityState === 'hidden') return;
      const controller = new AbortController();
      inFlight = controller;
      publish({ ...current, ...(expired(current) ? { snapshot: null, receivedAt: null } : {}), loading: true, error: false });
      try {
        // Read persisted state each round so it cannot outlive the freshness bound.
        const cached = getCachedChart(server, region, kind);
        const result = await fetchChart(server, region, kind, cached, controller.signal);
        if (disposed || controller.signal.aborted) return;
        saveCachedChart(server, region, kind, result.entry);
        const next = {
          key, snapshot: result.snapshot, loading: false, error: false,
          unsupported: Boolean(result.unsupported), receivedAt: result.entry?.verifiedAt ?? null,
        };
        publish(next);
        remember(next);
      } catch {
        if (disposed || controller.signal.aborted) return;
        const cached = getCachedChart(server, region, kind);
        const next = {
          key, snapshot: staleChart(cached), receivedAt: cached?.verifiedAt ?? null,
          loading: false, error: true, unsupported: false,
        };
        publish(next);
        remember(next);
      } finally {
        lastCheck = Date.now();
        if (inFlight === controller) inFlight = null;
      }
    };
    refresh.current = () => void run(true);
    void run();
    const automatic = () => void run();
    const timer = window.setInterval(automatic, CHART_POLL_MS);
    document.addEventListener('visibilitychange', automatic);
    window.addEventListener('focus', automatic);
    window.addEventListener('online', automatic);
    return () => {
      disposed = true;
      inFlight?.abort();
      window.clearInterval(timer);
      document.removeEventListener('visibilitychange', automatic);
      window.removeEventListener('focus', automatic);
      window.removeEventListener('online', automatic);
      refresh.current = () => {};
    };
  }, [key, server, region, kind]);

  // A selection may render before the effect cleans up the old request. The key
  // guard prevents one frame of another country's results (and A->B->A races).
  const view = state.key === key ? state : initialState(server, region, kind, key);
  useEffect(() => {
    if (!view.snapshot?.items.length || view.receivedAt === null) return;
    const expiresAt = Math.min(chartSourceExpiresAt(view.snapshot), view.receivedAt + CHART_STALE_MS);
    const timer = window.setTimeout(() => {
      if (Date.now() < expiresAt) return;
      setState(previous => previous.key === view.key && previous.snapshot === view.snapshot
        ? { ...previous, snapshot: null, receivedAt: null, error: true }
        : previous);
    }, Math.max(0, expiresAt - Date.now()));
    return () => window.clearTimeout(timer);
  }, [view.key, view.snapshot, view.receivedAt]);
  return { ...view, ...(expired(view) ? { snapshot: null, receivedAt: null } : {}), refresh: () => refresh.current() };
}
