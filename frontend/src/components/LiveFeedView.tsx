import { Fragment, useEffect, useMemo, useState } from 'react';
import { Check, Lock, Sparkles, Target } from 'lucide-react';
import { ApiClientError } from '../api/client';
import type {
  Ball,
  CompactScorecard,
  MatchSummary,
  Prediction,
  PredictionBucket,
} from '../types/contract';
import { formatOverLabel } from '../utils/cricket';
import { BallBadge } from './BallBadge';

const BUCKETS: PredictionBucket[] = ['0-5', '6-10', '11+'];

interface LiveFeedViewProps {
  match: MatchSummary;
  scorecard: CompactScorecard;
  balls: Ball[];
  gameEpoch: number;
  predictionsByKey: Map<string, Prediction>;
  onSubmitPrediction: (innings: number, over: number, bucket: PredictionBucket) => Promise<void>;
  isAuthenticated: boolean;
  onRequireAuth: () => void;
}

export function LiveFeedView({
  match,
  scorecard,
  balls,
  gameEpoch,
  predictionsByKey,
  onSubmitPrediction,
  isAuthenticated,
  onRequireAuth,
}: LiveFeedViewProps) {
  const [submitting, setSubmitting] = useState<PredictionBucket | null>(null);
  const [predFeedback, setPredFeedback] = useState<{ kind: 'ok' | 'err'; text: string } | null>(null);

  // Pick the next strictly unlocked 1-indexed over (no ball, legal or illegal, exists in current innings)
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

  const activePredKey =
    nextUnlockedOver !== null ? `${gameEpoch}:${scorecard.innings}:${nextUnlockedOver}` : null;
  const chosenBucket = activePredKey ? predictionsByKey.get(activePredKey)?.bucket ?? null : null;

  // Clear stale feedback banner when the target over rolls forward or game resets
  useEffect(() => {
    setPredFeedback(null);
  }, [activePredKey]);

  const handleQuickPredict = async (bucket: PredictionBucket) => {
    if (nextUnlockedOver === null) return;
    if (!isAuthenticated) {
      onRequireAuth();
      return;
    }
    setPredFeedback(null);
    setSubmitting(bucket);
    try {
      await onSubmitPrediction(scorecard.innings, nextUnlockedOver, bucket);
      setPredFeedback({ kind: 'ok', text: `Locked ${bucket} for Over ${nextUnlockedOver}` });
    } catch (err) {
      if (err instanceof ApiClientError && err.isUnauthorized) {
        onRequireAuth();
        return;
      }
      setPredFeedback({
        kind: 'err',
        text: err instanceof Error ? err.message : 'Prediction failed.',
      });
    } finally {
      setSubmitting(null);
    }
  };

  return (
    <div className="space-y-3">
      {/* Compact single-line quick-predict glass bar */}
      {nextUnlockedOver !== null && (
        <section
          aria-label="Quick over prediction"
          className="liquid-glass-bar px-3.5 py-2.5 space-y-1.5"
        >
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-1.5 min-w-0">
              <Target className="w-4 h-4 text-primary shrink-0" strokeWidth={2} />
              <span className="text-[13px] font-semibold text-on-surface whitespace-nowrap tabular-nums">
                Predict Over {nextUnlockedOver}
              </span>
            </div>

            <div className="flex items-center gap-1.5 shrink-0">
              {BUCKETS.map((bucket) => {
                const isSelected = chosenBucket === bucket;
                const isDisabled = submitting !== null || chosenBucket !== null;
                return (
                  <button
                    key={bucket}
                    type="button"
                    disabled={isDisabled}
                    onClick={() => void handleQuickPredict(bucket)}
                    className={`min-h-[32px] px-2.5 rounded-full text-[12px] font-semibold whitespace-nowrap tabular-nums inline-flex items-center gap-1 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                      isSelected
                        ? 'liquid-glass-pill-active text-on-primary-container'
                        : 'liquid-glass-pill text-on-surface hover:bg-white/15 disabled:opacity-60'
                    }`}
                  >
                    {isSelected && <Check className="w-3 h-3" strokeWidth={2.5} />}
                    {submitting === bucket ? '…' : bucket}
                  </button>
                );
              })}
            </div>
          </div>

          {predFeedback && (
            <div
              role="status"
              aria-live="polite"
              className={`flex items-center gap-1.5 text-[11px] font-medium ${
                predFeedback.kind === 'ok' ? 'text-on-primary-container' : 'text-wicket-crimson-light'
              }`}
            >
              {predFeedback.kind === 'err' && <Lock className="w-3 h-3 shrink-0" />}
              <span>{predFeedback.text}</span>
            </div>
          )}
        </section>
      )}

      {/* Ball-by-ball commentary feed (newest first) */}
      <section aria-label="Ball by ball commentary" className="space-y-2.5">
        <div className="flex items-center justify-between px-1">
          <h2 className="text-[12px] font-semibold uppercase tracking-wider text-on-surface-variant">
            Live Commentary
          </h2>
          <span className="text-[11px] text-on-surface-variant tabular-nums">
            {balls.length} {balls.length === 1 ? 'ball' : 'balls'}
          </span>
        </div>

        {balls.length === 0 ? (
          <div className="liquid-glass-bar p-6 text-center space-y-1.5">
            <p className="text-[14px] font-semibold text-on-surface">Waiting for first delivery…</p>
            <p className="text-[12px] text-on-surface-variant">
              Live balls stream automatically every 3 seconds over WebSocket.
            </p>
          </div>
        ) : (
          <div className="space-y-2.5">
            {balls.map((ball, idx) => {
              const prevBall = idx > 0 ? balls[idx - 1] : null;
              const isOverStartAfterDivider =
                prevBall !== null &&
                prevBall.innings === ball.innings &&
                prevBall.over > ball.over;

              const isHighlight = !ball.isWicket && (ball.runsBat === 4 || ball.runsBat === 6);
              const cardClass = ball.isWicket
                ? 'liquid-glass-wicket'
                : isHighlight
                  ? 'liquid-glass-highlight'
                  : 'liquid-glass-bar';

              return (
                <Fragment key={ball.seq}>
                  {isOverStartAfterDivider && (
                    <div className="flex items-center gap-3 py-1 px-1" role="separator">
                      <div className="h-px flex-1 bg-white/10" />
                      <span className="liquid-glass-pill rounded-full px-3 py-0.5 text-[11px] font-semibold uppercase tracking-wider text-on-surface-variant tabular-nums whitespace-nowrap">
                        End of Over {ball.over}
                      </span>
                      <div className="h-px flex-1 bg-white/10" />
                    </div>
                  )}

                  <article className={`${cardClass} p-3.5 animate-ball-in`}>
                    <div className="flex items-start gap-3">
                      <div className="flex flex-col items-center gap-1 shrink-0 pt-0.5">
                        <BallBadge ball={ball} />
                        <span className="text-[11px] font-medium text-on-surface-variant tabular-nums leading-none">
                          {formatOverLabel(ball)}
                        </span>
                      </div>

                      <div className="flex-1 min-w-0 space-y-1">
                        <div className="flex items-center justify-between gap-2">
                          <p className="text-[13px] font-semibold text-on-surface truncate">
                            {ball.bowler}{' '}
                            <span className="font-normal text-on-surface-variant">to</span>{' '}
                            {ball.batsman}
                          </p>
                          {ball.isWicket && (
                            <span className="glass-lens-crimson rounded-full px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider text-wicket-crimson-light whitespace-nowrap shrink-0">
                              OUT
                            </span>
                          )}
                        </div>

                        {ball.commentary ? (
                          <p className="text-[13px] leading-[19px] text-on-surface/90">
                            {ball.commentary}
                          </p>
                        ) : (
                          <div className="flex items-center gap-1.5 pt-0.5">
                            <Sparkles className="w-3.5 h-3.5 text-on-primary-container animate-pulse shrink-0" />
                            <span className="commentary-shimmer animate-shimmer inline-flex items-center rounded-md px-2 py-0.5 text-[12px] text-on-surface-variant">
                              AI writing…
                            </span>
                          </div>
                        )}
                      </div>
                    </div>
                  </article>
                </Fragment>
              );
            })}
          </div>
        )}
      </section>
    </div>
  );
}
