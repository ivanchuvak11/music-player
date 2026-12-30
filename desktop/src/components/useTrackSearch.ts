import { useEffect, useMemo, useState } from 'react';
import {
  searchAllSources, searchSources, type SearchScope, type SearchSource, type SearchUpdate,
} from '../api/musicApi';
import type { UnifiedTrack } from '../types/music';
import { createLocalSearchIndex } from '../utils/localSearch';
import { buildSearchIntent, mergeRankedGroups, rankAndFilterTracks } from '../utils/smartSearch';

interface Session {
  query: string;
  scope: SearchScope;
  online: boolean;
}

function useSource(source: SearchSource, session: Session, requested: boolean) {
  const [retryId, setRetryId] = useState(0);
  // Identity, not query equality, distinguishes A → B → A and two tries of A.
  const attempt = useMemo(() => ({ session, requested, retryId }), [session, requested, retryId]);
  const [last, setLast] = useState<{ attempt: typeof attempt; update: SearchUpdate }>();
  const update = last?.attempt === attempt ? last.update : undefined;
  const enabled = requested && session.online;

  useEffect(() => {
    if (!enabled) return;
    const controller = new AbortController();
    const timer = window.setTimeout(() => {
      void searchAllSources(session.query, {
        scope: source, signal: controller.signal,
        onProgress: next => setLast({ attempt, update: next }),
      });
    }, 300);
    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [attempt, session, source, enabled]);

  return {
    source, requested, loading: enabled && !update, update,
    retry: () => setRetryId(id => id + 1),
  };
}

export function useTrackSearch(
  input: string, scope: SearchScope, songsOnly: boolean | undefined,
  localTracks: UnifiedTrack[], enabled: boolean,
) {
  const [online, setOnline] = useState(navigator.onLine);
  useEffect(() => {
    const sync = () => setOnline(navigator.onLine);
    window.addEventListener('online', sync);
    window.addEventListener('offline', sync);
    return () => {
      window.removeEventListener('online', sync);
      window.removeEventListener('offline', sync);
    };
  }, []);

  const query = enabled ? input.trim() : '';
  const session = useMemo(() => ({ query, scope, online }), [query, scope, online]);
  const intent = useMemo(() => buildSearchIntent(query), [query]);
  const effectiveSongsOnly = scope !== 'radio' && (songsOnly ?? !intent.wantsMixOrLong);
  const sources = query ? searchSources(scope, effectiveSongsOnly) : [];
  const youtube = useSource('youtube', session, sources.includes('youtube'));
  const soundcloud = useSource('soundcloud', session, sources.includes('soundcloud'));
  const radio = useSource('radio', session, sources.includes('radio'));

  const includeLocal = Boolean(query) && (scope === 'local' || scope === 'all');
  const localIndex = useMemo(
    () => includeLocal ? createLocalSearchIndex(localTracks) : null, [localTracks, includeLocal],
  );
  const local = useMemo(
    () => localIndex?.search(query, effectiveSongsOnly) ?? [], [localIndex, query, effectiveSongsOnly],
  );
  const ranked = useMemo(() => ({
    local,
    youtube: rankAndFilterTracks(youtube.update?.tracks ?? [], intent, effectiveSongsOnly),
    soundcloud: rankAndFilterTracks(soundcloud.update?.tracks ?? [], intent, effectiveSongsOnly),
    radio: rankAndFilterTracks(radio.update?.tracks ?? [], intent, false),
  }), [intent, local, youtube.update, soundcloud.update, radio.update, effectiveSongsOnly]);
  const merged = useMemo(() => {
    if (scope !== 'all') return ranked[scope].map(item => item.track);
    // Keep the local preview stable as other groups arrive. A large library must
    // not use up every slot before the first provider card can be displayed.
    const perSource = 36;
    const groups = [ranked.local, ranked.youtube, ranked.soundcloud, ranked.radio];
    return mergeRankedGroups(groups.map(group => group.slice(0, perSource)), groups.length * perSource);
  }, [scope, ranked]);
  const statuses = [youtube, soundcloud, radio].filter(s => s.requested);
  const offline = !online && statuses.length > 0;
  const loading = statuses.some(s => s.loading);
  const failed = statuses.some(s => s.update?.issue);
  return { session, intent, ranked, merged, statuses, offline, loading, failed, effectiveSongsOnly };
}
