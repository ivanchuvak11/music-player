import React, { useState } from 'react';
import { IconRefresh } from './AppIcons';
import { useHomeCharts } from './useHomeCharts';
import {
  chartRegionName, chartRegionOptions, initialChartKind, initialChartRegion, safeChartLink, saveChartKind, saveChartRegion,
  validChartRegion, type ChartKind,
} from '../api/chartsApi';
import { isTauriRuntime } from '../bridge/tauriBridge';

async function openChartLink(url: string) {
  const safe = safeChartLink(url);
  if (!safe) throw new Error('Invalid chart link');
  if (isTauriRuntime()) {
    const { invoke } = await import('@tauri-apps/api/core');
    await invoke('open_chart_link', { link: safe });
  } else {
    window.open(safe, '_blank', 'noopener,noreferrer');
  }
}

export const HomeCharts: React.FC = () => {
  const [region, setRegion] = useState(initialChartRegion);
  const [kind, setKind] = useState<ChartKind>(initialChartKind);
  const [showAll, setShowAll] = useState(false);
  const [linkError, setLinkError] = useState(false);
  const { snapshot, loading, error, unsupported, refresh } = useHomeCharts(region, kind);
  const rows = snapshot?.items ?? [];
  const visibleRows = showAll ? rows : rows.slice(0, 8);
  const changeRegion = (value: string) => {
    if (!validChartRegion(value)) return;
    setRegion(value);
    saveChartRegion(value);
    setShowAll(false);
    setLinkError(false);
  };
  const changeKind = (value: ChartKind) => {
    setKind(value);
    saveChartKind(value);
    setShowAll(false);
    setLinkError(false);
  };
  const updated = snapshot?.updatedAt
    ? new Intl.DateTimeFormat('uk-UA', { dateStyle: 'short', timeStyle: 'short' }).format(new Date(snapshot.updatedAt))
    : null;
  return (
    <section className="home-charts" aria-labelledby="home-charts-title">
      <div className="section-hdr">
        <h2 id="home-charts-title">Чарти</h2>
        <div className="home-charts-controls">
          <label htmlFor="home-charts-region" className="home-charts-region-label">Регіон</label>
          <select id="home-charts-region" value={region} onChange={event => changeRegion(event.target.value)}>
            {chartRegionOptions.map(code => <option key={code} value={code}>{chartRegionName(code)}</option>)}
          </select>
          <button type="button" className="home-charts-refresh" aria-label="Перевірити чарт" title="Перевірити чарт"
            disabled={loading} onClick={refresh}>
            <IconRefresh size={18} className={loading ? 'spin-icon' : undefined} />
          </button>
        </div>
      </div>
      <div className="home-charts-tabs" role="group" aria-label="Тип рейтингу">
        <button type="button" className={'chip' + (kind === 'popular' ? ' active' : '')} aria-pressed={kind === 'popular'}
          aria-controls="home-charts-content" onClick={() => changeKind('popular')}>Популярне</button>
        <button type="button" className={'chip' + (kind === 'viral' ? ' active' : '')} aria-pressed={kind === 'viral'}
          aria-controls="home-charts-content" onClick={() => changeKind('viral')}>Вірусне</button>
      </div>
      <div id="home-charts-content" aria-busy={loading}>
        {rows.length > 0 && <p className="home-charts-status" role="status">
          <span>{chartRegionName(region)} • {kind === 'popular' ? 'Хіти' : 'Вірусні тренди'}</span>
          {snapshot?.source && <span> • {snapshot.source}</span>}
          {updated && <span> • Дані станом на {updated}</span>}
          {snapshot?.status === 'stale' && <span> • Збережений рейтинг, може бути неактуальним</span>}
          {loading && <span> • Перевіряємо…</span>}
          {error && rows.length > 0 && <span> • Не вдалося оновити</span>}
        </p>}
        {rows.length === 0 ? (
          <p className="home-chart-empty" role="status">
            {loading ? 'Завантажуємо рейтинг…' : unsupported ? 'Сервер ще не підтримує цей розділ.'
              : error ? 'Не вдалося отримати рейтинг. Спробуйте пізніше.'
                : kind === 'viral' ? 'Поки немає доступного рейтингу вірусних треків для цього регіону.'
                  : 'Поки немає доступного рейтингу для цього регіону.'}
            {!loading && !unsupported && !error && snapshot?.status === 'unavailable' &&
              (region !== 'GLOBAL' || kind !== 'popular') &&
              <button type="button" className="home-chart-global" onClick={() => {
                changeRegion('GLOBAL');
                changeKind('popular');
              }}>Показати популярне у світі</button>}
          </p>
        ) : (
          <>
            <ol className="home-chart-grid" aria-label="Треки в порядку рейтингу" data-snapshot-id={snapshot?.snapshotId ?? undefined}>
              {visibleRows.map(row => {
                const link = safeChartLink(row.url);
                return (
                  <li className="home-chart-card" value={row.rank} key={row.rank + ':' + row.url}>
                    <span className="home-chart-rank" aria-label={'Місце ' + row.rank}>{row.rank}</span>
                    <span className="home-chart-meta">
                      <span className="card-title" title={row.title}>{row.title}</span>
                      <span className="card-sub" title={row.artist}>{row.artist}</span>
                      <span className="home-chart-source">{row.source}</span>
                    </span>
                    {link && <button type="button" className="home-chart-link" aria-label={'Відкрити ' + row.title + ' у джерелі'}
                      title="Відкрити в джерелі" onClick={() => {
                        setLinkError(false);
                        void openChartLink(link).catch(() => setLinkError(true));
                      }}>↗</button>}
                  </li>
                );
              })}
            </ol>
            {rows.length > 8 && <button type="button" className="home-charts-more" aria-expanded={showAll}
              onClick={() => setShowAll(value => !value)}>
              {showAll ? 'Показати менше' : 'Показати всі (' + rows.length + ')'}
            </button>}
          </>
        )}
        {linkError && <p className="home-charts-status" role="alert">Не вдалося відкрити джерело.</p>}
      </div>
    </section>
  );
};
