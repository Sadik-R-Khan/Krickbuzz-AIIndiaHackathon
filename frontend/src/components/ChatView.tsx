import { useEffect, useRef, useState, type FormEvent } from 'react';
import { ArrowDown, Clock, MessageSquare, Send, ShieldAlert } from 'lucide-react';
import { ApiClientError, api } from '../api/client';
import type { ConnectionStatus } from '../hooks/useMatchSocket';
import type { ChatMessage, User } from '../types/contract';
import { formatChatTime, getInitials } from '../utils/cricket';

const MAX_CHAT_CHARS = 500;

interface ChatViewProps {
  matchId: string;
  messages: ChatMessage[];
  connectionStatus: ConnectionStatus;
  user: User | null;
  onMessageSent: (msg: ChatMessage) => void;
  onRequireAuth: () => void;
  desktopPanel?: boolean;
}

export function ChatView({
  matchId,
  messages,
  connectionStatus,
  user,
  onMessageSent,
  onRequireAuth,
  desktopPanel = false,
}: ChatViewProps) {
  const [text, setText] = useState('');
  const [sending, setSending] = useState(false);
  const [modError, setModError] = useState<string | null>(null);
  const [generalError, setGeneralError] = useState<string | null>(null);
  const [cooldownSec, setCooldownSec] = useState(0);
  const [unseenCount, setUnseenCount] = useState(0);

  const listRef = useRef<HTMLDivElement | null>(null);
  const isNearBottomRef = useRef(true);
  const prevLenRef = useRef(messages.length);

  // Cooldown countdown timer for 429 rate-limit banner
  useEffect(() => {
    if (cooldownSec <= 0) return;
    const id = window.setInterval(() => {
      setCooldownSec((s) => (s <= 1 ? 0 : s - 1));
    }, 1000);
    return () => window.clearInterval(id);
  }, [cooldownSec]);

  // Smart auto-scroll: only scroll when user is near the bottom
  useEffect(() => {
    const added = messages.length - prevLenRef.current;
    prevLenRef.current = messages.length;
    if (added <= 0) return;

    const el = listRef.current;
    if (!el) return;

    if (isNearBottomRef.current) {
      el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' });
      setUnseenCount(0);
    } else {
      setUnseenCount((c) => c + added);
    }
  }, [messages.length]);

  // Initial scroll to bottom on mount
  useEffect(() => {
    const el = listRef.current;
    if (el) {
      el.scrollTop = el.scrollHeight;
    }
  }, []);

  const handleScroll = () => {
    const el = listRef.current;
    if (!el) return;
    const distance = el.scrollHeight - el.scrollTop - el.clientHeight;
    const near = distance < 72;
    isNearBottomRef.current = near;
    if (near && unseenCount > 0) {
      setUnseenCount(0);
    }
  };

  const jumpToBottom = () => {
    const el = listRef.current;
    if (!el) return;
    el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' });
    isNearBottomRef.current = true;
    setUnseenCount(0);
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    if (!user) {
      onRequireAuth();
      return;
    }
    const trimmed = text.trim();
    if (!trimmed || sending || cooldownSec > 0) return;
    if (trimmed.length > MAX_CHAT_CHARS) return;

    setModError(null);
    setGeneralError(null);
    setSending(true);
    try {
      const created = await api.sendChat(matchId, trimmed);
      setText('');
      isNearBottomRef.current = true;
      onMessageSent(created);
    } catch (err) {
      if (err instanceof ApiClientError) {
        if (err.isUnauthorized) {
          onRequireAuth();
          return;
        }
        if (err.isUnprocessable) {
          setModError('Message blocked by AI moderation — keep chat respectful');
          return;
        }
        if (err.isRateLimited) {
          const retryMs =
            typeof err.details?.retryAfterMs === 'number' ? err.details.retryAfterMs : 10_000;
          setCooldownSec(Math.max(1, Math.ceil(retryMs / 1000)));
          return;
        }
      }
      setGeneralError(err instanceof Error ? err.message : 'Unable to send message.');
    } finally {
      setSending(false);
    }
  };

  const statusMeta =
    connectionStatus === 'live'
      ? { label: 'Connected', dot: 'bg-primary animate-pulse', text: 'text-on-primary-container', cls: 'liquid-glass-pill-active' }
      : connectionStatus === 'reconnecting'
        ? { label: 'Reconnecting...', dot: 'bg-extra-amber animate-pulse', text: 'text-extra-amber-light', cls: 'glass-lens-amber' }
        : { label: 'Offline', dot: 'bg-wicket-crimson', text: 'text-wicket-crimson-light', cls: 'glass-lens-crimson' };

  const containerHeight = desktopPanel
    ? 'h-full min-h-[420px]'
    : 'h-[calc(100vh-236px)] min-h-[380px]';

  return (
    <section
      aria-label="Fan chat"
      className={`liquid-glass-card flex flex-col overflow-hidden ${containerHeight}`}
    >
      {/* Header */}
      <div className="px-4 py-3 border-b border-white/10 flex items-center justify-between gap-2 shrink-0">
        <div className="flex items-center gap-2 min-w-0">
          <MessageSquare className="w-4 h-4 text-primary shrink-0" strokeWidth={2} />
          <h2 className="font-display text-[19px] font-bold uppercase tracking-wide text-on-surface whitespace-nowrap">
            Fan Chat
          </h2>
        </div>

        <span
          className={`${statusMeta.cls} inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 whitespace-nowrap shrink-0`}
        >
          <span className={`w-1.5 h-1.5 rounded-full ${statusMeta.dot}`} />
          <span className={`text-[11px] font-semibold ${statusMeta.text}`}>{statusMeta.label}</span>
        </span>
      </div>

      {/* Scrollable Message Stream */}
      <div className="relative flex-1 min-h-0">
        <div
          ref={listRef}
          onScroll={handleScroll}
          className="h-full overflow-y-auto px-3.5 py-3 space-y-2.5"
        >
          {messages.length === 0 ? (
            <div className="h-full flex flex-col items-center justify-center text-center px-4 space-y-1.5">
              <MessageSquare className="w-7 h-7 text-on-surface-variant/50" strokeWidth={1.6} />
              <p className="text-[13px] font-semibold text-on-surface">No messages yet</p>
              <p className="text-[12px] text-on-surface-variant">
                Be the first fan to react to the live match.
              </p>
            </div>
          ) : (
            messages.map((msg) => {
              const isOwn = user !== null && msg.userId === user.id;
              return (
                <div
                  key={msg.id}
                  className={`flex items-start gap-2.5 ${isOwn ? 'flex-row-reverse' : ''}`}
                >
                  <div
                    className={`w-7 h-7 rounded-full flex items-center justify-center text-[10px] font-bold shrink-0 mt-0.5 ${
                      isOwn
                        ? 'liquid-glass-pill-active text-on-primary-container'
                        : 'liquid-glass-pill text-on-surface'
                    }`}
                  >
                    {getInitials(msg.name)}
                  </div>

                  <div
                    className={`max-w-[78%] rounded-2xl px-3 py-2 space-y-0.5 ${
                      isOwn
                        ? 'bg-primary/[0.16] border border-primary/35'
                        : 'liquid-glass-tile'
                    }`}
                  >
                    <div
                      className={`flex items-center gap-2 text-[11px] ${
                        isOwn ? 'justify-end' : ''
                      }`}
                    >
                      <span className="font-semibold text-on-surface truncate">
                        {isOwn ? 'You' : msg.name}
                      </span>
                      <span className="text-on-surface-variant tabular-nums shrink-0">
                        {formatChatTime(msg.createdAt)}
                      </span>
                    </div>
                    <p className="text-[13px] leading-[18px] text-on-surface/95 break-words whitespace-pre-wrap">
                      {msg.text}
                    </p>
                  </div>
                </div>
              );
            })
          )}
        </div>

        {/* Floating Jump-to-bottom pill */}
        {unseenCount > 0 && (
          <button
            type="button"
            onClick={jumpToBottom}
            className="liquid-glass-popover absolute bottom-3 left-1/2 -translate-x-1/2 rounded-full px-3.5 py-1.5 inline-flex items-center gap-1.5 text-[12px] font-semibold text-on-primary-container hover:brightness-110 transition-all whitespace-nowrap focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
          >
            <ArrowDown className="w-3.5 h-3.5" />
            <span className="tabular-nums">
              {unseenCount} new {unseenCount === 1 ? 'message' : 'messages'}
            </span>
          </button>
        )}
      </div>

      {/* Inline Status Banners + Composer */}
      <div className="liquid-glass-tray p-3 space-y-2 shrink-0">
        {modError && (
          <div
            role="alert"
            aria-live="polite"
            className="liquid-glass-wicket px-3 py-2 text-[12px] font-medium text-wicket-crimson-light flex items-start gap-2"
          >
            <ShieldAlert className="w-4 h-4 shrink-0 mt-0.5" />
            <span>{modError}</span>
          </div>
        )}

        {cooldownSec > 0 && (
          <div
            role="alert"
            aria-live="polite"
            className="glass-lens-amber rounded-xl px-3 py-2 text-[12px] font-medium text-extra-amber-light flex items-center gap-2 tabular-nums"
          >
            <Clock className="w-4 h-4 shrink-0" />
            <span>Slow down — max 5 messages per 10 seconds ({cooldownSec}s)</span>
          </div>
        )}

        {generalError && (
          <div
            role="alert"
            aria-live="polite"
            className="liquid-glass-wicket px-3 py-2 text-[12px] font-medium text-wicket-crimson-light"
          >
            {generalError}
          </div>
        )}

        {!user ? (
          <button
            type="button"
            onClick={onRequireAuth}
            className="liquid-glass-pill w-full min-h-[44px] rounded-full text-[13px] font-semibold text-on-surface hover:bg-white/15 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
          >
            Sign in to join fan chat
          </button>
        ) : (
          <form onSubmit={handleSubmit} className="space-y-1.5">
            <div className="flex items-center gap-2">
              <input
                type="text"
                aria-label="Chat message"
                maxLength={MAX_CHAT_CHARS}
                value={text}
                onChange={(e) => {
                  setText(e.target.value);
                  if (modError) setModError(null);
                  if (generalError) setGeneralError(null);
                }}
                placeholder="Say something about the match…"
                className="liquid-glass-input flex-1 h-11 px-3.5 text-[13px] rounded-full placeholder:text-on-surface-variant/60"
              />
              <button
                type="submit"
                disabled={sending || cooldownSec > 0 || text.trim().length === 0}
                aria-label="Send chat message"
                className="w-11 h-11 rounded-full bg-primary text-on-primary inline-flex items-center justify-center shrink-0 hover:bg-primary/90 disabled:opacity-45 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
              >
                <Send className="w-4 h-4" strokeWidth={2.2} />
              </button>
            </div>
            <div className="flex items-center justify-between px-2 text-[10px] text-on-surface-variant tabular-nums">
              <span>AI-moderated • max 5 msgs / 10s</span>
              <span className={text.length >= 450 ? 'text-extra-amber-light' : ''}>
                {text.length}/{MAX_CHAT_CHARS}
              </span>
            </div>
          </form>
        )}
      </div>
    </section>
  );
}
