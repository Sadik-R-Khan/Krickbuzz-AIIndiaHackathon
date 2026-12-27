import { useEffect } from 'react';
import { Bell, LogOut, Moon, ShieldCheck, Sun, Target, Trophy, User as UserIcon, X } from 'lucide-react';
import { useAuth } from '../store/AuthContext';
import { useTheme } from '../store/ThemeContext';
import type { LeaderboardEntry, Prediction } from '../types/contract';
import { getInitials } from '../utils/cricket';

interface ProfileModalProps {
  open: boolean;
  onClose: () => void;
  leaderboard: LeaderboardEntry[];
  predictions: Prediction[];
  wicketAlertsEnabled: boolean;
  onToggleWicketAlerts: (enabled: boolean) => void;
}

export function ProfileModal({
  open,
  onClose,
  leaderboard,
  predictions,
  wicketAlertsEnabled,
  onToggleWicketAlerts,
}: ProfileModalProps) {
  const { user, logout } = useAuth();
  const { theme, toggleTheme } = useTheme();

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', onKeyDown);
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => {
      window.removeEventListener('keydown', onKeyDown);
      document.body.style.overflow = prevOverflow;
    };
  }, [open, onClose]);

  if (!open || !user) return null;

  const myStanding = leaderboard.find((e) => e.userId === user.id) ?? null;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-sm p-4"
      role="dialog"
      aria-modal="true"
      aria-label="Account profile"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="liquid-glass-modal w-full max-w-[380px] max-h-[86vh] flex flex-col overflow-hidden">
        <div className="p-5 pb-4 flex items-start justify-between border-b border-white/10 shrink-0">
          <div className="flex items-center gap-3 min-w-0">
            <div className="liquid-glass-pill-active w-12 h-12 rounded-full flex items-center justify-center font-display text-[20px] font-bold text-on-primary-container shrink-0">
              {getInitials(user.name)}
            </div>
            <div className="min-w-0">
              <h2 className="text-[16px] font-semibold text-on-surface truncate">{user.name}</h2>
              <p className="text-[12px] text-on-surface-variant truncate">{user.email}</p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close profile"
            className="liquid-glass-pill w-8 h-8 rounded-full inline-flex items-center justify-center text-on-surface hover:bg-white/15 shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="flex-1 overflow-y-auto p-5 space-y-4">
          {/* Role & Live Match Standing */}
          <div className="grid grid-cols-2 gap-2.5">
            <div className="liquid-glass-tile p-3 space-y-1">
              <div className="text-[11px] text-on-surface-variant inline-flex items-center gap-1">
                {user.role === 'admin' ? (
                  <ShieldCheck className="w-3.5 h-3.5 text-primary" />
                ) : (
                  <UserIcon className="w-3.5 h-3.5" />
                )}
                Role
              </div>
              <div>
                <span className="liquid-glass-pill-active rounded-full px-2 py-0.5 text-[11px] font-semibold uppercase tracking-wide text-on-primary-container">
                  {user.role}
                </span>
              </div>
            </div>

            <div className="liquid-glass-tile p-3 space-y-0.5">
              <div className="text-[11px] text-on-surface-variant inline-flex items-center gap-1">
                <Trophy className="w-3.5 h-3.5 text-extra-amber-light" />
                Match Standing
              </div>
              <div className="font-score text-[22px] font-bold text-on-surface tabular-nums leading-tight">
                {myStanding ? `#${myStanding.rank} • ${myStanding.totalPoints} pts` : 'Unranked'}
              </div>
            </div>
          </div>

          {/* Wicket Alerts local toggle */}
          <div className="liquid-glass-tile px-3.5 py-3 flex items-center justify-between gap-3">
            <div className="min-w-0">
              <div className="text-[13px] font-semibold text-on-surface inline-flex items-center gap-1.5">
                <Bell className="w-3.5 h-3.5 text-wicket-crimson-light" />
                Wicket Alerts
              </div>
              <p className="text-[11px] text-on-surface-variant mt-0.5">
                Live banner &amp; browser notification in background tabs on wickets
              </p>
            </div>
            <button
              type="button"
              role="switch"
              aria-checked={wicketAlertsEnabled}
              aria-label="Toggle wicket alerts"
              onClick={() => onToggleWicketAlerts(!wicketAlertsEnabled)}
              className={`relative w-11 h-6 rounded-full transition-colors shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                wicketAlertsEnabled ? 'bg-primary' : 'bg-slate-900/20 dark:bg-white/15'
              }`}
            >
              <span
                className={`block w-5 h-5 rounded-full bg-white shadow transition-transform duration-150 ${
                  wicketAlertsEnabled ? 'translate-x-[22px]' : 'translate-x-[2px]'
                }`}
              />
            </button>
          </div>

          {/* Appearance / Light & Dark Theme toggle */}
          <div className="liquid-glass-tile px-3.5 py-3 flex items-center justify-between gap-3">
            <div className="min-w-0">
              <div className="text-[13px] font-semibold text-on-surface inline-flex items-center gap-1.5">
                {theme === 'dark' ? (
                  <Moon className="w-3.5 h-3.5 text-four-cyan-light" />
                ) : (
                  <Sun className="w-3.5 h-3.5 text-extra-amber-light" />
                )}
                Appearance
              </div>
              <p className="text-[11px] text-on-surface-variant mt-0.5">
                {theme === 'dark' ? 'Stadium Night (Dark)' : 'Daylight Stadium (Light)'}
              </p>
            </div>
            <button
              type="button"
              role="switch"
              aria-checked={theme === 'light'}
              aria-label={theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'}
              onClick={toggleTheme}
              className={`relative w-11 h-6 rounded-full transition-colors shrink-0 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                theme === 'light' ? 'bg-primary' : 'bg-slate-900/20 dark:bg-white/15'
              }`}
            >
              <span
                className={`block w-5 h-5 rounded-full bg-white shadow transition-transform duration-150 ${
                  theme === 'light' ? 'translate-x-[22px]' : 'translate-x-[2px]'
                }`}
              />
            </button>
          </div>

          {/* Prediction History */}
          <div className="space-y-2">
            <div className="flex items-center justify-between">
              <h3 className="text-[12px] font-semibold uppercase tracking-wider text-on-surface-variant inline-flex items-center gap-1.5">
                <Target className="w-3.5 h-3.5 text-primary" />
                Your Predictions
              </h3>
              <span className="text-[11px] text-on-surface-variant tabular-nums">
                {predictions.length}
              </span>
            </div>

            {predictions.length === 0 ? (
              <div className="liquid-glass-tile px-3.5 py-4 text-center text-[12px] text-on-surface-variant">
                No predictions recorded for this match yet.
              </div>
            ) : (
              <ul className="liquid-glass-tile divide-y divide-white/[0.06] overflow-hidden max-h-[190px] overflow-y-auto">
                {predictions.slice(0, 12).map((p) => (
                  <li key={p.id} className="px-3.5 py-2 flex items-center justify-between gap-2 text-[12px]">
                    <div className="min-w-0">
                      <span className="font-semibold text-on-surface tabular-nums">
                        Inn {p.innings} • Over {p.over}
                      </span>
                      <span className="ml-2 text-on-surface-variant tabular-nums">{p.bucket}</span>
                    </div>
                    {p.status === 'SETTLED' ? (
                      <span
                        className={`rounded-full px-2 py-0.5 text-[11px] font-bold tabular-nums whitespace-nowrap ${
                          p.pointsAwarded === 10
                            ? 'liquid-glass-pill-active text-on-primary-container'
                            : p.pointsAwarded === 3
                              ? 'glass-lens-amber text-extra-amber-light'
                              : 'liquid-glass-pill text-on-surface-variant'
                        }`}
                      >
                        +{p.pointsAwarded} pts
                      </span>
                    ) : (
                      <span className="liquid-glass-pill rounded-full px-2 py-0.5 text-[10px] font-semibold uppercase text-on-surface-variant whitespace-nowrap">
                        Pending
                      </span>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>

        <div className="p-4 pt-3 border-t border-white/10 shrink-0">
          <button
            type="button"
            onClick={() => {
              logout();
              onClose();
            }}
            className="liquid-glass-crimson-btn w-full min-h-[44px] inline-flex items-center justify-center gap-2 text-[14px] font-semibold text-wicket-crimson-light hover:brightness-110 transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-wicket-crimson"
          >
            <LogOut className="w-4 h-4" />
            Sign Out
          </button>
        </div>
      </div>
    </div>
  );
}
