interface TeamFlagProps {
  teamCode: string;
  size?: 'sm' | 'md' | 'lg';
  className?: string;
}

const SIZE_CLASSES: Record<NonNullable<TeamFlagProps['size']>, string> = {
  sm: 'w-5 h-3.5',
  md: 'w-7 h-[19px]',
  lg: 'w-9 h-6',
};

const FALLBACK_COLORS: Record<string, string> = {
  IND: 'linear-gradient(135deg, #1d4ed8, #0ea5e9)',
  AUS: 'linear-gradient(135deg, #eab308, #16a34a)',
  ENG: 'linear-gradient(135deg, #dc2626, #1d4ed8)',
  PAK: 'linear-gradient(135deg, #047857, #10b981)',
  SA: 'linear-gradient(135deg, #15803d, #eab308)',
  NZ: 'linear-gradient(135deg, #1e293b, #475569)',
  SL: 'linear-gradient(135deg, #8d153a, #ffbe29)',
  WI: 'linear-gradient(135deg, #7b0041, #b45309)',
  BAN: 'linear-gradient(135deg, #006a4e, #dc2626)',
  AFG: 'linear-gradient(135deg, #b91c1c, #006a4e)',
};

function UnionJackCanton() {
  return (
    <g>
      <rect x="0" y="0" width="18" height="12" fill="#012169" />
      <path d="M0 0L18 12M18 0L0 12" stroke="#FFFFFF" strokeWidth="2.4" />
      <path d="M0 0L18 12M18 0L0 12" stroke="#C8102E" strokeWidth="1.2" />
      <path d="M9 0V12M0 6H18" stroke="#FFFFFF" strokeWidth="3.6" />
      <path d="M9 0V12M0 6H18" stroke="#C8102E" strokeWidth="2" />
    </g>
  );
}

