import { useEffect, useRef, useState, type FormEvent } from 'react';
import { AlertCircle, Mic, MicOff, Send, Sparkles } from 'lucide-react';
import { api } from '../api/client';
import type { AskHistoryTurn } from '../types/contract';
import { isOutOfScopeAnswer } from '../utils/cricket';

interface QaItem {
  id: string;
  question: string;
  answer: string | null;
  outOfScope: boolean;
  error?: string;
}

const PROMPT_CHIPS = [
  'Who is the top scorer?',
  'Best economy bowler?',
  'Current run rate?',
  'Runs in over 1?',
  'What is the weather tomorrow?',
];

interface SpeechRecognitionInstance {
  lang: string;
  interimResults: boolean;
  maxAlternatives: number;
  start: () => void;
  stop: () => void;
  onresult: ((e: { results: ArrayLike<ArrayLike<{ transcript: string }>> }) => void) | null;
  onerror: (() => void) | null;
  onend: (() => void) | null;
}

type SpeechRecognitionCtor = new () => SpeechRecognitionInstance;

function getSpeechRecognitionCtor(): SpeechRecognitionCtor | null {
  if (typeof window === 'undefined') return null;
  const w = window as unknown as {
    SpeechRecognition?: SpeechRecognitionCtor;
    webkitSpeechRecognition?: SpeechRecognitionCtor;
  };
  return w.SpeechRecognition ?? w.webkitSpeechRecognition ?? null;
}

interface AskAiViewProps {
  matchId: string;
  desktopPanel?: boolean;
}

