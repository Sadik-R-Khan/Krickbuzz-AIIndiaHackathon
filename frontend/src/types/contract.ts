export type UserRole = 'fan' | 'admin';

export type MatchStatus = 'UPCOMING' | 'LIVE' | 'INNINGS_BREAK' | 'COMPLETED';

export type ExtraType = 'NONE' | 'WIDE' | 'NO_BALL' | 'BYE' | 'LEG_BYE';

export type WicketType = 'BOWLED' | 'CAUGHT' | 'LBW' | 'RUN_OUT' | 'STUMPED' | 'HIT_WICKET';

export type PredictionBucket = '0-5' | '6-10' | '11+';

export type PredictionStatus = 'PENDING' | 'SETTLED';

export type CommentaryLang = 'en' | 'hinglish';

export type ReactionEmoji = 'fire' | 'shock' | 'clap' | 'bat';

export interface ReactionEvent {
  id: string;
  matchId: string;
  emoji: ReactionEmoji;
  ts: number;
}

export interface User {
  id: string;
  email: string;
  name: string;
  role: UserRole;
}

export interface AuthResponse {
  token: string;
  user: User;
}

export interface ApiError {
  timestamp: string;
  status: number;
  error: string;
  message: string;
  path: string;
  details: Record<string, unknown>;
}

export interface CompactScorecard {
  runs: number;
  wickets: number;
  overs: string;
  runRate: number;
  legalBalls: number;
  innings: number;
  targetRuns: number | null;
  winner: string | null;
}

export interface Extras {
  wides: number;
  noBalls: number;
  byes: number;
  legByes: number;
  total: number;
}

export interface BatterLine {
  name: string;
  runs: number;
  balls: number;
  fours: number;
  sixes: number;
  strikeRate: number;
  out: boolean;
  dismissal: string;
}

export interface BowlerLine {
  name: string;
  legalBalls: number;
  overs: string;
  maidens: number;
  runsConceded: number;
  wickets: number;
  economy: number;
}

export interface InningsScorecard {
  inningsNumber: number;
  battingTeam: string;
  bowlingTeam: string;
  runs: number;
  wickets: number;
  legalBalls: number;
  overs: string;
  runRate: number;
  requiredRunRate: number | null;
  extras: Extras;
  batters: BatterLine[];
  bowlers: BowlerLine[];
  recentBalls: string[];
}

export interface FullScorecard {
  matchId: string;
  status: MatchStatus;
  currentInnings: number;
  targetRuns: number | null;
  winner: string | null;
  lastSeq: number;
  runs: number;
  wickets: number;
  overs: string;
  runRate: number;
  innings: InningsScorecard[];
}

export interface MatchSummary {
  id: string;
  title: string;
  teamA: string;
  teamB: string;
  venue: string;
  oversLimit: number;
  status: MatchStatus;
  currentInnings: number;
  targetRuns: number | null;
  winner: string | null;
  lastSeq: number;
  scorecard: CompactScorecard;
  createdAt: string;
}

export interface MatchDetail {
  id: string;
  title: string;
  teamA: string;
  teamB: string;
  venue: string;
  oversLimit: number;
  status: MatchStatus;
  currentInnings: number;
  targetRuns: number | null;
  winner: string | null;
  lastSeq: number;
  scorecard: FullScorecard;
  createdAt: string;
  updatedAt: string;
}

export interface Ball {
  id: string;
  matchId: string;
  seq: number;
  innings: number;
  over: number;
  ballInOver: number;
  runsBat: number;
  extrasType: ExtraType;
  extrasRuns: number;
  totalRuns: number;
  isLegal: boolean;
  isWicket: boolean;
  wicketType: WicketType | null;
  batsman: string;
  nonStriker: string;
  bowler: string;
  dismissedPlayer: string | null;
  fielder: string | null;
  commentary: string | null;
  commentaryHinglish?: string | null;
  createdAt: string;
}

export interface BallsResponse {
  balls: Ball[];
}

export interface Prediction {
  id: string;
  matchId: string;
  userId: string;
  innings: number;
  over: number;
  bucket: PredictionBucket;
  actualRuns: number | null;
  actualBucket: PredictionBucket | null;
  status: PredictionStatus;
  pointsAwarded: number;
  createdAt: string;
  settledAt: string | null;
}

export interface SubmitPredictionRequest {
  innings: number;
  over: number;
  bucket: PredictionBucket;
}

export interface LeaderboardEntry {
  rank: number;
  userId: string;
  name: string;
  totalPoints: number;
  settledCount: number;
  correctCount: number;
}

export interface LeaderboardHistoryItem {
  id: number;
  matchNumber: number;
  matchSummary: string;
  completedAt: string;
  entries: LeaderboardEntry[];
}

export interface ChatMessage {
  id: string;
  matchId: string;
  userId: string;
  name: string;
  text: string;
  createdAt: string;
}

export interface ChatHistoryItem {
  id: number;
  matchNumber: number;
  matchSummary: string;
  completedAt: string;
  messageCount: number;
  messages: ChatMessage[];
}

export interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface AskHistoryTurn {
  role: 'user' | 'assistant';
  text: string;
}

export interface AskResponse {
  answer: string;
}

export interface MatchSummaryResponse {
  matchId: string;
  gameNumber: number;
  innings: number;
  completedOvers: number;
  generatedAtSeq: number;
  bullets: string[];
}

// Raw WebSocket message types (lowercase `type` at top level per CONTRACT.md)
export interface WsBallMessage {
  type: 'ball';
  seq: number;
  matchId: string;
  innings: number;
  over: number;
  ballInOver: number;
  runsBat: number;
  extrasType: ExtraType;
  extrasRuns: number;
  isLegal: boolean;
  isWicket: boolean;
  wicketType: WicketType | null;
  batsman: string;
  nonStriker: string;
  bowler: string;
  commentary: string | null;
  commentaryHinglish?: string | null;
  scorecard: CompactScorecard;
}

export interface WsCommentaryMessage {
  type: 'commentary';
  matchId: string;
  seq: number;
  commentary: string;
  commentaryHinglish?: string | null;
}

export interface WsChatMessage {
  type: 'chat';
  matchId: string;
  message: ChatMessage;
}

export interface WsLeaderboardMessage {
  type: 'leaderboard';
  matchId: string;
  leaderboard: LeaderboardEntry[];
}

export interface WsReactionMessage {
  type: 'reaction';
  matchId: string;
  emoji: ReactionEmoji;
  id: string;
  ts: number;
}

export interface WsChatResetMessage {
  type: 'chat_reset';
  matchId: string;
}

export type WsIncomingMessage =
  | WsBallMessage
  | WsCommentaryMessage
  | WsChatMessage
  | WsChatResetMessage
  | WsLeaderboardMessage
  | WsReactionMessage;
