import { useMemo, useState } from 'react';
import { Award, Check, Lock, Target, Trophy } from 'lucide-react';
import { ApiClientError } from '../api/client';
import type {
  Ball,
  CompactScorecard,
  LeaderboardEntry,
  MatchSummary,
  Prediction,
  PredictionBucket,
  User,
} from '../types/contract';
import {
  computeLastCompletedOver,
  getInitials,
  scorePredictionPoints,
} from '../utils/cricket';

const BUCKET_OPTIONS: Array<{ value: PredictionBucket; label: string }> = [
  { value: '0-5', label: '0–5 Runs' },
  { value: '6-10', label: '6–10 Runs' },
  { value: '11+', label: '11+ Runs' },
];

interface PredictViewProps {
  match: MatchSummary;
  scorecard: CompactScorecard;
  balls: Ball[];
  gameEpoch: number;
  user: User | null;
  predictionsByKey: Map<string, Prediction>;
  leaderboard: LeaderboardEntry[];
  onSubmitPrediction: (innings: number, over: number, bucket: PredictionBucket) => Promise<void>;
  onRequireAuth: () => void;
}

export function PredictView({
  match,
  scorecard,
  balls,
  gameEpoch,
  user,
  predictionsByKey,
  leaderboard,
  onSubmitPrediction,
  onRequireAuth,
}: PredictViewProps) {
  const [submitting, setSubmitting] = useState<PredictionBucket | null>(null);
  const [feedback, setFeedback] = useState<{ kind: 'ok' | 'warn' | 'err'; text: string } | null>(null);

  const nextUnlockedOver = useMemo(() => {
    const startedOvers = new Set<number>();
    for (const b of balls) {
      if (b.innings === scorecard.innings) {
        startedOvers.add(b.over);
      }
    }
    let candidate = Math.floor(scorecard.legalBalls / 6) + 1;
    while (startedOvers.has(candidate)) {
      candidate += 1;
    }
    return candidate <= match.oversLimit ? candidate : null;
  }, [balls, scorecard.innings, scorecard.legalBalls, match.oversLimit]);

  const activeKey = nextUnlockedOver !== null ? `${gameEpoch}:${scorecard.innings}:${nextUnlockedOver}` : null;
  const activePrediction = activeKey ? predictionsByKey.get(activeKey) ?? null : null;

  const lastCompletedOver = useMemo(
    () => computeLastCompletedOver(balls, scorecard.innings),
    [balls, scorecard.innings],
  );

  const lastOverPrediction = useMemo(() => {
    if (!lastCompletedOver) return null;
    const key = `${gameEpoch}:${lastCompletedOver.innings}:${lastCompletedOver.over}`;
    return predictionsByKey.get(key) ?? null;
  }, [lastCompletedOver, gameEpoch, predictionsByKey]);

  const lastOverPoints = useMemo(() => {
    if (!lastCompletedOver || !lastOverPrediction) return null;
    return lastOverPrediction.status === 'SETTLED'
      ? lastOverPrediction.pointsAwarded
      : scorePredictionPoints(lastOverPrediction.bucket, lastCompletedOver.bucket);
  }, [lastCompletedOver, lastOverPrediction]);

  const handleSelectBucket = async (bucket: PredictionBucket) => {
    if (nextUnlockedOver === null) return;
    if (!user) {
      onRequireAuth();
      return;
    }
    if (activePrediction || submitting !== null) return;

    setFeedback(null);
    setSubmitting(bucket);
    try {
      await onSubmitPrediction(scorecard.innings, nextUnlockedOver, bucket);
      setFeedback({
        kind: 'ok',
        text: `Prediction locked: ${bucket} runs for Over ${nextUnlockedOver}.`,
      });
    } catch (err) {
      if (err instanceof ApiClientError) {
        if (err.isUnauthorized) {
          onRequireAuth();
          return;
        }
        if (err.isConflict) {
          setFeedback({ kind: 'warn', text: err.message });
          return;
        }
      }
      setFeedback({
        kind: 'err',
        text: err instanceof Error ? err.message : 'Unable to save prediction.',
      });
    } finally {
      setSubmitting(null);
    }
  };

  return (
    <div className="space-y-3.5">
      {/* Active Over Prediction Card */}
      <section className="liquid-glass-card p-4 space-y-3.5" aria-label="Over prediction">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2 min-w-0">
            <Target className="w-4 h-4 text-primary shrink-0" strokeWidth={2.1} />
            <h2 className="font-display text-[20px] font-bold uppercase tracking-wide text-on-surface tabular-nums truncate">
              {nextUnlockedOver !== null ? `Predict Over ${nextUnlockedOver}` : 'All Overs Started'}
            </h2>
          </div>

          {nextUnlockedOver !== null && (
            <span
              className={`rounded-full px-2.5 py-0.5 text-[11px] font-semibold uppercase tracking-wide whitespace-nowrap shrink-0 ${
                activePrediction
                  ? 'liquid-glass-pill-active text-on-primary-container'
                  : 'liquid-glass-pill text-on-surface-variant'
              }`}
            >
              {activePrediction ? 'Locked' : 'Open'}
            </span>
          )}
        </div>

        {nextUnlockedOver !== null ? (
          <>
            <div className="grid grid-cols-1 gap-2">
              {BUCKET_OPTIONS.map(({ value, label }) => {
                const isSelected = activePrediction?.bucket === value;
                const isBusy = submitting === value;
                const isLockedOther = activePrediction !== null && !isSelected;

                return (
                  <button
                    key={value}
                    type="button"
                    disabled={submitting !== null || activePrediction !== null}
                    onClick={() => void handleSelectBucket(value)}
                    className={`min-h-[48px] w-full rounded-2xl px-4 flex items-center justify-between gap-3 text-left transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                      isSelected
                        ? 'liquid-glass-pill-active text-on-primary-container'
                        : isLockedOther
                          ? 'liquid-glass-tile text-on-surface-variant/60 cursor-default'
                          : 'liquid-glass-tile text-on-surface hover:bg-white/10 active:scale-[0.99]'
                    }`}
                  >
                    <span className="text-[14px] font-semibold whitespace-nowrap tabular-nums">
                      {label}
                    </span>

                    {isSelected ? (
                      <span className="inline-flex items-center gap-1 text-[12px] font-semibold whitespace-nowrap text-on-primary-container">
                        <Check className="w-4 h-4" strokeWidth={2.5} />
                        Your Prediction
                      </span>
                    ) : isBusy ? (
                      <span className="text-[12px] text-on-surface-variant">Locking…</span>
                    ) : !isLockedOther ? (
                      <span className="text-[11px] font-medium text-on-surface-variant whitespace-nowrap">
                        {user ? 'Select' : 'Sign in'}
                      </span>
                    ) : null}
                  </button>
                );
              })}
            </div>

            {feedback && (
              <div
                role="status"
                aria-live="polite"
                className={`rounded-xl px-3 py-2 text-[12px] font-medium flex items-center gap-2 ${
                  feedback.kind === 'ok'
                    ? 'liquid-glass-pill-active text-on-primary-container'
                    : feedback.kind === 'warn'
                      ? 'glass-lens-amber text-extra-amber-light'
                      : 'liquid-glass-wicket text-wicket-crimson-light'
                }`}
              >
                {feedback.kind === 'warn' && <Lock className="w-3.5 h-3.5 shrink-0" />}
                <span>{feedback.text}</span>
              </div>
            )}

            <p className="text-[11px] text-on-surface-variant text-center tabular-nums">
              +10 Exact • +3 Adjacent • 0 Miss
            </p>
          </>
        ) : (
          <p className="text-[13px] text-on-surface-variant py-2">
            Every over in this innings has started. Predictions reopen when the next innings begins.
          </p>
        )}
      </section>

      {/* Last Completed Over Result Strip */}
      {lastCompletedOver && (
        <section
          aria-label="Last completed over result"
          className="liquid-glass-bar px-4 py-3 flex items-center justify-between gap-3"
        >
          <div className="min-w-0 space-y-0.5">
            <div className="text-[11px] font-semibold uppercase tracking-wider text-on-surface-variant tabular-nums">
              Over {lastCompletedOver.over} Complete
            </div>
            <div className="text-[13px] font-semibold text-on-surface tabular-nums">
              {lastCompletedOver.totalRuns} {lastCompletedOver.totalRuns === 1 ? 'run' : 'runs'}
              {lastCompletedOver.wickets > 0
                ? `, ${lastCompletedOver.wickets} ${lastCompletedOver.wickets === 1 ? 'wicket' : 'wickets'}`
                : ''}{' '}
              <span className="text-on-surface-variant font-normal">
                (Bucket {lastCompletedOver.bucket})
              </span>
            </div>
          </div>

          {lastOverPrediction && lastOverPoints !== null ? (
            <div className="text-right shrink-0 space-y-0.5">
              <div className="text-[11px] text-on-surface-variant tabular-nums whitespace-nowrap">
                Pick: {lastOverPrediction.bucket}
              </div>
              <span
                className={`inline-flex items-center rounded-full px-2.5 py-0.5 text-[11px] font-bold tabular-nums whitespace-nowrap ${
                  lastOverPoints === 10
                    ? 'liquid-glass-pill-active text-on-primary-container'
                    : lastOverPoints === 3
                      ? 'glass-lens-amber text-extra-amber-light'
                      : 'liquid-glass-pill text-on-surface-variant'
                }`}
              >
                +{lastOverPoints} pts
              </span>
            </div>
          ) : (
            <span className="liquid-glass-pill rounded-full px-2.5 py-0.5 text-[11px] font-medium text-on-surface-variant whitespace-nowrap shrink-0">
              No pick
            </span>
          )}
        </section>
      )}

      {/* Live Match Leaderboard */}
      <section className="liquid-glass-card overflow-hidden" aria-label="Match leaderboard">
        <div className="px-4 py-3 border-b border-white/10 flex items-center justify-between gap-2">
          <div className="flex items-center gap-2 min-w-0">
            <Trophy className="w-4 h-4 text-extra-amber-light shrink-0" strokeWidth={2} />
            <h2 className="font-display text-[19px] font-bold uppercase tracking-wide text-on-surface whitespace-nowrap">
              Match Leaderboard
            </h2>
          </div>
          <span className="text-[11px] text-on-surface-variant tabular-nums whitespace-nowrap">
            {leaderboard.length} {leaderboard.length === 1 ? 'fan' : 'fans'}
          </span>
        </div>

        {leaderboard.length === 0 ? (
          <div className="px-4 py-8 text-center space-y-1.5">
            <Award className="w-7 h-7 text-on-surface-variant/60 mx-auto" strokeWidth={1.6} />
            <p className="text-[13px] font-semibold text-on-surface">No settled predictions yet</p>
            <p className="text-[12px] text-on-surface-variant">
              Rankings update live as soon as a predicted over completes.
            </p>
          </div>
        ) : (
          <ul className="divide-y divide-white/[0.06]">
            {leaderboard.map((entry) => {
              const isYou = user !== null && entry.userId === user.id;
              return (
                <li
                  key={entry.userId}
                  className={`px-4 py-2.5 flex items-center justify-between gap-3 ${
                    isYou ? 'bg-primary/[0.14]' : ''
                  }`}
                >
                  <div className="flex items-center gap-2.5 min-w-0">
                    <span
                      className={`w-7 text-[13px] font-bold tabular-nums shrink-0 ${
                        entry.rank === 1
                          ? 'text-extra-amber-light'
                          : entry.rank === 2
                            ? 'text-on-surface'
                            : entry.rank === 3
                              ? 'text-four-cyan-light'
                              : 'text-on-surface-variant'
                      }`}
                    >
                      #{entry.rank}
                    </span>
                    <div
                      className={`w-8 h-8 rounded-full flex items-center justify-center text-[11px] font-bold shrink-0 ${
                        isYou
                          ? 'liquid-glass-pill-active text-on-primary-container'
                          : 'liquid-glass-pill text-on-surface'
                      }`}
                    >
                      {getInitials(entry.name)}
                    </div>
                    <div className="min-w-0 flex items-center gap-1.5">
                      <span className="text-[13px] font-semibold text-on-surface truncate">
                        {entry.name}
                      </span>
                      {isYou && (
                        <span className="liquid-glass-pill-active rounded-full px-1.5 py-0.5 text-[10px] font-bold uppercase tracking-wider text-on-primary-container whitespace-nowrap shrink-0">
                          YOU
                        </span>
                      )}
                    </div>
                  </div>

                  <div className="text-right shrink-0">
                    <span className="font-score text-[22px] font-bold text-on-surface tabular-nums leading-none">
                      {entry.totalPoints}
                    </span>
                    <span className="ml-1 text-[11px] text-on-surface-variant">pts</span>
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </section>
    </div>
  );
}