export function AskAiView({ matchId, desktopPanel = false }: AskAiViewProps) {
  const [question, setQuestion] = useState('');
  const [items, setItems] = useState<QaItem[]>([]);
  const [asking, setAsking] = useState(false);
  const [listening, setListening] = useState(false);

  const threadRef = useRef<HTMLDivElement | null>(null);
  const recognitionRef = useRef<SpeechRecognitionInstance | null>(null);
  const speechCtor = getSpeechRecognitionCtor();

  useEffect(() => {
    const el = threadRef.current;
    if (el) {
      el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' });
    }
  }, [items, asking]);

  useEffect(() => {
    return () => {
      recognitionRef.current?.stop();
    };
  }, []);

  const submitQuestion = async (rawQ: string) => {
    const trimmed = rawQ.trim();
    if (!trimmed || asking) return;

    const history: AskHistoryTurn[] = items
      .filter((i): i is QaItem & { answer: string } => i.answer !== null && i.answer.trim().length > 0)
      .slice(-3)
      .flatMap((i): AskHistoryTurn[] => [
        { role: 'user', text: i.question.slice(0, 280) },
        { role: 'assistant', text: i.answer.slice(0, 280) },
      ]);

    const itemId = `qa-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    setQuestion('');
    setAsking(true);
    setItems((prev) => [...prev, { id: itemId, question: trimmed, answer: null, outOfScope: false }]);

    try {
      const res = await api.ask(matchId, trimmed, history);
      const outOfScope = isOutOfScopeAnswer(res.answer);
      setItems((prev) =>
        prev.map((item) =>
          item.id === itemId ? { ...item, answer: res.answer, outOfScope } : item,
        ),
      );
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Unable to answer right now.';
      setItems((prev) =>
        prev.map((item) => (item.id === itemId ? { ...item, error: msg } : item)),
      );
    } finally {
      setAsking(false);
    }
  };

  const handleSubmit = (e: FormEvent) => {
    e.preventDefault();
    void submitQuestion(question);
  };

  const toggleVoice = () => {
    if (!speechCtor) return;
    if (listening) {
      recognitionRef.current?.stop();
      setListening(false);
      return;
    }
    const rec = new speechCtor();
    rec.lang = 'en-IN';
    rec.interimResults = false;
    rec.maxAlternatives = 1;
    rec.onresult = (event) => {
      const transcript = event.results?.[0]?.[0]?.transcript ?? '';
      if (transcript.trim()) {
        setQuestion(transcript.trim());
      }
    };
    rec.onerror = () => setListening(false);
    rec.onend = () => setListening(false);
    recognitionRef.current = rec;
    setListening(true);
    rec.start();
  };

  const containerHeight = desktopPanel
    ? 'h-full min-h-[420px]'
    : 'h-[calc(100vh-236px)] min-h-[380px]';

  return (
    <section
      aria-label="Ask the Match AI"
      className={`liquid-glass-card flex flex-col overflow-hidden ${containerHeight}`}
    >
      {/* Header */}
      <div className="px-4 py-3 border-b border-white/10 shrink-0 space-y-2.5">
        <div className="flex items-start justify-between gap-2">
          <div>
            <div className="flex items-center gap-2">
              <Sparkles className="w-4 h-4 text-primary shrink-0" strokeWidth={2} />
              <h2 className="font-display text-[19px] font-bold uppercase tracking-wide text-on-surface leading-none">
                Ask the Match
              </h2>
            </div>
            <p className="text-[11px] text-on-surface-variant mt-1">
              Grounded strictly in live match data
            </p>
          </div>
        </div>

        {/* Horizontal scrollable single-line frosted prompt chips */}
        <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar pb-0.5">
          {PROMPT_CHIPS.map((chip) => (
            <button
              key={chip}
              type="button"
              disabled={asking}
              onClick={() => void submitQuestion(chip)}
              className="liquid-glass-pill rounded-full px-3 py-1.5 text-[11px] font-semibold text-on-surface hover:bg-white/15 disabled:opacity-50 whitespace-nowrap shrink-0 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
            >
              {chip}
            </button>
          ))}
        </div>
      </div>

      {/* Q&A Thread */}
      <div ref={threadRef} className="flex-1 min-h-0 overflow-y-auto px-3.5 py-3 space-y-3.5">
        {items.length === 0 ? (
          <div className="h-full flex flex-col items-center justify-center text-center px-4 space-y-1.5">
            <Sparkles className="w-7 h-7 text-primary/70" strokeWidth={1.6} />
            <p className="text-[13px] font-semibold text-on-surface">Ask anything about this match</p>
            <p className="text-[12px] text-on-surface-variant max-w-[260px]">
              Tap a prompt above or type a question. Out-of-scope questions are refused without guessing.
            </p>
          </div>
        ) : (
          items.map((item) => (
            <div key={item.id} className="space-y-2">
              {/* User question bubble (right) */}
              <div className="flex justify-end">
                <div className="max-w-[82%] rounded-2xl rounded-br-md bg-primary/[0.16] border border-primary/35 px-3.5 py-2 text-[13px] leading-[18px] text-on-surface">
                  {item.question}
                </div>
              </div>

              {/* AI answer card (left) */}
              <div className="flex justify-start">
                {item.error ? (
                  <div className="max-w-[90%] liquid-glass-wicket px-3.5 py-2.5 text-[12px] text-wicket-crimson-light flex items-start gap-2">
                    <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                    <span>{item.error}</span>
                  </div>
                ) : item.answer === null ? (
                  <div className="max-w-[80%] liquid-glass-tile px-3.5 py-2.5 flex items-center gap-2">
                    <Sparkles className="w-3.5 h-3.5 text-on-primary-container animate-pulse shrink-0" />
                    <span className="commentary-shimmer animate-shimmer rounded px-2 py-0.5 text-[12px] text-on-surface-variant">
                      Checking live match snapshot…
                    </span>
                  </div>
                ) : item.outOfScope ? (
                  <div className="max-w-[92%] glass-lens-amber rounded-2xl rounded-bl-md px-3.5 py-2.5 space-y-1">
                    <div className="flex items-center gap-1.5 text-[10px] font-bold uppercase tracking-wider text-extra-amber-light">
                      <AlertCircle className="w-3.5 h-3.5 shrink-0" />
                      <span>Out of Scope</span>
                    </div>
                    <p className="text-[13px] leading-[19px] text-on-surface/95">{item.answer}</p>
                  </div>
                ) : (
                  <div className="max-w-[92%] liquid-glass-highlight rounded-2xl rounded-bl-md px-3.5 py-2.5 space-y-1">
                    <div className="flex items-center gap-1.5 text-[10px] font-bold uppercase tracking-wider text-on-primary-container">
                      <Sparkles className="w-3 h-3 shrink-0" />
                      <span>Match Data Answer</span>
                    </div>
                    <p className="text-[13px] leading-[19px] text-on-surface">{item.answer}</p>
                  </div>
                )}
              </div>
            </div>
          ))
        )}
      </div>

      {/* Bottom frosted glass input capsule */}
      <div className="liquid-glass-tray p-3 shrink-0">
        <form onSubmit={handleSubmit} className="flex items-center gap-2">
          <input
            type="text"
            aria-label="Ask a question about the match"
            maxLength={300}
            value={question}
            onChange={(e) => setQuestion(e.target.value)}
            placeholder="Ask about scores or players…"
            className="liquid-glass-input flex-1 h-11 px-3.5 text-[13px] rounded-full placeholder:text-on-surface-variant/60"
          />
          {speechCtor && (
            <button
              type="button"
              onClick={toggleVoice}
              aria-label={listening ? 'Stop voice input' : 'Start voice input'}
              className={`w-11 h-11 rounded-full inline-flex items-center justify-center shrink-0 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary ${
                listening
                  ? 'glass-lens-crimson text-wicket-crimson-light animate-pulse'
                  : 'liquid-glass-pill text-on-surface hover:bg-white/15'
              }`}
            >
              {listening ? <MicOff className="w-4 h-4" /> : <Mic className="w-4 h-4" />}
            </button>
          )}
          <button
            type="submit"
            disabled={asking || question.trim().length === 0}
            aria-label="Send question"
            className="w-11 h-11 rounded-full bg-primary text-on-primary inline-flex items-center justify-center shrink-0 hover:bg-primary/90 disabled:opacity-45 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary"
          >
            <Send className="w-4 h-4" strokeWidth={2.2} />
          </button>
        </form>
      </div>
    </section>
  );
}
