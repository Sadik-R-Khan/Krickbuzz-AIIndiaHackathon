import { useEffect, useState, type FormEvent } from 'react';
import { X, Zap } from 'lucide-react';
import { useAuth } from '../store/AuthContext';

interface AuthModalProps {
  open: boolean;
  onClose: () => void;
}

type AuthMode = 'login' | 'register';

export function AuthModal({ open, onClose }: AuthModalProps) {
  const { login, signup } = useAuth();
  const [mode, setMode] = useState<AuthMode>('login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [name, setName] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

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

  if (!open) return null;

  const switchMode = (next: AuthMode) => {
    setMode(next);
    setError(null);
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      if (mode === 'login') {
        await login(email.trim(), password);
      } else {
        await signup(email.trim(), password, name.trim());
      }
      setPassword('');
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Authentication failed.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-sm p-4"
      role="dialog"
      aria-modal="true"
      aria-label={mode === 'login' ? 'Sign in to Krikbuzz Live' : 'Create Krikbuzz Live account'}
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="liquid-glass-modal w-full max-w-[360px] p-5 space-y-5">
        <div className="flex items-start justify-between gap-2">
          <div className="flex items-center gap-2.5">
            <div className="liquid-glass-pill-active w-9 h-9 rounded-xl flex items-center justify-center text-on-primary-container shrink-0">
              <Zap className="w-4 h-4" strokeWidth={2.2} />
            </div>
            <div>
              <h2 className="font-display text-[22px] font-bold uppercase tracking-wide text-on-surface leading-none">
                KRIKBUZZ
              </h2>
              <p className="text-[12px] text-on-surface-variant mt-1">
                {mode === 'login' ? 'Sign in to predict & chat live' : 'Create your fan account'}
              </p>
            </div>
          </div>

          <button
            type="button"
            onClick={onClose}
            aria-label="Close sign in dialog"
            className="liquid-glass-pill w-8 h-8 rounded-full inline-flex items-center justify-center text-on-surface hover:bg-white/15 shrink-0"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Segmented Sign In | Register toggle */}
        <div className="liquid-glass-pill p-1 rounded-full grid grid-cols-2 gap-1">
          <button
            type="button"
            onClick={() => switchMode('login')}
            className={`min-h-[38px] rounded-full text-[13px] font-semibold transition-colors ${
              mode === 'login'
                ? 'glass-lens-active text-on-surface'
                : 'text-on-surface-variant hover:text-on-surface'
            }`}
          >
            Sign In
          </button>
          <button
            type="button"
            onClick={() => switchMode('register')}
            className={`min-h-[38px] rounded-full text-[13px] font-semibold transition-colors ${
              mode === 'register'
                ? 'glass-lens-active text-on-surface'
                : 'text-on-surface-variant hover:text-on-surface'
            }`}
          >
            Register
          </button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-3.5">
          {mode === 'register' && (
            <div className="space-y-1.5">
              <label htmlFor="auth-name" className="block text-[12px] font-semibold text-on-surface-variant">
                Name
              </label>
              <input
                id="auth-name"
                type="text"
                required
                minLength={1}
                maxLength={80}
                autoComplete="name"
                value={name}
                onChange={(e) => setName(e.target.value)}
                placeholder="Your display name"
                className="liquid-glass-input w-full h-11 px-3.5 text-[14px] placeholder:text-on-surface-variant/60"
              />
            </div>
          )}

          <div className="space-y-1.5">
            <label htmlFor="auth-email" className="block text-[12px] font-semibold text-on-surface-variant">
              Email
            </label>
            <input
              id="auth-email"
              type="email"
              required
              autoComplete="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="you@example.com"
              className="liquid-glass-input w-full h-11 px-3.5 text-[14px] placeholder:text-on-surface-variant/60"
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="auth-password" className="block text-[12px] font-semibold text-on-surface-variant">
              Password
            </label>
            <input
              id="auth-password"
              type="password"
              required
              minLength={mode === 'register' ? 6 : 1}
              maxLength={72}
              autoComplete={mode === 'login' ? 'current-password' : 'new-password'}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder={mode === 'register' ? 'At least 6 characters' : 'Enter your password'}
              className="liquid-glass-input w-full h-11 px-3.5 text-[14px] placeholder:text-on-surface-variant/60"
            />
          </div>

          {error && (
            <div className="liquid-glass-wicket px-3 py-2 text-[12px] font-medium text-wicket-crimson-light">
              {error}
            </div>
          )}

          <button
            type="submit"
            disabled={submitting}
            className="w-full min-h-[44px] rounded-full bg-primary text-on-primary font-semibold text-[14px] hover:bg-primary/90 disabled:opacity-60 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary focus-visible:ring-offset-2 focus-visible:ring-offset-canvas"
          >
            {submitting
              ? mode === 'login'
                ? 'Signing in…'
                : 'Creating account…'
              : mode === 'login'
                ? 'Sign In'
                : 'Create Account'}
          </button>
        </form>
      </div>
    </div>
  );
}
