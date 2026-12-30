import React from 'react';
import { IconDownload, IconExternalLink, IconRefresh } from './AppIcons';
import { formatBytesMb, openDesktopReleases } from '../api/updaterApi';
import { useDesktopUpdate } from './DesktopUpdateProvider';
import { DesktopReleaseNotes } from './DesktopReleaseNotes';

/** The actual profile update panel, shared with its offline regression fixture. */
export function DesktopUpdateSection({ showToast }: { showToast: (message: string) => void }) {
  const {
    currentVersion, currentNotes, info, checking, checked, error, check, openPrompt,
  } = useDesktopUpdate();
  return (
    <section className="surface-card desktop-update-section" aria-label="Оновлення ПК-версії">
      <div className="desktop-update-section-header">
        <div>
          <h2>Оновлення ПК-версії</h2>
          <p>Поточна версія: <strong className="tabular">v{currentVersion}</strong></p>
        </div>
        <div className="desktop-update-section-buttons">
          <button type="button" onClick={() => void openDesktopReleases().catch(() => showToast('Не вдалося відкрити сторінку версій'))}
            className="cta-secondary">
            <IconExternalLink size={14} />
            <span>Сторінка версій</span>
          </button>
          <button type="button" className="cta-primary" disabled={checking} onClick={() => void check(true)}>
            {checking ? <span className="spinner" /> : <IconRefresh size={14} />}
            <span>{checking ? 'Перевіряємо…' : 'Перевірити оновлення'}</span>
          </button>
        </div>
      </div>

      {info?.isNewer && (
        <div className="desktop-update-available">
          <div className="desktop-update-available-header">
            <div>
              <strong>Доступна версія: v{info.version}</strong>
              {info.sizeBytes > 0 && <p>Розмір оновлення: {formatBytesMb(info.sizeBytes)}</p>}
            </div>
            <button type="button" onClick={openPrompt} className="cta-primary">
              <IconDownload size={14} />
              <span>Встановити оновлення</span>
            </button>
          </div>
          <DesktopReleaseNotes items={info.notes} />
        </div>
      )}
      {info && !info.isNewer && <p className="desktop-update-current-status">Встановлена актуальна версія.</p>}
      {error && <p role="alert" className="desktop-update-error">{error}</p>}
      {checked && !info && <p className="desktop-update-current-status">Немає доступних оновлень.</p>}

      <div className="desktop-update-current-notes">
        <DesktopReleaseNotes title={'Що нового у вашій версії v' + currentVersion} items={currentNotes} />
      </div>
    </section>
  );
}
