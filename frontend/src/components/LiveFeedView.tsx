import { Fragment, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Check,
  ChevronDown,
  ChevronUp,
  Loader2,
  Lock,
  Play,
  RefreshCw,
  Sparkles,
  Square,
  Target,
  Volume2,
  VolumeX,
} from 'lucide-react';
import { ApiClientError, api } from '../api/client';
import type {
  Ball,
  CommentaryLang,
  CompactScorecard,
  MatchSummary,
  MatchSummaryResponse,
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
  lang: CommentaryLang;
  onLangChange: (lang: CommentaryLang) => void;
  liveAudioEnabled: boolean;
  onToggleLiveAudio: (enabled: boolean) => void;
  playingSeq: number | null;
  loadingAudioSeq: number | null;
  onPlayBallAudio: (ball: Ball) => void;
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
  lang,
  onLangChange,
  liveAudioEnabled,
  onToggleLiveAudio,
  playingSeq,
  loadingAudioSeq,
  onPlayBallAudio,
}: LiveFeedViewProps) {
  const [submitting, setSubmitting] = useState<PredictionBucket | null>(null);
  const [predFeedback, setPredFeedback] = useState<{ kind: 'ok' | 'err'; text: string } | null>(null);

  // Grounded AI Innings Highlights state
  const [summary, setSummary] = useState<MatchSummaryResponse | null>(null);
  const [summaryLoading, setSummaryLoading] = useState<boolean>(true);
  const [summaryRefreshing, setSummaryRefreshing] = useState<boolean>(false);
  const [summaryError, setSummaryError] = useState<string | null>(null);
  const [highlightsOpen, setHighlightsOpen] = useState<boolean>(true);
  const summaryInFlightRef = useRef<boolean>(false);

  const completedOvers = Math.floor(scorecard.legalBalls / 6);

  const fetchSummary = useCallback(
    async (manual = false) => {
      if (summaryInFlightRef.current) return;
      summaryInFlightRef.current = true;
      if (manual) {
        setSummaryRefreshing(true);
      } else {
        setSummaryLoading((prev) => (summary === null ? true : prev));
      }
      setSummaryError(null);
      try {
        const res = await api.getMatchSummary(match.id, lang);
        setSummary(res);
      } catch (err) {
        setSummaryError(err instanceof Error ? err.message : 'Unable to load highlights.');
      } finally {
        summaryInFlightRef.current = false;
        setSummaryLoading(false);
        setSummaryRefreshing(false);
      }
    },
    [match.id, lang, summary],
  );

  // Auto-fetch on load and refresh whenever innings, completed overs, gameEpoch, or language changes
  useEffect(() => {
    let cancelled = false;
    setSummaryLoading((prev) => prev && summary === null);
    setSummaryError(null);
    api
      .getMatchSummary(match.id, lang)
      .then((res) => {
        if (!cancelled) {
          setSummary(res);
          setSummaryLoading(false);
        }
      })
      .catch((err) => {
        if (!cancelled) {
          setSummaryError(err instanceof Error ? err.message : 'Unable to load highlights.');
          setSummaryLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [match.id, scorecard.innings, completedOvers, gameEpoch, lang]);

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
      {/* Grounded AI Innings Highlights (collapsible, zero fake metrics) */}
      <section
        aria-label="Innings highlights"
        className="liquid-glass-highlight overflow-hidden"
      >
        <div className="px-3.5 py-2.5 flex items-center justify-between gap-2">
          <button
            type="button"
            onClick={() => setHighlightsOpen((o) => !o)}
            aria-expanded={highlightsOpen}
            className="flex items-center gap-2 min-w-0 text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary rounded"
          >
            <Sparkles className="w-4 h-4 text-primary shrink-0" strokeWidth={2} />
            <span className="text-[13px] font-semibold text-on-surface whitespace-nowrap">
              Innings Highlights
            </span>
            <span className="liquid-glass-pill rounded-full px-2 py-0.5 text-[10px] font-semibold text-on-surface-variant tabular-nums whitespace-nowrap shrink-0">
              Inn {scorecard.innings} • {completedOvers} ov
            </span>
          </button>

          <div className="flex items-center gap-1 shrink-0">
            <button
              type="button"
              onClick={() => void fetchSummary(true)}
              disabled={summaryRefreshing}
              aria-label="Refresh highlights"
              className="liquid-glass-pill w-7 h-7 rounded-full inline-flex items-center justify-center text-on-surface-variant hover:text-on-surface hover:bg-white/10 disabled:opacity-50 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${summaryRefreshing ? 'animate-spin' : ''}`} />
            </button>
            <button
              type="button"
              onClick={() => setHighlightsOpen((o) => !o)}
              aria-label={highlightsOpen ? 'Collapse highlights' : 'Expand highlights'}
              className="liquid-glass-pill w-7 h-7 rounded-full inline-flex items-center justify-center text-on-surface-variant hover:text-on-surface hover:bg-white/10 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
            >
              {highlightsOpen ? (
                <ChevronUp className="w-3.5 h-3.5" />
              ) : (
                <ChevronDown className="w-3.5 h-3.5" />
              )}
            </button>
          </div>
        </div>

        {highlightsOpen && (
          <div className="px-3.5 pb-3 pt-0.5 min-h-[76px]">
            {summaryLoading && !summary ? (
              <div className="space-y-2 py-0.5" aria-busy="true" aria-label="Loading innings highlights">
                <div className="h-3.5 w-[92%] rounded commentary-shimmer animate-shimmer" />
                <div className="h-3.5 w-[78%] rounded commentary-shimmer animate-shimmer" />
                <div className="h-3.5 w-[85%] rounded commentary-shimmer animate-shimmer" />
              </div>
            ) : summaryError && !summary ? (
              <p className="text-[12px] text-wicket-crimson-light py-1">{summaryError}</p>
            ) : summary && summary.bullets.length > 0 ? (
              <ul className="space-y-1.5">
                {summary.bullets.map((bullet, i) => (
                  <li
                    key={`${lang}-${summary.generatedAtSeq}-${i}`}
                    className="flex items-start gap-2 text-[12px] leading-[17px] text-on-surface/90 tabular-nums"
                  >
                    <span
                      className="mt-[6px] w-1.5 h-1.5 rounded-full bg-primary/90 shrink-0"
                      aria-hidden="true"
                    />
                    <span>{bullet}</span>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="text-[12px] text-on-surface-variant py-1">
                Highlights will appear once play starts.
              </p>
            )}
          </div>
        )}
      </section>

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

      {/* Ball-by-ball commentary feed with EN | Hinglish toggle & Live Audio toggle */}
      <section aria-label="Ball by ball commentary" className="space-y-2.5">
        <div className="flex items-center justify-between gap-2 px-0.5 flex-wrap">
          <div className="flex items-center gap-2 min-w-0">
            <h2 className="text-[12px] font-semibold uppercase tracking-wider text-on-surface-variant whitespace-nowrap">
              Commentary
            </h2>
            <span className="text-[11px] text-on-surface-variant tabular-nums whitespace-nowrap">
              {balls.length} {balls.length === 1 ? 'ball' : 'balls'}
            </span>
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            {/* EN | Hinglish segmented pill */}
            <div
              role="group"
              aria-label="Commentary language"
              className="liquid-glass-pill p-0.5 rounded-full inline-flex items-center"
            >
              <button
                type="button"
                aria-pressed={lang === 'en'}
                onClick={() => onLangChange('en')}
                className={`h-7 px-2.5 rounded-full text-[11px] font-semibold whitespace-nowrap transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                  lang === 'en'
                    ? 'glass-lens-active text-on-surface'
                    : 'text-on-surface-variant hover:text-on-surface'
                }`}
              >
                EN
              </button>
              <button
                type="button"
                aria-pressed={lang === 'hinglish'}
                onClick={() => onLangChange('hinglish')}
                className={`h-7 px-2.5 rounded-full text-[11px] font-semibold whitespace-nowrap transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                  lang === 'hinglish'
                    ? 'liquid-glass-pill-active text-on-primary-container'
                    : 'text-on-surface-variant hover:text-on-surface'
                }`}
              >
                Hinglish
              </button>
            </div>

            {/* Muted-by-default Live Audio toggle */}
            <button
              type="button"
              aria-pressed={liveAudioEnabled}
              aria-label={liveAudioEnabled ? 'Mute live broadcast audio' : 'Enable live broadcast audio'}
              onClick={() => onToggleLiveAudio(!liveAudioEnabled)}
              className={`h-8 px-2.5 rounded-full inline-flex items-center gap-1 text-[11px] font-semibold whitespace-nowrap transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                liveAudioEnabled
                  ? 'liquid-glass-pill-active text-on-primary-container'
                  : 'liquid-glass-pill text-on-surface-variant hover:text-on-surface'
              }`}
            >
              {liveAudioEnabled ? (
                <Volume2 className="w-3.5 h-3.5 shrink-0" />
              ) : (
                <VolumeX className="w-3.5 h-3.5 shrink-0" />
              )}
              <span className="hidden min-[380px]:inline">Audio</span>
            </button>
          </div>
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

              const commentaryText =
                lang === 'hinglish' && ball.commentaryHinglish
                  ? ball.commentaryHinglish
                  : ball.commentary;

              const isPlaying = playingSeq === ball.seq;
              const isLoadingAudio = loadingAudioSeq === ball.seq;

              return (
                <Fragment key={ball.seq}>
                  {isOverStartAfterDivider && (
                    <div className="flex items-center gap-3 py-1 px-1" role="separator">
                      <div className="h-px flex-1 bg-slate-900/15 dark:bg-white/10" />
                      <span className="liquid-glass-pill rounded-full px-3 py-0.5 text-[11px] font-semibold uppercase tracking-wider text-on-surface-variant tabular-nums whitespace-nowrap">
                        End of Over {ball.over}
                      </span>
                      <div className="h-px flex-1 bg-slate-900/15 dark:bg-white/10" />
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
                          <div className="flex items-center gap-1.5 shrink-0">
                            {ball.isWicket && (
                              <span className="glass-lens-crimson rounded-full px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider text-wicket-crimson-light whitespace-nowrap">
                                OUT
                              </span>
                            )}
                            {commentaryText && (
                              <button
                                type="button"
                                onClick={() => onPlayBallAudio(ball)}
                                aria-label={
                                  isPlaying
                                    ? `Stop commentary audio for ball ${formatOverLabel(ball)}`
                                    : `Play commentary audio for ball ${formatOverLabel(ball)}`
                                }
                                className={`w-7 h-7 rounded-full inline-flex items-center justify-center transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                                  isPlaying
                                    ? 'liquid-glass-pill-active text-on-primary-container animate-pulse'
                                    : 'liquid-glass-pill text-on-surface-variant hover:text-on-surface hover:bg-white/15'
                                }`}
                              >
                                {isLoadingAudio ? (
                                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                                ) : isPlaying ? (
                                  <Square className="w-2.5 h-2.5 fill-current" />
                                ) : (
                                  <Play className="w-3 h-3 fill-current ml-0.5" />
                                )}
                              </button>
                            )}
                          </div>
                        </div>

                        {commentaryText ? (
                          <p className="text-[13px] leading-[19px] text-on-surface/90">
                            {commentaryText}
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
