import type {
  ApiError,
  AskHistoryTurn,
  AskResponse,
  AuthResponse,
  Ball,
  BallsResponse,
  ChatHistoryItem,
  ChatMessage,
  CommentaryLang,
  LeaderboardEntry,
  LeaderboardHistoryItem,
  MatchDetail,
  MatchSummary,
  MatchSummaryResponse,
  PageResponse,
  Prediction,
  ReactionEmoji,
  ReactionEvent,
  SubmitPredictionRequest,
  User,
} from '../types/contract';

const TOKEN_STORAGE_KEY = 'krikbuzz.jwt';

export function getStoredToken(): string | null {
  try {
    return window.localStorage.getItem(TOKEN_STORAGE_KEY);
  } catch {
    return null;
  }
}

export function setStoredToken(token: string | null): void {
  try {
    if (token) {
      window.localStorage.setItem(TOKEN_STORAGE_KEY, token);
    } else {
      window.localStorage.removeItem(TOKEN_STORAGE_KEY);
    }
  } catch {
    // ignore storage errors in restricted contexts
  }
}

export class ApiClientError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details: Record<string, unknown>;

  constructor(status: number, code: string, message: string, details: Record<string, unknown> = {}) {
    super(message);
    this.name = 'ApiClientError';
    this.status = status;
    this.code = code;
    this.details = details;
  }

  get isUnauthorized(): boolean {
    return this.status === 401;
  }
  get isForbidden(): boolean {
    return this.status === 403;
  }
  get isConflict(): boolean {
    return this.status === 409;
  }
  get isUnprocessable(): boolean {
    return this.status === 422;
  }
  get isRateLimited(): boolean {
    return this.status === 429;
  }
}

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const token = getStoredToken();
  const headers = new Headers(options.headers);
  if (options.body !== undefined && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`);
  }

  const response = await fetch(path, { ...options, headers });

  if (!response.ok) {
    let parsed: Partial<ApiError> | null = null;
    try {
      parsed = (await response.json()) as Partial<ApiError>;
    } catch {
      parsed = null;
    }

    const fallbackMsg =
      response.status === 401
        ? 'Please sign in to continue.'
        : response.status === 403
          ? 'You do not have permission for this action.'
          : response.status === 409
            ? 'This action conflicts with the current match state.'
            : response.status === 422
              ? 'Message blocked by moderation guidelines.'
              : response.status === 429
                ? 'Too many requests — please slow down.'
                : `Request failed (${response.status}).`;

    throw new ApiClientError(
      response.status,
      parsed?.error ?? `HTTP_${response.status}`,
      parsed?.message ?? fallbackMsg,
      parsed?.details ?? {},
    );
  }

  return (await response.json()) as T;
}

export const api = {
  // Health
  health: () => request<{ status: string }>('/api/health'),

  // Auth
  signup: (email: string, password: string, name: string) =>
    request<AuthResponse>('/api/auth/signup', {
      method: 'POST',
      body: JSON.stringify({ email, password, name }),
    }),

  login: (email: string, password: string) =>
    request<AuthResponse>('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({ email, password }),
    }),

  me: () => request<User>('/api/auth/me'),

  // Matches
  listMatches: () => request<MatchSummary[]>('/api/matches'),

  getMatch: (matchId: string) => request<MatchDetail>(`/api/matches/${encodeURIComponent(matchId)}`),

  getMatchSummary: (matchId: string, lang: CommentaryLang = 'en') =>
    request<MatchSummaryResponse>(
      `/api/matches/${encodeURIComponent(matchId)}/summary?lang=${encodeURIComponent(lang)}`,
    ),

  getBallAudioUrl: (matchId: string, seq: number, lang: CommentaryLang = 'en') =>
    `/api/matches/${encodeURIComponent(matchId)}/balls/${seq}/audio?lang=${encodeURIComponent(lang)}`,

  sendReaction: (matchId: string, emoji: ReactionEmoji) =>
    request<ReactionEvent>(`/api/matches/${encodeURIComponent(matchId)}/reactions`, {
      method: 'POST',
      body: JSON.stringify({ emoji }),
    }),

  getBalls: (matchId: string, since = 0) =>
    request<BallsResponse>(`/api/matches/${encodeURIComponent(matchId)}/balls?since=${since}`),

  simulateBall: (matchId: string) =>
    request<Ball>(`/api/matches/${encodeURIComponent(matchId)}/simulate`, {
      method: 'POST',
      body: JSON.stringify({}),
    }),

  // Predictions & Leaderboard
  submitPrediction: (matchId: string, payload: SubmitPredictionRequest) =>
    request<Prediction>(`/api/matches/${encodeURIComponent(matchId)}/predictions`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  myPredictions: (matchId: string) =>
    request<Prediction[]>(`/api/matches/${encodeURIComponent(matchId)}/predictions/me`),

  getLeaderboard: (matchId: string) =>
    request<LeaderboardEntry[]>(`/api/matches/${encodeURIComponent(matchId)}/leaderboard`),

  getLeaderboardHistory: (matchId: string) =>
    request<LeaderboardHistoryItem[]>(
      `/api/matches/${encodeURIComponent(matchId)}/leaderboard/history`,
    ),

  // Chat
  getChat: (matchId: string, page = 0, size = 50) =>
    request<PageResponse<ChatMessage>>(
      `/api/matches/${encodeURIComponent(matchId)}/chat?page=${page}&size=${size}`,
    ),

  getChatHistory: (matchId: string) =>
    request<ChatHistoryItem[]>(`/api/matches/${encodeURIComponent(matchId)}/chat/history`),

  sendChat: (matchId: string, text: string) =>
    request<ChatMessage>(`/api/matches/${encodeURIComponent(matchId)}/chat`, {
      method: 'POST',
      body: JSON.stringify({ text }),
    }),

  // Ask the Match
  ask: (matchId: string, question: string, history: AskHistoryTurn[] = []) =>
    request<AskResponse>(`/api/matches/${encodeURIComponent(matchId)}/ask`, {
      method: 'POST',
      body: JSON.stringify(history.length > 0 ? { question, history } : { question }),
    }),
};
