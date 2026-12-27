import { useCallback, useEffect, useRef, useState } from 'react';
import { MessageSquare, Sparkles, Target } from 'lucide-react';
import { api } from './api/client';
import { AppShell, type MomentCallout, type NavTab, type StadiumSurge } from './components/AppShell';
import { AskAiView } from './components/AskAiView';
import { AuthModal } from './components/AuthModal';
import { ChatView } from './components/ChatView';
import { LiveFeedView } from './components/LiveFeedView';
import { MiniScoreTicker } from './components/MiniScoreTicker';
import { PredictView } from './components/PredictView';
import { ProfileModal } from './components/ProfileModal';
import { ScoreboardCard } from './components/ScoreboardCard';
import { ScorecardModal } from './components/ScorecardModal';
import { useMatchSocket } from './hooks/useMatchSocket';
import { useAuth } from './store/AuthContext';
import type { Ball, CommentaryLang, Prediction, PredictionBucket } from './types/contract';
import { getBattingTeam } from './utils/cricket';
import { playBatCrack, playWicketChime } from './utils/sound';

type RightPanelTab = 'predict' | 'chat' | 'ask';

const WICKET_ALERTS_KEY = 'krikbuzz.wicketAlerts';
const LANG_STORAGE_KEY = 'krikbuzz.commentaryLang';
const LIVE_AUDIO_KEY = 'krikbuzz.liveAudio';

function readStoredWicketAlerts(): boolean {
  try {
    const raw = window.localStorage.getItem(WICKET_ALERTS_KEY);
    return raw === null ? true : raw === 'true';
  } catch {
    return true;
  }
}

function readStoredLang(): CommentaryLang {
  try {
    return window.localStorage.getItem(LANG_STORAGE_KEY) === 'hinglish' ? 'hinglish' : 'en';
  } catch {
    return 'en';
  }
}

function readStoredLiveAudio(): boolean {
  try {
    return window.localStorage.getItem(LIVE_AUDIO_KEY) === 'true';
  } catch {
    return false;
  }
}

