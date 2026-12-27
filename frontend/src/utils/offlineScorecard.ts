import type { MatchDetail } from '../types/contract';

export interface CachedScorecard {
  detail: MatchDetail;
  savedAt: string;
}

export function offlineScorecardKey(matchId: string): string {
  return `krikbuzz:offline:scorecard:${matchId}`;
}

export function saveOfflineScorecard(detail: MatchDetail): void {
  try {
    const payload: CachedScorecard = {
      detail,
      savedAt: new Date().toISOString(),
    };
    window.localStorage.setItem(offlineScorecardKey(detail.id), JSON.stringify(payload));
  } catch {
    // ignore storage quota errors
  }
}

export function readOfflineScorecard(matchId: string): CachedScorecard | null {
  try {
    const raw = window.localStorage.getItem(offlineScorecardKey(matchId));
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<CachedScorecard>;
    if (!parsed || !parsed.detail || !parsed.savedAt) return null;
    return parsed as CachedScorecard;
  } catch {
    return null;
  }
}

export function formatCachedTime(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '--:--';
  return d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false });
}
