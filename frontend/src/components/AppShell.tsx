import { useState, type ReactNode } from 'react';
import { Bell, MessageSquare, Moon, Sparkles, Sun, Target, X, Zap } from 'lucide-react';
import type { ConnectionStatus } from '../hooks/useMatchSocket';
import { useTheme } from '../store/ThemeContext';
import type { Ball, User } from '../types/contract';
import { formatOverLabel, getInitials } from '../utils/cricket';

export type NavTab = 'live' | 'predict' | 'chat' | 'ask';
export type StadiumSurge = 'six' | 'wicket' | 'milestone' | null;

export interface MomentCallout {
  key: number;
  kind: 'six' | 'wicket' | 'milestone';
  text: string;
}

interface AppShellProps {
  activeTab: NavTab;
  onTabChange: (tab: NavTab) => void;
  connectionStatus: ConnectionStatus;
  user: User | null;
  onAvatarClick: () => void;
  wicketAlertsEnabled: boolean;
  onToggleWicketAlerts: (enabled: boolean) => void;
  wicketToast: Ball | null;
  onDismissWicketToast: () => void;
  stadiumSurge: StadiumSurge;
  momentCallout: MomentCallout | null;
  children: ReactNode;
}

const NAV_ITEMS: Array<{ id: NavTab; label: string; icon: typeof Zap }> = [
  { id: 'live', label: 'Live', icon: Zap },
  { id: 'predict', label: 'Predict', icon: Target },
  { id: 'chat', label: 'Chat', icon: MessageSquare },
  { id: 'ask', label: 'Ask AI', icon: Sparkles },
];

