import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { api } from '../api/client';
import { saveOfflineScorecard } from '../utils/offlineScorecard';
import type {
  Ball,
  ChatMessage,
  CompactScorecard,
  LeaderboardEntry,
  MatchSummary,
  ReactionEvent,
  WsBallMessage,
  WsIncomingMessage,
} from '../types/contract';

export type ConnectionStatus = 'live' | 'reconnecting' | 'offline';

export interface MatchSocketState {
  match: MatchSummary | null;
  scorecard: CompactScorecard | null;
  balls: Ball[];
  lastSeq: number;
  gameEpoch: number;
  chatMessages: ChatMessage[];
  leaderboard: LeaderboardEntry[];
  leaderboardVersion: number;
  latestLiveBall: Ball | null;
  latestLiveWicket: Ball | null;
  reactionEvents: ReactionEvent[];
  connectionStatus: ConnectionStatus;
  initialLoading: boolean;
  error: string | null;
  appendChatMessage: (msg: ChatMessage) => void;
}

function fromWsBall(msg: WsBallMessage, existing?: Ball): Ball {
  return {
    id: existing?.id ?? `ws-${msg.seq}`,
    matchId: msg.matchId,
    seq: msg.seq,
    innings: msg.innings,
    over: msg.over,
    ballInOver: msg.ballInOver,
    runsBat: msg.runsBat,
    extrasType: msg.extrasType,
    extrasRuns: msg.extrasRuns,
    totalRuns: msg.runsBat + msg.extrasRuns,
    isLegal: msg.isLegal,
    isWicket: msg.isWicket,
    wicketType: msg.wicketType,
    batsman: msg.batsman,
    nonStriker: msg.nonStriker,
    bowler: msg.bowler,
    dismissedPlayer: existing?.dismissedPlayer ?? (msg.isWicket ? msg.batsman : null),
    fielder: existing?.fielder ?? null,
    commentary: msg.commentary ?? existing?.commentary ?? null,
    commentaryHinglish: msg.commentaryHinglish ?? existing?.commentaryHinglish ?? null,
    createdAt: existing?.createdAt ?? new Date().toISOString(),
  };
}

function isNewGameReset(prev: Ball | undefined, next: { innings: number; over: number; ballInOver: number }): boolean {
  if (!prev) return false;
  // Demo loop rolls from innings 2 directly back to innings 1 (seq strictly increases)
  if (prev.innings === 2 && next.innings === 1) {
    return true;
  }
  // Safety net if a reset jumped back within innings 1
  if (prev.innings === next.innings && next.over < prev.over) {
    return true;
  }
  return false;
}

