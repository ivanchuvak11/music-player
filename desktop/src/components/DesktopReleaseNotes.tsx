import React, { useId } from 'react';

export function DesktopReleaseNotes({
  items,
  title = 'Що нового',
}: {
  items: readonly string[];
  title?: string;
}) {
  const headingId = useId();
  return (
    <section className="desktop-release-notes" aria-labelledby={headingId}>
      <h3 id={headingId}>{title}</h3>
      {items.length ? (
        <div className="desktop-release-notes-scroll" tabIndex={0} role="region" aria-labelledby={headingId}>
          <ul>{items.map((item, index) => <li key={index}>{item}</li>)}</ul>
        </div>
      ) : <p className="desktop-release-notes-empty">Опис змін для цієї версії ще не додано.</p>}
    </section>
  );
}