function renderFlagArtwork(code: string) {
  switch (code) {
    case 'IND': {
      const spokes = Array.from({ length: 12 }, (_, idx) => {
        const angle = (idx * Math.PI) / 6;
        const x2 = 18 + Math.cos(angle) * 2.75;
        const y2 = 12 + Math.sin(angle) * 2.75;
        return <line key={idx} x1="18" y1="12" x2={x2.toFixed(2)} y2={y2.toFixed(2)} stroke="#000080" strokeWidth="0.45" />;
      });
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect width="36" height="8" y="0" fill="#FF9933" />
          <rect width="36" height="8" y="8" fill="#FFFFFF" />
          <rect width="36" height="8" y="16" fill="#138808" />
          <circle cx="18" cy="12" r="2.9" fill="none" stroke="#000080" strokeWidth="0.65" />
          {spokes}
          <circle cx="18" cy="12" r="0.65" fill="#000080" />
        </svg>
      );
    }

    case 'AUS':
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect width="36" height="24" fill="#00008B" />
          <UnionJackCanton />
          {/* Commonwealth Star */}
          <circle cx="9" cy="17.5" r="2.2" fill="#FFFFFF" />
          <circle cx="9" cy="17.5" r="1.2" fill="#FFFFFF" />
          {/* Southern Cross */}
          <circle cx="27" cy="5.5" r="1.15" fill="#FFFFFF" />
          <circle cx="31.5" cy="9.5" r="1.05" fill="#FFFFFF" />
          <circle cx="22.8" cy="10.2" r="1.05" fill="#FFFFFF" />
          <circle cx="27" cy="18.2" r="1.25" fill="#FFFFFF" />
          <circle cx="29.4" cy="13.5" r="0.7" fill="#FFFFFF" />
        </svg>
      );

    case 'ENG':
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect width="36" height="24" fill="#FFFFFF" />
          <rect x="15" y="0" width="6" height="24" fill="#CE1124" />
          <rect x="0" y="9" width="36" height="6" fill="#CE1124" />
        </svg>
      );

    case 'PAK':
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect width="36" height="24" fill="#01411C" />
          <rect width="9" height="24" x="0" y="0" fill="#FFFFFF" />
          <circle cx="22.5" cy="12" r="5.5" fill="#FFFFFF" />
          <circle cx="24.2" cy="10.8" r="4.5" fill="#01411C" />
          <polygon points="26.5,8.2 27.1,9.9 28.9,9.9 27.4,10.9 28,12.6 26.5,11.6 25,12.6 25.6,10.9 24.1,9.9 25.9,9.9" fill="#FFFFFF" />
        </svg>
      );

    case 'SA':
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect width="36" height="12" y="0" fill="#E03C31" />
          <rect width="36" height="12" y="12" fill="#001489" />
          <path d="M0 0L18 12L0 24" fill="none" stroke="#FFFFFF" strokeWidth="8.2" />
          <rect x="16" y="8" width="20" height="8" fill="#FFFFFF" />
          <path d="M0 0L18 12L0 24" fill="none" stroke="#007749" strokeWidth="5.2" />
          <rect x="15" y="9.4" width="21" height="5.2" fill="#007749" />
          <polygon points="0,3.2 13,12 0,20.8" fill="#FFB81C" />
          <polygon points="0,5.2 10,12 0,18.8" fill="#000000" />
        </svg>
      );

    case 'NZ':
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect width="36" height="24" fill="#00247D" />
          <UnionJackCanton />
          <circle cx="27" cy="5.5" r="1.4" fill="#FFFFFF" />
          <circle cx="27" cy="5.5" r="0.95" fill="#CC142B" />
          <circle cx="31.5" cy="9.8" r="1.3" fill="#FFFFFF" />
          <circle cx="31.5" cy="9.8" r="0.85" fill="#CC142B" />
          <circle cx="22.8" cy="10.4" r="1.3" fill="#FFFFFF" />
          <circle cx="22.8" cy="10.4" r="0.85" fill="#CC142B" />
          <circle cx="27" cy="18.2" r="1.5" fill="#FFFFFF" />
          <circle cx="27" cy="18.2" r="1.05" fill="#CC142B" />
        </svg>
      );

    case 'SL':
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect width="36" height="24" fill="#FFBE29" />
          <rect x="2" y="2" width="5.5" height="20" fill="#00534E" />
          <rect x="7.5" y="2" width="5.5" height="20" fill="#EB7400" />
          <rect x="15" y="2" width="19" height="20" fill="#8D153A" />
          <circle cx="24.5" cy="12" r="4.2" fill="#FFBE29" opacity="0.9" />
          <circle cx="24.5" cy="12" r="2.6" fill="#8D153A" />
        </svg>
      );

    case 'WI':
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect width="36" height="24" fill="#7B0041" />
          <rect x="14" y="13" width="8" height="2" rx="1" fill="#FACC15" opacity="0.9" />
          <rect x="15" y="6" width="1.2" height="8" rx="0.5" fill="#FFFFFF" />
          <rect x="17.4" y="6" width="1.2" height="8" rx="0.5" fill="#FFFFFF" />
          <rect x="19.8" y="6" width="1.2" height="8" rx="0.5" fill="#FFFFFF" />
          <path d="M12 17.5C15 15.5 21 15.5 24 17.5" fill="none" stroke="#FACC15" strokeWidth="1.2" />
        </svg>
      );

    case 'BAN':
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect width="36" height="24" fill="#006A4E" />
          <circle cx="16.2" cy="12" r="6.2" fill="#F42A41" />
        </svg>
      );

    case 'AFG':
      return (
        <svg viewBox="0 0 36 24" className="w-full h-full block" aria-hidden="true">
          <rect x="0" y="0" width="12" height="24" fill="#111827" />
          <rect x="12" y="0" width="12" height="24" fill="#BF0000" />
          <rect x="24" y="0" width="12" height="24" fill="#007A36" />
          <circle cx="18" cy="12" r="3.4" fill="none" stroke="#FACC15" strokeWidth="1" />
        </svg>
      );

    default:
      return null;
  }
}

export function TeamFlag({ teamCode, size = 'md', className = '' }: TeamFlagProps) {
  const normalized = teamCode.trim().toUpperCase();
  const artwork = renderFlagArtwork(normalized);

  return (
    <span
      role="img"
      aria-label={`${normalized} flag`}
      className={`inline-flex items-center justify-center rounded-[4px] overflow-hidden ring-1 ring-slate-900/15 dark:ring-white/15 shadow-sm shrink-0 ${SIZE_CLASSES[size]} ${className}`}
      style={artwork ? undefined : { background: FALLBACK_COLORS[normalized] ?? 'linear-gradient(135deg, #334155, #0ea5e9)' }}
    >
      {artwork ?? (
        <span className="font-display text-[9px] font-bold tracking-tight text-white leading-none">
          {normalized.slice(0, 3)}
        </span>
      )}
    </span>
  );
}