export function useMatchSocket(preferredMatchId = 'demo'): MatchSocketState {
  const [match, setMatch] = useState<MatchSummary | null>(null);
  const [scorecard, setScorecard] = useState<CompactScorecard | null>(null);
  const [ballsMap, setBallsMap] = useState<Map<number, Ball>>(() => new Map());
  const [lastSeq, setLastSeq] = useState<number>(0);
  const [gameEpoch, setGameEpoch] = useState<number>(0);
  const [chatMessages, setChatMessages] = useState<ChatMessage[]>([]);
  const [leaderboard, setLeaderboard] = useState<LeaderboardEntry[]>([]);
  const [leaderboardVersion, setLeaderboardVersion] = useState<number>(0);
  const [latestLiveBall, setLatestLiveBall] = useState<Ball | null>(null);
  const [latestLiveWicket, setLatestLiveWicket] = useState<Ball | null>(null);
  const [reactionEvents, setReactionEvents] = useState<ReactionEvent[]>([]);
  const [connectionStatus, setConnectionStatus] = useState<ConnectionStatus>('reconnecting');
  const [initialLoading, setInitialLoading] = useState<boolean>(true);
  const [error, setError] = useState<string | null>(null);

  const lastSeqRef = useRef<number>(0);
  const latestBallRef = useRef<Ball | undefined>(undefined);
  const retryAttemptRef = useRef<number>(0);
  const bootstrappedRef = useRef<boolean>(false);

  const appendChatMessage = useCallback((msg: ChatMessage) => {
    setChatMessages((prev) => {
      if (prev.some((c) => c.id === msg.id)) return prev;
      return [...prev, msg].slice(-200);
    });
  }, []);

  useEffect(() => {
    let cancelled = false;
    let socket: WebSocket | null = null;
    let reconnectTimer: number | null = null;

    const clearTimer = () => {
      if (reconnectTimer !== null) {
        window.clearTimeout(reconnectTimer);
        reconnectTimer = null;
      }
    };

    const scheduleReconnect = (matchId: string) => {
      if (cancelled) return;
      const attempt = retryAttemptRef.current;
      retryAttemptRef.current = Math.min(attempt + 1, 10);
      const baseDelay = Math.min(1000 * Math.pow(2, attempt), 10_000);
      const jitter = Math.floor(Math.random() * 400);
      const delay = Math.min(baseDelay + jitter, 10_400);

      setConnectionStatus(attempt >= 3 ? 'offline' : 'reconnecting');
      clearTimer();
      reconnectTimer = window.setTimeout(() => {
        if (!cancelled) {
          openWebSocket(matchId);
        }
      }, delay);
    };

    const openWebSocket = (matchId: string) => {
      if (cancelled) return;
      const wsProtocol = window.location.protocol === 'https:' ? 'wss' : 'ws';
      const url = `${wsProtocol}://${window.location.host}/ws?matchId=${encodeURIComponent(matchId)}&since=${lastSeqRef.current}`;

      setConnectionStatus((prev) => (prev === 'offline' ? 'offline' : 'reconnecting'));

      const ws = new WebSocket(url);
      socket = ws;

      ws.onopen = () => {
        if (cancelled) {
          ws.close();
          return;
        }
        retryAttemptRef.current = 0;
        setConnectionStatus('live');
        setError(null);
      };

      ws.onmessage = (event) => {
        if (cancelled) return;
        let msg: WsIncomingMessage;
        try {
          msg = JSON.parse(String(event.data)) as WsIncomingMessage;
        } catch {
          return;
        }

        if (msg.type === 'ball') {
          const isFreshSeq = msg.seq > lastSeqRef.current;
          if (isFreshSeq) {
            lastSeqRef.current = msg.seq;
            setLastSeq(msg.seq);
          }

          const resetDetected = isNewGameReset(latestBallRef.current, msg);
          if (resetDetected) {
            setGameEpoch((e) => e + 1);
            setChatMessages([]);
          }

          const existingBefore = latestBallRef.current;
          const mergedForAlert = fromWsBall(
            msg,
            existingBefore && existingBefore.seq === msg.seq ? existingBefore : undefined,
          );
          if (bootstrappedRef.current && isFreshSeq) {
            setLatestLiveBall(mergedForAlert);
            if (mergedForAlert.isWicket) {
              setLatestLiveWicket(mergedForAlert);
            }
          }

          setBallsMap((prev) => {
            const next = resetDetected ? new Map<number, Ball>() : new Map(prev);
            const existing = next.get(msg.seq);
            const merged = fromWsBall(msg, existing);
            next.set(msg.seq, merged);
            latestBallRef.current =
              !latestBallRef.current || resetDetected || merged.seq >= latestBallRef.current.seq
                ? merged
                : latestBallRef.current;
            return next;
          });

          setScorecard(msg.scorecard);
          setMatch((prev) =>
            prev
              ? {
                  ...prev,
                  currentInnings: msg.scorecard.innings,
                  targetRuns: msg.scorecard.targetRuns,
                  winner: msg.scorecard.winner,
                  lastSeq: Math.max(prev.lastSeq, msg.seq),
                  scorecard: msg.scorecard,
                }
              : prev,
          );
          return;
        }

        if (msg.type === 'commentary') {
          setBallsMap((prev) => {
            const existing = prev.get(msg.seq);
            if (!existing) return prev;
            const nextHinglish = msg.commentaryHinglish ?? existing.commentaryHinglish ?? null;
            if (existing.commentary === msg.commentary && existing.commentaryHinglish === nextHinglish) {
              return prev;
            }
            const next = new Map(prev);
            next.set(msg.seq, {
              ...existing,
              commentary: msg.commentary,
              commentaryHinglish: nextHinglish,
            });
            return next;
          });
          return;
        }

        if (msg.type === 'reaction') {
          const ev: ReactionEvent = {
            id: msg.id,
            matchId: msg.matchId,
            emoji: msg.emoji,
            ts: msg.ts,
          };
          setReactionEvents((prev) => {
            if (prev.some((r) => r.id === ev.id)) return prev;
            return [...prev, ev].slice(-16);
          });
          return;
        }

        if (msg.type === 'chat') {
          appendChatMessage(msg.message);
          return;
        }

        if (msg.type === 'chat_reset') {
          setChatMessages([]);
          return;
        }

        if (msg.type === 'leaderboard') {
          setLeaderboard(msg.leaderboard);
          setLeaderboardVersion((v) => v + 1);
        }
      };

      ws.onerror = () => {
        // onclose handles backoff reconnect
      };

      ws.onclose = () => {
        if (cancelled) return;
        scheduleReconnect(matchId);
      };
    };

    const bootstrap = async () => {
      try {
        setInitialLoading(true);
        setError(null);
        const matches = await api.listMatches();
        if (cancelled) return;

        const selected = matches.find((m) => m.id === preferredMatchId) ?? matches[0] ?? null;
        if (!selected) {
          setError('No live match found.');
          setConnectionStatus('offline');
          setInitialLoading(false);
          return;
        }

        setMatch(selected);
        setScorecard(selected.scorecard);

        const [initialBallsRes, initialLeaderboardRes, initialChatRes] = await Promise.all([
          api.getBalls(selected.id, 0),
          api.getLeaderboard(selected.id).catch(() => [] as LeaderboardEntry[]),
          api.getChat(selected.id, 0, 50).catch(() => null),
        ]);
        if (cancelled) return;

        const initialMap = new Map<number, Ball>();
        let maxSeq = selected.lastSeq;
        let newest: Ball | undefined;
        for (const ball of initialBallsRes.balls) {
          initialMap.set(ball.seq, ball);
          if (ball.seq > maxSeq) maxSeq = ball.seq;
          if (!newest || ball.seq >= newest.seq) newest = ball;
        }

        lastSeqRef.current = maxSeq;
        latestBallRef.current = newest;
        bootstrappedRef.current = true;
        setLastSeq(maxSeq);
        setBallsMap(initialMap);
        setLeaderboard(initialLeaderboardRes);
        if (initialChatRes && Array.isArray(initialChatRes.items)) {
          // Backend returns createdAt DESC; reverse to chronological oldest -> newest
          const chronological = [...initialChatRes.items].reverse();
          setChatMessages(chronological);
        }
        setInitialLoading(false);

        // Background-cache the full scorecard so Offline Scorecard works even before opening the modal
        void api
          .getMatch(selected.id)
          .then((fullDetail) => {
            if (!cancelled) saveOfflineScorecard(fullDetail);
          })
          .catch(() => undefined);

        openWebSocket(selected.id);
      } catch (err) {
        if (cancelled) return;
        const message = err instanceof Error ? err.message : 'Unable to reach match server.';
        setError(message);
        setInitialLoading(false);
        scheduleReconnect(preferredMatchId);
      }
    };

    void bootstrap();

    return () => {
      cancelled = true;
      clearTimer();
      if (socket) {
        socket.onclose = null;
        socket.close();
      }
    };
  }, [preferredMatchId, appendChatMessage]);

  const balls = useMemo(
    () => Array.from(ballsMap.values()).sort((a, b) => b.seq - a.seq),
    [ballsMap],
  );

  return {
    match,
    scorecard,
    balls,
    lastSeq,
    gameEpoch,
    chatMessages,
    leaderboard,
    leaderboardVersion,
    latestLiveBall,
    latestLiveWicket,
    reactionEvents,
    connectionStatus,
    initialLoading,
    error,
    appendChatMessage,
  };
}