export function App() {
  const { user } = useAuth();
  const {
    match,
    scorecard,
    balls,
    gameEpoch,
    chatMessages,
    leaderboard,
    leaderboardVersion,
    latestLiveBall,
    latestLiveWicket,
    reactionEvents,
    connectionStatus,
    initialLoading,
    error,
    appendChatMessage,
  } = useMatchSocket('demo');

  const [activeTab, setActiveTab] = useState<NavTab>('live');
  const [desktopRightTab, setDesktopRightTab] = useState<RightPanelTab>('predict');
  const [scorecardOpen, setScorecardOpen] = useState(false);
  const [authOpen, setAuthOpen] = useState(false);
  const [profileOpen, setProfileOpen] = useState(false);

  const [predictionsByKey, setPredictionsByKey] = useState<Map<string, Prediction>>(() => new Map());
  const [myPredictions, setMyPredictions] = useState<Prediction[]>([]);

  const [wicketAlertsEnabled, setWicketAlertsEnabled] = useState<boolean>(readStoredWicketAlerts);
  const [wicketToast, setWicketToast] = useState<Ball | null>(null);

  const [lang, setLang] = useState<CommentaryLang>(readStoredLang);
  const [liveAudioEnabled, setLiveAudioEnabled] = useState<boolean>(readStoredLiveAudio);
  const [playingSeq, setPlayingSeq] = useState<number | null>(null);
  const [loadingAudioSeq, setLoadingAudioSeq] = useState<number | null>(null);

  const [stadiumSurge, setStadiumSurge] = useState<StadiumSurge>(null);
  const [momentCallout, setMomentCallout] = useState<MomentCallout | null>(null);

  const audioRef = useRef<HTMLAudioElement | null>(null);
  const audioObjectUrlRef = useRef<string | null>(null);
  const audioAbortRef = useRef<AbortController | null>(null);
  const audioBusyRef = useRef<boolean>(false);
  const lastCelebratedSeqRef = useRef<number>(0);
  const lastAutoPlayedSeqRef = useRef<number>(0);
  const pendingLiveSeqRef = useRef<number | null>(null);

  const stopAudio = useCallback(() => {
    if (audioAbortRef.current) {
      audioAbortRef.current.abort();
      audioAbortRef.current = null;
    }
    if (audioRef.current) {
      const active = audioRef.current;
      active.onended = null;
      active.onerror = null;
      active.pause();
      active.src = '';
      audioRef.current = null;
    }
    if (audioObjectUrlRef.current) {
      URL.revokeObjectURL(audioObjectUrlRef.current);
      audioObjectUrlRef.current = null;
    }
    audioBusyRef.current = false;
    setPlayingSeq(null);
    setLoadingAudioSeq(null);
  }, []);

  useEffect(() => {
    return () => {
      stopAudio();
    };
  }, [stopAudio]);

  const handleLangChange = useCallback((nextLang: CommentaryLang) => {
    setLang(nextLang);
    try {
      window.localStorage.setItem(LANG_STORAGE_KEY, nextLang);
    } catch {
      // ignore storage errors
    }
  }, []);

  const handleToggleLiveAudio = useCallback(
    (enabled: boolean) => {
      setLiveAudioEnabled(enabled);
      try {
        window.localStorage.setItem(LIVE_AUDIO_KEY, String(enabled));
      } catch {
        // ignore storage errors
      }
      if (!enabled) {
        stopAudio();
      }
    },
    [stopAudio],
  );

  const triggerSfxFallback = useCallback((ball: Ball) => {
    if (ball.isWicket) playWicketChime();
    else if (ball.runsBat === 6) playBatCrack(true);
    else if (ball.runsBat === 4) playBatCrack(false);
  }, []);

  /**
   * Speak-When-Idle + Big-Moment Interrupt audio scheduler:
   * - Manual click: always interrupts active fetch/clip and plays immediately.
   * - Big moment (4 / 6 / W / 50 / 100): aborts in-flight routine fetch, stops active clip, plays immediately.
   * - Routine ball: plays immediately if idle; cleanly skips if busy (zero queue lag).
   */
  const playBallAudio = useCallback(
    async (
      ball: Ball,
      opts: { isBigMoment: boolean; isManual: boolean; allowSfxFallback: boolean },
    ) => {
      if (!match) return;
      if (opts.isManual && playingSeq === ball.seq) {
        stopAudio();
        return;
      }

      if (!opts.isManual && !opts.isBigMoment && audioBusyRef.current) {
        return;
      }

      stopAudio();
      const controller = new AbortController();
      audioAbortRef.current = controller;
      audioBusyRef.current = true;
      setLoadingAudioSeq(ball.seq);

      try {
        const url = api.getBallAudioUrl(match.id, ball.seq, lang);
        const res = await fetch(url, { signal: controller.signal });
        if (controller.signal.aborted) return;

        if (res.status === 204 || !res.ok) {
          audioAbortRef.current = null;
          audioBusyRef.current = false;
          setLoadingAudioSeq(null);
          if (opts.allowSfxFallback) {
            triggerSfxFallback(ball);
          }
          return;
        }

        const blob = await res.blob();
        if (controller.signal.aborted) return;

        if (blob.size === 0) {
          audioAbortRef.current = null;
          audioBusyRef.current = false;
          setLoadingAudioSeq(null);
          return;
        }

        const objUrl = URL.createObjectURL(blob);
        audioObjectUrlRef.current = objUrl;
        const audio = new Audio(objUrl);
        audioRef.current = audio;

        const finishIfCurrent = () => {
          if (audioRef.current === audio) {
            stopAudio();
          }
        };
        audio.onended = finishIfCurrent;
        audio.onerror = finishIfCurrent;

        audioAbortRef.current = null;
        setLoadingAudioSeq(null);
        setPlayingSeq(ball.seq);

        await audio.play().catch(() => {
          if (audioRef.current === audio) {
            stopAudio();
            if (opts.allowSfxFallback) {
              triggerSfxFallback(ball);
            }
          }
        });
      } catch {
        if (controller.signal.aborted) return;
        audioAbortRef.current = null;
        audioBusyRef.current = false;
        setLoadingAudioSeq(null);
        if (opts.allowSfxFallback) {
          triggerSfxFallback(ball);
        }
      }
    },
    [match, lang, playingSeq, stopAudio, triggerSfxFallback],
  );

  // Helper computing whether a ball crossed a 50/100 milestone or is a boundary/wicket
  const isBigMomentBall = useCallback(
    (ball: Ball): { isBig: boolean; hitFifty: boolean; hitCentury: boolean } => {
      let batterRunsAfter = 0;
      for (const b of balls) {
        if (b.innings === ball.innings && b.seq <= ball.seq && b.batsman === ball.batsman) {
          batterRunsAfter += b.runsBat;
        }
      }
      const batterRunsBefore = batterRunsAfter - ball.runsBat;
      const hitCentury = batterRunsBefore < 100 && batterRunsAfter >= 100;
      const hitFifty = batterRunsBefore < 50 && batterRunsAfter >= 50;
      const isBig = ball.isWicket || ball.runsBat === 6 || ball.runsBat === 4 || hitFifty || hitCentury;
      return { isBig, hitFifty, hitCentury };
    },
    [balls],
  );

  // Reactive Stadium Orbs & Broadcast Callouts (fire immediately on live incoming ball)
  useEffect(() => {
    if (!latestLiveBall || latestLiveBall.seq <= lastCelebratedSeqRef.current) return;
    lastCelebratedSeqRef.current = latestLiveBall.seq;
    if (latestLiveBall.seq > lastAutoPlayedSeqRef.current) {
      pendingLiveSeqRef.current = latestLiveBall.seq;
    }

    const { hitFifty, hitCentury } = isBigMomentBall(latestLiveBall);
    let surge: StadiumSurge = null;
    let callout: MomentCallout | null = null;

    if (latestLiveBall.isWicket) {
      surge = 'wicket';
      callout = {
        key: latestLiveBall.seq,
        kind: 'wicket',
        text: `WICKET! • ${latestLiveBall.batsman}`,
      };
    } else if (hitCentury) {
      surge = 'milestone';
      callout = {
        key: latestLiveBall.seq,
        kind: 'milestone',
        text: `CENTURY! • ${latestLiveBall.batsman}`,
      };
    } else if (hitFifty) {
      surge = 'milestone';
      callout = {
        key: latestLiveBall.seq,
        kind: 'milestone',
        text: `HALF-CENTURY! • ${latestLiveBall.batsman}`,
      };
    } else if (latestLiveBall.runsBat === 6) {
      surge = 'six';
      callout = {
        key: latestLiveBall.seq,
        kind: 'six',
        text: `MASSIVE SIX! • ${latestLiveBall.batsman}`,
      };
    }

    let surgeTimer: number | null = null;
    if (surge && callout) {
      setStadiumSurge(surge);
      setMomentCallout(callout);
      const duration = surge === 'wicket' ? 2500 : 2300;
      surgeTimer = window.setTimeout(() => {
        setStadiumSurge(null);
        setMomentCallout((prev) => (prev?.key === latestLiveBall.seq ? null : prev));
      }, duration);
    }

    return () => {
      if (surgeTimer !== null) window.clearTimeout(surgeTimer);
    };
  }, [latestLiveBall, isBigMomentBall]);

  // Continuous T20 Audio Scheduler: trigger auto-play as soon as the pending LIVE ball gets commentary
  useEffect(() => {
    if (!liveAudioEnabled) return;
    const pendingSeq = pendingLiveSeqRef.current;
    if (pendingSeq === null || pendingSeq <= lastAutoPlayedSeqRef.current) return;

    const targetBall = balls.find((b) => b.seq === pendingSeq);
    if (!targetBall) return;

    const activeText =
      lang === 'hinglish' && targetBall.commentaryHinglish
        ? targetBall.commentaryHinglish
        : targetBall.commentary;

    if (!activeText || activeText.trim().length === 0) return;

    lastAutoPlayedSeqRef.current = targetBall.seq;
    pendingLiveSeqRef.current = null;

    const { isBig } = isBigMomentBall(targetBall);
    void playBallAudio(targetBall, {
      isBigMoment: isBig,
      isManual: false,
      allowSfxFallback: isBig,
    });
  }, [balls, lang, liveAudioEnabled, isBigMomentBall, playBallAudio]);

  const handleToggleWicketAlerts = useCallback((enabled: boolean) => {
    setWicketAlertsEnabled(enabled);
    try {
      window.localStorage.setItem(WICKET_ALERTS_KEY, String(enabled));
    } catch {
      // ignore storage errors
    }
    if (
      enabled &&
      typeof Notification !== 'undefined' &&
      Notification.permission === 'default'
    ) {
      void Notification.requestPermission().catch(() => undefined);
    }
    if (!enabled) setWicketToast(null);
  }, []);

  // Show sleek crimson Liquid Glass toast banner (and native alert when tab is hidden) on live wickets
  useEffect(() => {
    if (!latestLiveWicket || !wicketAlertsEnabled) return;
    setWicketToast(latestLiveWicket);

    if (
      match &&
      typeof Notification !== 'undefined' &&
      Notification.permission === 'granted' &&
      document.hidden === true
    ) {
      try {
        const battingTeam = scorecard
          ? getBattingTeam(match.teamA, match.teamB, scorecard.innings)
          : match.teamA;
        const dismissal = latestLiveWicket.wicketType
          ? latestLiveWicket.wicketType.replace(/_/g, ' ').toLowerCase()
          : 'out';
        new Notification('WICKET! • Krikbuzz Live', {
          body: `${latestLiveWicket.batsman} out (${dismissal}) • ${battingTeam} ${scorecard?.runs ?? 0}/${scorecard?.wickets ?? 0} (${scorecard?.overs ?? '0.0'} ov)`,
          icon: '/icon.svg',
        });
      } catch {
        // ignore notification errors in restricted contexts
      }
    }

    const timer = window.setTimeout(() => {
      setWicketToast((prev) => (prev?.seq === latestLiveWicket.seq ? null : prev));
    }, 5500);
    return () => window.clearTimeout(timer);
  }, [latestLiveWicket, wicketAlertsEnabled, match, scorecard]);

  // Clear active game prediction locks when demo loops to a new game
  useEffect(() => {
    setPredictionsByKey(new Map());
    setMyPredictions([]);
  }, [gameEpoch]);

  // Hydrate logged-in user's real predictions & points on login, game loop, or leaderboard settlement
  useEffect(() => {
    if (!match?.id || !user) {
      setMyPredictions([]);
      setPredictionsByKey(new Map());
      return;
    }

    let cancelled = false;
    api
      .myPredictions(match.id)
      .then((list) => {
        if (cancelled) return;
        setMyPredictions(list);
        setPredictionsByKey((prev) => {
          const next = new Map(prev);
          for (const p of list) {
            if (p.status === 'PENDING') {
              next.set(`${gameEpoch}:${p.innings}:${p.over}`, p);
            } else {
              const key = `${gameEpoch}:${p.innings}:${p.over}`;
              const existing = next.get(key);
              if (existing && existing.id === p.id) {
                next.set(key, p);
              }
            }
          }
          return next;
        });
      })
      .catch(() => {
        // non-fatal background sync
      });

    return () => {
      cancelled = true;
    };
  }, [match?.id, user?.id, gameEpoch, leaderboardVersion]);

  const handleSubmitPrediction = useCallback(
    async (innings: number, over: number, bucket: PredictionBucket) => {
      if (!match) return;
      const created = await api.submitPrediction(match.id, { innings, over, bucket });
      const key = `${gameEpoch}:${created.innings}:${created.over}`;
      setPredictionsByKey((prev) => {
        const next = new Map(prev);
        next.set(key, created);
        return next;
      });
      setMyPredictions((prev) => [created, ...prev.filter((p) => p.id !== created.id)]);
    },
    [match, gameEpoch],
  );

  const handleTabChange = (tab: NavTab) => {
    setActiveTab(tab);
    if (tab !== 'live') {
      setDesktopRightTab(tab);
    }
  };

  const handleAvatarClick = () => {
    if (user) {
      setProfileOpen(true);
    } else {
      setAuthOpen(true);
    }
  };

  const renderRightPanelContent = (tab: RightPanelTab, desktopPanel: boolean) => {
    if (!match || !scorecard) return null;
    if (tab === 'predict') {
      return (
        <PredictView
          match={match}
          scorecard={scorecard}
          balls={balls}
          gameEpoch={gameEpoch}
          user={user}
          predictionsByKey={predictionsByKey}
          leaderboard={leaderboard}
          onSubmitPrediction={handleSubmitPrediction}
          onRequireAuth={() => setAuthOpen(true)}
        />
      );
    }
    if (tab === 'chat') {
      return (
        <ChatView
          matchId={match.id}
          gameEpoch={gameEpoch}
          messages={chatMessages}
          connectionStatus={connectionStatus}
          user={user}
          onMessageSent={appendChatMessage}
          onRequireAuth={() => setAuthOpen(true)}
          desktopPanel={desktopPanel}
        />
      );
    }
    return <AskAiView matchId={match.id} desktopPanel={desktopPanel} />;
  };

  const rightTabs: Array<{ id: RightPanelTab; label: string; icon: typeof Target }> = [
    { id: 'predict', label: 'Predict', icon: Target },
    { id: 'chat', label: 'Fan Chat', icon: MessageSquare },
    { id: 'ask', label: 'Ask AI', icon: Sparkles },
  ];

  return (
    <>
      <AppShell
        activeTab={activeTab}
        onTabChange={handleTabChange}
        connectionStatus={connectionStatus}
        user={user}
        onAvatarClick={handleAvatarClick}
        wicketAlertsEnabled={wicketAlertsEnabled}
        onToggleWicketAlerts={handleToggleWicketAlerts}
        wicketToast={wicketToast}
        onDismissWicketToast={() => setWicketToast(null)}
        stadiumSurge={stadiumSurge}
        momentCallout={momentCallout}
      >
        {initialLoading ? (
          <div className="space-y-4">
            <div className="liquid-glass-hero h-[210px] p-4 flex flex-col justify-between">
              <div className="h-5 w-32 rounded-md bg-white/10 animate-pulse" />
              <div className="h-12 w-40 rounded-lg bg-white/10 animate-pulse" />
              <div className="h-8 w-full rounded-xl bg-white/5 animate-pulse" />
            </div>
            <div className="liquid-glass-bar h-24 animate-pulse" />
            <div className="liquid-glass-bar h-24 animate-pulse" />
          </div>
        ) : error && !match ? (
          <section className="liquid-glass-wicket p-5 text-center space-y-2 max-w-md mx-auto">
            <h1 className="font-display text-[22px] font-bold uppercase text-wicket-crimson-light">
              Connection Unavailable
            </h1>
            <p className="text-[13px] text-on-surface/85">{error}</p>
            <p className="text-[12px] text-on-surface-variant">
              Retrying automatically over WebSocket…
            </p>
          </section>
        ) : match && scorecard ? (
          <>
            {/* Mobile / Tablet single-column view (< 1024px) */}
            <div className="lg:hidden space-y-3.5">
              {activeTab === 'live' ? (
                <>
                  <ScoreboardCard
                    match={match}
                    scorecard={scorecard}
                    balls={balls}
                    reactionEvents={reactionEvents}
                    isAdmin={user?.role === 'admin'}
                    onOpenScorecard={() => setScorecardOpen(true)}
                  />
                  <LiveFeedView
                    match={match}
                    scorecard={scorecard}
                    balls={balls}
                    gameEpoch={gameEpoch}
                    predictionsByKey={predictionsByKey}
                    onSubmitPrediction={handleSubmitPrediction}
                    isAuthenticated={user !== null}
                    onRequireAuth={() => setAuthOpen(true)}
                    lang={lang}
                    onLangChange={handleLangChange}
                    liveAudioEnabled={liveAudioEnabled}
                    onToggleLiveAudio={handleToggleLiveAudio}
                    playingSeq={playingSeq}
                    loadingAudioSeq={loadingAudioSeq}
                    onPlayBallAudio={(b) =>
                      void playBallAudio(b, { isBigMoment: false, isManual: true, allowSfxFallback: false })
                    }
                  />
                </>
              ) : (
                <>
                  <MiniScoreTicker
                    match={match}
                    scorecard={scorecard}
                    connectionStatus={connectionStatus}
                    onOpenScorecard={() => setScorecardOpen(true)}
                  />
                  {renderRightPanelContent(activeTab, false)}
                </>
              )}
            </div>

            {/* Desktop 2-column broadcast workspace (>= 1024px) */}
            <div className="hidden lg:grid lg:grid-cols-12 lg:gap-6 lg:items-start">
              {/* Left column (~58%): Scoreboard + Live Feed always visible */}
              <div className="lg:col-span-7 space-y-4 min-w-0">
                <ScoreboardCard
                  match={match}
                  scorecard={scorecard}
                  balls={balls}
                  reactionEvents={reactionEvents}
                  isAdmin={user?.role === 'admin'}
                  onOpenScorecard={() => setScorecardOpen(true)}
                />
                <LiveFeedView
                  match={match}
                  scorecard={scorecard}
                  balls={balls}
                  gameEpoch={gameEpoch}
                  predictionsByKey={predictionsByKey}
                  onSubmitPrediction={handleSubmitPrediction}
                  isAuthenticated={user !== null}
                  onRequireAuth={() => setAuthOpen(true)}
                  lang={lang}
                  onLangChange={handleLangChange}
                  liveAudioEnabled={liveAudioEnabled}
                  onToggleLiveAudio={handleToggleLiveAudio}
                  playingSeq={playingSeq}
                  loadingAudioSeq={loadingAudioSeq}
                  onPlayBallAudio={(b) =>
                    void playBallAudio(b, { isBigMoment: false, isManual: true, allowSfxFallback: false })
                  }
                />
              </div>

              {/* Right column (~42%): Sticky segmented Predict | Fan Chat | Ask AI panel */}
              <aside
                aria-label="Interactive match panel"
                className="lg:col-span-5 lg:sticky lg:top-[72px] lg:h-[calc(100vh-96px)] flex flex-col gap-3 min-w-0"
              >
                <div
                  role="tablist"
                  aria-label="Match companion tabs"
                  className="liquid-glass-pill p-1 rounded-full grid grid-cols-3 gap-1 shrink-0"
                >
                  {rightTabs.map(({ id, label, icon: Icon }) => {
                    const active = desktopRightTab === id;
                    return (
                      <button
                        key={id}
                        type="button"
                        role="tab"
                        aria-selected={active}
                        onClick={() => {
                          setDesktopRightTab(id);
                          setActiveTab(id);
                        }}
                        className={`min-h-[40px] rounded-full inline-flex items-center justify-center gap-1.5 text-[13px] font-semibold whitespace-nowrap transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                          active
                            ? 'glass-lens-active text-on-surface'
                            : 'text-on-surface-variant hover:text-on-surface'
                        }`}
                      >
                        <Icon className={`w-4 h-4 ${active ? 'text-primary' : ''}`} strokeWidth={2} />
                        {label}
                      </button>
                    );
                  })}
                </div>

                <div
                  role="tabpanel"
                  className={
                    desktopRightTab === 'predict'
                      ? 'flex-1 min-h-0 overflow-y-auto pr-0.5 space-y-3'
                      : 'flex-1 min-h-0'
                  }
                >
                  {renderRightPanelContent(desktopRightTab, true)}
                </div>
              </aside>
            </div>
          </>
        ) : null}
      </AppShell>

      {match && (
        <ScorecardModal
          matchId={match.id}
          open={scorecardOpen}
          onClose={() => setScorecardOpen(false)}
        />
      )}

      <AuthModal open={authOpen} onClose={() => setAuthOpen(false)} />
      <ProfileModal
        open={profileOpen}
        onClose={() => setProfileOpen(false)}
        leaderboard={leaderboard}
        predictions={myPredictions}
        wicketAlertsEnabled={wicketAlertsEnabled}
        onToggleWicketAlerts={handleToggleWicketAlerts}
      />
    </>
  );
}

export default App;
