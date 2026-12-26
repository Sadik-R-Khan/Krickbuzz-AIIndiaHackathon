import { useEffect, useState } from 'react';
import { api } from '../api/client';
import type { ReactionEmoji, ReactionEvent } from '../types/contract';

const REACTIONS: Array<{ id: ReactionEmoji; glyph: string; label: string }> = [
  { id: 'fire', glyph: '🔥', label: 'Fire' },
  { id: 'shock', glyph: '😱', label: 'Shock' },
  { id: 'clap', glyph: '👏', label: 'Clap' },
  { id: 'bat', glyph: '🏏', label: 'Bat' },
];

const EMOJI_MAP: Record<ReactionEmoji, string> = {
  fire: '🔥',
  shock: '😱',
  clap: '👏',
  bat: '🏏',
};

interface ActiveParticle {
  id: string;
  glyph: string;
  leftPct: number;
  driftPx: number;
}

interface ReactionBarProps {
  matchId: string;
  reactionEvents: ReactionEvent[];
}

export function ReactionBar({ matchId, reactionEvents }: ReactionBarProps) {
  const [particles, setParticles] = useState<ActiveParticle[]>([]);
  const [seenIds] = useState<Set<string>>(() => new Set());
  const [cooldown, setCooldown] = useState(false);

  // Spawn smooth GPU-accelerated floating particles for incoming WS reactions
  useEffect(() => {
    const fresh: ActiveParticle[] = [];
    for (const ev of reactionEvents) {
      if (seenIds.has(ev.id)) continue;
      seenIds.add(ev.id);
      if (seenIds.size > 120) {
        const first = seenIds.values().next().value;
        if (first) seenIds.delete(first);
      }
      const glyph = EMOJI_MAP[ev.emoji];
      if (!glyph) continue;
      const hash = Math.abs(
        ev.id.split('').reduce((acc, ch) => (acc * 31 + ch.charCodeAt(0)) | 0, 7),
      );
      fresh.push({
        id: ev.id,
        glyph,
        leftPct: 12 + (hash % 76),
        driftPx: ((hash >> 4) % 24) - 12,
      });
    }

    if (fresh.length === 0) return;

    setParticles((prev) => [...prev, ...fresh].slice(-16));

    const timers = fresh.map((p) =>
      window.setTimeout(() => {
        setParticles((prev) => prev.filter((item) => item.id !== p.id));
      }, 2200),
    );

    return () => {
      timers.forEach((t) => window.clearTimeout(t));
    };
  }, [reactionEvents, seenIds]);

  const handleReact = async (emoji: ReactionEmoji) => {
    if (cooldown) return;
    try {
      await api.sendReaction(matchId, emoji);
    } catch {
      // Rate limit (429) or transient error: pause briefly without noisy errors
      setCooldown(true);
      window.setTimeout(() => setCooldown(false), 1200);
    }
  };

  return (
    <div className="relative flex items-center justify-between gap-2 pt-2 mt-2 border-t border-white/[0.07]">
      {/* Floating Crowd Wave Particles (pointer-events-none, max 16 active) */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute bottom-full left-0 right-0 h-[150px] overflow-hidden z-20"
      >
        {particles.map((p) => (
          <span
            key={p.id}
            className="animate-reaction-float absolute bottom-0 text-[22px] leading-none select-none drop-shadow-[0_4px_12px_rgba(0,0,0,0.45)]"
            style={
              {
                left: `${p.leftPct}%`,
                '--rx-drift': `${p.driftPx}px`,
              } as React.CSSProperties
            }
          >
            {p.glyph}
          </span>
        ))}
      </div>

      <span className="text-[10px] font-semibold uppercase tracking-wider text-on-surface-variant whitespace-nowrap shrink-0">
        Crowd
      </span>
      <div className="flex items-center gap-1.5" role="group" aria-label="Live crowd reactions">
        {REACTIONS.map(({ id, glyph, label }) => (
          <button
            key={id}
            type="button"
            disabled={cooldown}
            aria-label={`React with ${label}`}
            onClick={() => void handleReact(id)}
            className="liquid-glass-pill h-8 min-w-[40px] px-2.5 rounded-full inline-flex items-center justify-center text-[15px] leading-none hover:bg-white/15 active:scale-90 disabled:opacity-50 transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
          >
            <span aria-hidden="true">{glyph}</span>
          </button>
        ))}
      </div>
    </div>
  );
}
