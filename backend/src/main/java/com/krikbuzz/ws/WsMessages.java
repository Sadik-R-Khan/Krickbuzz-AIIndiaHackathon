package com.krikbuzz.ws;

public final class WsMessages {

    private WsMessages() {
    }

    public record CommentaryMessage(
            String type,
            String matchId,
            long seq,
            String commentary,
            String commentaryHinglish
    ) {
        public static CommentaryMessage of(String matchId, long seq, String commentary) {
            return new CommentaryMessage("commentary", matchId, seq, commentary, null);
        }

        public static CommentaryMessage of(String matchId, long seq, String commentary, String commentaryHinglish) {
            return new CommentaryMessage("commentary", matchId, seq, commentary, commentaryHinglish);
        }
    }

    public record ChatWsMessage(String type, String matchId, Object message) {
        public static ChatWsMessage of(String matchId, Object message) {
            return new ChatWsMessage("chat", matchId, message);
        }
    }

    public record ChatResetWsMessage(String type, String matchId) {
        public static ChatResetWsMessage of(String matchId) {
            return new ChatResetWsMessage("chat_reset", matchId);
        }
    }

    public record LeaderboardWsMessage(String type, String matchId, Object leaderboard) {
        public static LeaderboardWsMessage of(String matchId, Object leaderboard) {
            return new LeaderboardWsMessage("leaderboard", matchId, leaderboard);
        }
    }

    public record ReactionWsMessage(String type, String matchId, String emoji, String id, long ts) {
        public static ReactionWsMessage of(String matchId, String emoji, String id, long ts) {
            return new ReactionWsMessage("reaction", matchId, emoji, id, ts);
        }
    }
}
