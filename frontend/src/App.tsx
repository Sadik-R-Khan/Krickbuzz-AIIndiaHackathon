import { useCallback, useEffect, useState } from 'react';
import { MessageSquare, Sparkles, Target } from 'lucide-react';
import { api } from './api/client';
import { AppShell, type NavTab } from './components/AppShell';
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
import type { Ball, Prediction, PredictionBucket } from './types/contract';

type RightPanelTab = 'predict' | 'chat' | 'ask';

const WICKET_ALERTS_KEY = 'krikbuzz.wicketAlerts';

function readStoredWicketAlerts(): boolean {
  try {
    const raw = window.localStorage.getItem(WICKET_ALERTS_KEY);
    return raw === null ? true : raw === 'true';
  } catch {
    return true;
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
    latestLiveWicket,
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

  const handleToggleWicketAlerts = useCallback((enabled: boolean) => {
    setWicketAlertsEnabled(enabled);
    try {
      window.localStorage.setItem(WICKET_ALERTS_KEY, String(enabled));
    } catch {
      // ignore storage errors
    }
    if (!enabled) setWicketToast(null);
  }, []);

  // Show sleek crimson Liquid Glass toast banner whenever a live wicket ball lands
  useEffect(() => {
    if (!latestLiveWicket || !wicketAlertsEnabled) return;
    setWicketToast(latestLiveWicket);
    const timer = window.setTimeout(() => {
      setWicketToast((prev) => (prev?.seq === latestLiveWicket.seq ? null : prev));
    }, 5500);
    return () => window.clearTimeout(timer);
  }, [latestLiveWicket, wicketAlertsEnabled]);

  // Clear active game prediction locks when demo loops to a new game
  useEffect(() => {
    setPredictionsByKey(new Map());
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
              // Update already-tracked session picks with settled points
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
