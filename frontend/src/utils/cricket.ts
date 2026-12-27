import type { Ball, PredictionBucket } from '../types/contract';

export function getBallBadgeLabel(ball: Ball): string {
  if (ball.isWicket) return 'W';
  if (ball.extrasType === 'WIDE') return `${ball.extrasRuns}wd`;
  if (ball.extrasType === 'NO_BALL') return `${ball.totalRuns}nb`;
  if (ball.extrasType === 'BYE') return `${ball.extrasRuns}b`;
  if (ball.extrasType === 'LEG_BYE') return `${ball.extrasRuns}lb`;
  return String(ball.runsBat);
}

export function getBallBadgeClasses(ball: Ball): { container: string; text: string } {
  if (ball.isWicket) {
    return { container: 'glass-lens-crimson', text: 'text-wicket-crimson-light' };
  }
  if (ball.extrasType !== 'NONE') {
    return { container: 'glass-lens-amber', text: 'text-extra-amber-light' };
  }
  if (ball.runsBat === 6) {
    return { container: 'glass-lens-violet', text: 'text-six-violet-light' };
  }
  if (ball.runsBat === 4) {
    return { container: 'glass-lens-cyan', text: 'text-four-cyan-light' };
  }
  return { container: 'glass-lens-smoked', text: 'text-on-surface' };
}

export function formatOverLabel(ball: Ball): string {
  // Contract uses 1-indexed over (1..20) and 1-indexed ballInOver (1..6).
  // Display standard cricket notation: over 1 ball 4 -> "0.4", over 2 ball 1 -> "1.1"
  return `${Math.max(0, ball.over - 1)}.${ball.ballInOver}`;
}

export function getInitials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return 'U';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

export function getBattingTeam(teamA: string, teamB: string, innings: number): string {
  return innings === 2 ? teamB : teamA;
}

export function computeRequiredRunRate(
  targetRuns: number | null,
  currentRuns: number,
  legalBalls: number,
  oversLimit: number,
): number | null {
  if (targetRuns === null) return null;
  const needed = targetRuns - currentRuns;
  if (needed <= 0) return 0;
  const remainingBalls = oversLimit * 6 - legalBalls;
  if (remainingBalls <= 0) return null;
  return Math.round(((needed * 6) / remainingBalls) * 100) / 100;
}

export function bucketForRuns(runs: number): PredictionBucket {
  if (runs <= 5) return '0-5';
  if (runs <= 10) return '6-10';
  return '11+';
}

export function bucketIndex(bucket: PredictionBucket): number {
  if (bucket === '0-5') return 0;
  if (bucket === '6-10') return 1;
  return 2;
}

export function scorePredictionPoints(
  predicted: PredictionBucket,
  actual: PredictionBucket,
): number {
  const diff = Math.abs(bucketIndex(predicted) - bucketIndex(actual));
  if (diff === 0) return 10;
  if (diff === 1) return 3;
  return 0;
}

export interface CompletedOverSummary {
  innings: number;
  over: number;
  totalRuns: number;
  wickets: number;
  bucket: PredictionBucket;
}

export function computeLastCompletedOver(
  balls: Ball[],
  currentInnings: number,
): CompletedOverSummary | null {
  // Group balls by (innings, over) for the active innings
  const grouped = new Map<number, { legalBalls: number; runs: number; wickets: number }>();
  for (const b of balls) {
    if (b.innings !== currentInnings) continue;
    const g = grouped.get(b.over) ?? { legalBalls: 0, runs: 0, wickets: 0 };
    if (b.isLegal) g.legalBalls += 1;
    g.runs += b.runsBat + b.extrasRuns;
    if (b.isWicket) g.wickets += 1;
    grouped.set(b.over, g);
  }

  let latestCompleted: number | null = null;
  for (const [overNum, stats] of grouped.entries()) {
    if (stats.legalBalls >= 6) {
      if (latestCompleted === null || overNum > latestCompleted) {
        latestCompleted = overNum;
      }
    }
  }

  if (latestCompleted === null) return null;
  const stats = grouped.get(latestCompleted)!;
  return {
    innings: currentInnings,
    over: latestCompleted,
    totalRuns: stats.runs,
    wickets: stats.wickets,
    bucket: bucketForRuns(stats.runs),
  };
}

export function formatChatTime(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  return d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

export function isOutOfScopeAnswer(answer: string): boolean {
  const lower = answer.toLowerCase();
  const patterns = [
    'only answer',
    'not in the match data',
    'do not have that information',
    'do not have information',
    "don't have information",
    "don't have that information",
    'do not have enough information',
    'not have recorded data',
    'no match data is recorded',
    'not in the snapshot',
    'outside the scope',
    'does not contain',
    'not available in the',
    'cannot answer',
    'has not played in this match',
  ];
  return patterns.some((p) => lower.includes(p));
}