export function AppShell({
  activeTab,
  onTabChange,
  connectionStatus,
  user,
  onAvatarClick,
  wicketAlertsEnabled,
  onToggleWicketAlerts,
  wicketToast,
  onDismissWicketToast,
  stadiumSurge,
  momentCallout,
  children,
}: AppShellProps) {
  const { theme, toggleTheme } = useTheme();
  const [alertsOpen, setAlertsOpen] = useState(false);

  const statusMeta =
    connectionStatus === 'live'
      ? {
          pillClass: 'liquid-glass-pill-active',
          dotClass: 'bg-primary animate-pulse',
          textClass: 'text-on-primary-container',
          label: 'LIVE',
        }
      : connectionStatus === 'reconnecting'
        ? {
            pillClass: 'glass-lens-amber',
            dotClass: 'bg-extra-amber animate-pulse',
            textClass: 'text-extra-amber-light',
            label: 'Catching up...',
          }
        : {
            pillClass: 'glass-lens-crimson',
            dotClass: 'bg-wicket-crimson',
            textClass: 'text-wicket-crimson-light',
            label: 'Offline',
          };

  return (
    <div className="relative min-h-screen bg-canvas text-on-surface overflow-x-hidden">
      {/* Fixed ambient stadium-light radial orbs (react subtly on SIX / WICKET / milestone) */}
      <div className="pointer-events-none fixed inset-0 z-0 overflow-hidden" aria-hidden="true">
        <div className="stadium-orb-cyan absolute -top-24 -left-20 h-[360px] w-[420px]" />
        <div
          className={`stadium-orb-crimson absolute -top-12 -right-24 h-[320px] w-[360px] ${
            stadiumSurge === 'wicket' ? 'orb-surge-wicket' : ''
          }`}
        />
        <div
          className={`stadium-orb-emerald absolute top-16 left-1/2 -translate-x-1/2 h-[300px] w-[520px] max-w-full ${
            stadiumSurge === 'six'
              ? 'orb-surge-six'
              : stadiumSurge === 'milestone'
                ? 'orb-surge-milestone'
                : ''
          }`}
        />
      </div>

      {/* Centered mobile-first container; expands to wide broadcast layout on desktop */}
      <div className="relative z-10 mx-auto min-h-screen w-full max-w-md lg:max-w-7xl flex flex-col">
        {/* Sticky top header */}
        <header className="liquid-glass-header sticky top-0 z-30 h-14 px-3.5 lg:px-6 flex items-center justify-between gap-1.5">
          <div className="flex items-center gap-1.5 min-w-0">
            <div
              className="liquid-glass-pill w-7 h-7 rounded-lg flex items-center justify-center text-primary shrink-0"
              aria-hidden="true"
            >
              <Zap className="w-4 h-4" strokeWidth={2.2} />
            </div>
            <span className="font-display text-[20px] font-bold leading-none text-on-surface uppercase tracking-wide whitespace-nowrap shrink-0">
              KRIKBUZZ
            </span>
            <span
              className={`${statusMeta.pillClass} inline-flex items-center gap-1 rounded-full ${
                connectionStatus === 'reconnecting' ? 'px-2 py-0.5' : 'px-2.5 py-0.5'
              } whitespace-nowrap min-w-0 shrink`}
            >
              <span className={`w-1.5 h-1.5 rounded-full shrink-0 ${statusMeta.dotClass}`} />
              <span
                className={`font-sans ${
                  connectionStatus === 'reconnecting' ? 'text-[10px]' : 'text-[11px]'
                } font-semibold leading-4 tracking-wide truncate ${statusMeta.textClass}`}
              >
                {statusMeta.label}
              </span>
            </span>
          </div>

          <div className="flex items-center gap-1.5 sm:gap-2 shrink-0">
            <button
              type="button"
              onClick={toggleTheme}
              aria-label={theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'}
              title={theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'}
              className="liquid-glass-pill w-9 h-9 rounded-full inline-flex items-center justify-center text-on-surface hover:bg-white/10 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
            >
              {theme === 'dark' ? (
                <Sun className="w-4 h-4 text-extra-amber-light" strokeWidth={1.9} />
              ) : (
                <Moon className="w-4 h-4 text-four-cyan-light" strokeWidth={1.9} />
              )}
            </button>

            <div className="relative">
              <button
                type="button"
                aria-label="Match alerts"
                aria-expanded={alertsOpen}
                onClick={() => setAlertsOpen((v) => !v)}
                className="relative liquid-glass-pill w-9 h-9 rounded-full inline-flex items-center justify-center text-on-surface hover:bg-white/10 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
              >
                <Bell className="w-4 h-4" strokeWidth={1.8} />
                <span className="absolute top-1.5 right-2 w-1.5 h-1.5 rounded-full bg-primary" />
              </button>

              {alertsOpen && (
                <div className="liquid-glass-popover absolute right-0 top-[46px] w-64 p-3.5 z-40 space-y-2.5">
                  <div className="flex items-center justify-between">
                    <span className="text-label-sm text-on-surface">Wicket Alerts</span>
                    <button
                      type="button"
                      onClick={() => setAlertsOpen(false)}
                      className="text-[11px] text-on-surface-variant hover:text-on-surface focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary rounded"
                    >
                      Close
                    </button>
                  </div>
                  <div className="flex items-center justify-between gap-3">
                    <p className="text-[12px] leading-4 text-on-surface-variant">
                      Live crimson banner and background browser alert when a wicket falls.
                    </p>
                    <button
                      type="button"
                      role="switch"
                      aria-checked={wicketAlertsEnabled}
                      aria-label="Toggle wicket alerts"
                      onClick={() => onToggleWicketAlerts(!wicketAlertsEnabled)}
                      className={`relative w-10 h-5 rounded-full transition-colors shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                        wicketAlertsEnabled ? 'bg-primary' : 'bg-slate-900/20 dark:bg-white/15'
                      }`}
                    >
                      <span
                        className={`block w-4 h-4 rounded-full bg-white shadow transition-transform duration-150 ${
                          wicketAlertsEnabled ? 'translate-x-[22px]' : 'translate-x-[2px]'
                        }`}
                      />
                    </button>
                  </div>
                </div>
              )}
            </div>

            <button
              type="button"
              onClick={onAvatarClick}
              aria-label={user ? `Open profile for ${user.name}` : 'Sign in or register'}
              className={`min-w-[36px] h-9 px-2.5 rounded-full inline-flex items-center justify-center text-[12px] font-semibold transition-colors whitespace-nowrap focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                user
                  ? 'liquid-glass-pill-active text-on-primary-container'
                  : 'liquid-glass-pill text-on-surface hover:bg-white/10'
              }`}
            >
              {user ? getInitials(user.name) : 'Sign In'}
            </button>
          </div>
        </header>

        {/* Broadcast Moment Callout Pill (SIX / WICKET / 50 / 100) */}
        {momentCallout && (
          <div
            key={momentCallout.key}
            role="status"
            aria-live="polite"
            className="animate-callout-pop pointer-events-none fixed top-[64px] left-1/2 z-50 whitespace-nowrap"
          >
            <div
              className={`rounded-full px-4 py-1.5 text-[12px] font-bold uppercase tracking-wider shadow-2xl ${
                momentCallout.kind === 'wicket'
                  ? 'liquid-glass-wicket bg-white/95 dark:bg-[#250a14]/95 text-wicket-crimson-light'
                  : momentCallout.kind === 'six'
                    ? 'glass-lens-violet bg-white/95 dark:bg-[#181030]/95 text-six-violet-light'
                    : 'glass-lens-amber bg-white/95 dark:bg-[#221808]/95 text-extra-amber-light'
              }`}
            >
              {momentCallout.text}
            </div>
          </div>
        )}

        {/* Live Wicket Alert Toast */}
        {wicketToast && !momentCallout && (
          <div
            role="status"
            aria-live="polite"
            className="fixed top-[64px] left-1/2 -translate-x-1/2 z-40 w-[calc(100%-32px)] max-w-md lg:max-w-lg px-0 pointer-events-auto"
          >
            <div className="liquid-glass-wicket bg-white/95 dark:bg-[#1f0a12]/90 px-3.5 py-2.5 flex items-center justify-between gap-3 shadow-2xl">
              <div className="flex items-center gap-2.5 min-w-0">
                <span className="glass-lens-crimson w-7 h-7 rounded-full inline-flex items-center justify-center text-[11px] font-bold text-wicket-crimson-light shrink-0">
                  W
                </span>
                <div className="min-w-0">
                  <div className="text-[12px] font-bold uppercase tracking-wide text-wicket-crimson-light leading-tight">
                    Wicket • {formatOverLabel(wicketToast)}
                  </div>
                  <div className="text-[12px] text-on-surface truncate">
                    {wicketToast.bowler} dismisses {wicketToast.batsman}
                    {wicketToast.wicketType ? ` (${wicketToast.wicketType.replace('_', ' ').toLowerCase()})` : ''}
                  </div>
                </div>
              </div>
              <button
                type="button"
                aria-label="Dismiss wicket alert"
                onClick={onDismissWicketToast}
                className="liquid-glass-pill w-7 h-7 rounded-full inline-flex items-center justify-center text-on-surface-variant hover:text-on-surface shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
              >
                <X className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>
        )}

        {/* Main scrollable content with dock-safe bottom padding on mobile */}
        <main className="flex-1 px-4 lg:px-6 pt-3 lg:pt-4 pb-28 lg:pb-8">{children}</main>

        {/* Detached floating Liquid Glass bottom dock (mobile/tablet only) */}
        <nav
          aria-label="Primary navigation"
          className="liquid-glass-dock lg:hidden fixed bottom-[14px] left-1/2 -translate-x-1/2 z-30 w-[calc(100%-32px)] max-w-[416px] p-1.5 grid grid-cols-4 gap-1"
        >
          {NAV_ITEMS.map(({ id, label, icon: Icon }) => {
            const active = activeTab === id;
            return (
              <button
                key={id}
                type="button"
                aria-current={active ? 'page' : undefined}
                onClick={() => {
                  onTabChange(id);
                  window.scrollTo({ top: 0, behavior: 'instant' as ScrollBehavior });
                }}
                className={`min-h-[44px] rounded-full flex flex-col items-center justify-center gap-0.5 transition-all duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                  active
                    ? 'glass-lens-active text-on-surface'
                    : 'text-on-surface-variant hover:text-on-surface'
                }`}
              >
                <Icon
                  className={`w-5 h-5 ${active ? 'text-primary' : ''}`}
                  strokeWidth={active ? 2.1 : 1.8}
                />
                <span className="text-[11px] font-semibold leading-none whitespace-nowrap">{label}</span>
              </button>
            );
          })}
        </nav>
      </div>
    </div>
  );
}
