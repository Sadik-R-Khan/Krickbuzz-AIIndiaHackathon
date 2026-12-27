import { useState } from 'react';
import { PLAYER_AVATARS } from '../data/playerAvatars';
import { getInitials } from '../utils/cricket';

interface PlayerAvatarProps {
  name: string;
  teamCode: string;
  size?: 'sm' | 'md' | 'hero';
  isStriker?: boolean;
  className?: string;
}

const TEAM_GRADIENTS: Record<string, string> = {
  IND: 'linear-gradient(135deg, #1d4ed8 0%, #0ea5e9 100%)',
  AUS: 'linear-gradient(135deg, #eab308 0%, #16a34a 100%)',
  ENG: 'linear-gradient(135deg, #dc2626 0%, #1d4ed8 100%)',
  PAK: 'linear-gradient(135deg, #047857 0%, #10b981 100%)',
  SA: 'linear-gradient(135deg, #15803d 0%, #eab308 100%)',
  NZ: 'linear-gradient(135deg, #1e293b 0%, #334155 100%)',
  SL: 'linear-gradient(135deg, #8d153a 0%, #f59e0b 100%)',
  WI: 'linear-gradient(135deg, #7b0041 0%, #d97706 100%)',
  BAN: 'linear-gradient(135deg, #006a4e 0%, #dc2626 100%)',
  AFG: 'linear-gradient(135deg, #b91c1c 0%, #047857 100%)',
};

const SIZE_CLASSES: Record<NonNullable<PlayerAvatarProps['size']>, { box: string; text: string }> = {
  sm: { box: 'w-8 h-8 rounded-lg', text: 'text-[11px]' },
  md: { box: 'w-10 h-10 rounded-lg', text: 'text-[13px]' },
  hero: { box: 'w-[52px] h-[52px] sm:w-16 sm:h-16 rounded-xl', text: 'text-[17px] sm:text-[21px]' },
};

export function slugifyPlayerName(name: string): string {
  return name
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '');
}

export function PlayerAvatar({
  name,
  teamCode,
  size = 'sm',
  isStriker = false,
  className = '',
}: PlayerAvatarProps) {
  const normalizedTeam = teamCode.trim().toUpperCase();
  const slug = slugifyPlayerName(name);
  const avatarUrl = PLAYER_AVATARS[slug] ?? null;
  const [failedUrl, setFailedUrl] = useState<string | null>(null);

  const showImage = avatarUrl !== null && failedUrl !== avatarUrl;
  const initials = getInitials(name);
  const gradient = TEAM_GRADIENTS[normalizedTeam] ?? 'linear-gradient(135deg, #334155 0%, #0ea5e9 100%)';
  const sizing = SIZE_CLASSES[size];

  return (
    <span
      className={`relative inline-flex items-center justify-center overflow-hidden shrink-0 select-none border border-slate-900/15 dark:border-white/20 ${sizing.box} ${
        isStriker ? 'ring-2 ring-primary/70 shadow-[0_0_18px_rgba(0,217,146,0.38)]' : 'shadow-sm'
      } ${className}`}
      style={{ background: gradient }}
      title={name}
    >
      {showImage ? (
        <img
          src={avatarUrl}
          alt={name}
          loading="eager"
          className="h-full w-full object-cover object-top block"
          onError={() => setFailedUrl(avatarUrl)}
        />
      ) : (
        <>
          {/* Subtle cricket-jersey silhouette anchored cleanly at the bottom */}
          <svg
            viewBox="0 0 64 64"
            className="absolute inset-0 w-full h-full pointer-events-none"
            aria-hidden="true"
          >
            <circle cx="32" cy="23" r="10.5" fill="rgba(5,8,17,0.28)" />
            <path
              d="M12 64c2-15.5 9.5-24.5 20-24.5s18 9 20 24.5H12z"
              fill="rgba(5,8,17,0.34)"
            />
            <path
              d="M24.5 40.2L32 48l7.5-7.8"
              fill="none"
              stroke="rgba(255,255,255,0.28)"
              strokeWidth="2.2"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
          </svg>
          {/* Specular top glass sheen */}
          <span
            aria-hidden="true"
            className="pointer-events-none absolute inset-x-0 top-0 h-1/2 bg-gradient-to-b from-white/20 to-transparent"
          />
          {/* Crisp initials legible over both blue (IND) and yellow-green (AUS) gradients */}
          <span
            className={`relative z-10 font-display font-bold tracking-wide text-white leading-none drop-shadow-[0_1px_3px_rgba(0,0,0,0.65)] ${sizing.text}`}
          >
            {initials}
          </span>
        </>
      )}
    </span>
  );
}
