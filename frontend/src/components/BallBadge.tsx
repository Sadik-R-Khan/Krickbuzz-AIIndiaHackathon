import type { Ball } from '../types/contract';
import { getBallBadgeClasses, getBallBadgeLabel } from '../utils/cricket';

interface BallBadgeProps {
  ball: Ball;
  size?: 'sm' | 'md';
}

export function BallBadge({ ball, size = 'md' }: BallBadgeProps) {
  const { container, text } = getBallBadgeClasses(ball);
  const label = getBallBadgeLabel(ball);
  const isCompact = label.length >= 3;

  const sizeClass =
    size === 'sm'
      ? `min-w-[28px] h-7 px-1.5 ${isCompact ? 'text-[10px]' : 'text-[12px]'}`
      : `min-w-[34px] h-[34px] px-1.5 ${isCompact ? 'text-[11px]' : 'text-[13px]'}`;

  return (
    <span
      className={`${container} ${text} ${sizeClass} inline-flex items-center justify-center rounded-full font-display font-bold tabular-nums leading-none shrink-0`}
      title={`Over ${ball.over - 1}.${ball.ballInOver} · ${label}`}
    >
      {label}
    </span>
  );
}
