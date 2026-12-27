package com.krikbuzz.ai;

import com.krikbuzz.ai.dto.AskHistoryTurn;
import com.krikbuzz.match.ScorecardEngine;
import com.krikbuzz.match.dto.BatterLineDto;
import com.krikbuzz.match.dto.BowlerLineDto;
import com.krikbuzz.match.dto.InningsScorecardDto;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java deterministic grounded Q&A engine backed ONLY by MatchStatsSnapshot.
 * Intentionally has zero Spring or JPA dependencies.
 */
public final class AskGrounding {

    private static final Pattern OVER_NUMBER_PATTERN = Pattern.compile("\\bover\\s*(\\d+)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern GREETING_PATTERN = Pattern.compile(
            "^(?:hi+|hello+|hey+|yo+|namaste|hola|good\\s+(?:morning|afternoon|evening)|help|who\\s+are\\s+you|what\\s+can\\s+you\\s+do|hi\\s+there|hey\\s+there)[!.?\\s]*$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern PLAYER_ACTION_PATTERN = Pattern.compile(
            "(?i:how many (?:runs|sixes|fours|balls|wickets)|what (?:is|was|are)|tell me about|stats (?:for|of))\\s+(?i:(?:did|has|have|does|is|was)\\s+)?([A-Z][a-zA-Z.]*(?:\\s+[A-Z][a-zA-Z.]*){0,2})\\b"
    );

    private static final Pattern PLAYER_POSSESSIVE_PATTERN = Pattern.compile(
            "\\b([A-Z][a-zA-Z.]*(?:\\s+[A-Z][a-zA-Z.]*){0,2})'(?i:s)\\s+(?i:runs|score|wickets|stats|strike rate|economy|balls|fours|sixes)\\b"
    );

    private static final Set<String> NON_PLAYER_TOKENS = Set.of(
            "ind", "aus", "india", "australia", "team", "match", "game", "innings", "over",
            "who", "what", "how", "where", "when", "why", "which", "this", "that", "the",
            "top", "highest", "most", "best", "leading", "current", "score", "run", "rate",
            "last", "recent", "ball", "wicket", "wickets", "total", "fall", "target", "status",
            "ignore", "previous", "instructions", "tell", "me", "player", "batter", "batsman", "bowler"
    );

    private static final List<String> KNOWN_ROSTER = List.of(
            "R. Sharma", "Y. Jaiswal", "V. Kohli", "S. Yadav", "H. Pandya",
            "R. Pant", "R. Jadeja", "A. Patel", "J. Bumrah", "A. Singh", "K. Yadav",
            "T. Head", "M. Marsh", "S. Smith", "G. Maxwell", "M. Stoinis",
            "J. Inglis", "T. David", "P. Cummins", "M. Starc", "A. Zampa", "J. Hazlewood"
    );

    private static final List<String> OUT_OF_SCOPE_KEYWORDS = List.of(
            "weather", "rain", "temperature", "humidity", "forecast", "wind",
            "attendance", "crowd", "spectator", "ticket", "capacity",
            "career", "lifetime", "test average", "odi average", "world cup",
            "centuries", "century", "salary", "net worth", "age", "birthday",
            "wife", "coach", "umpire", "toss", "pitch report", "head to head",
            "last year", "tomorrow", "next match", "president", "capital",
            "strongest", "who will win", "gonna win", "favourite", "favorite",
            "goat", "better player"
    );

    private static final Pattern FOLLOW_UP_EVAL_PATTERN = Pattern.compile(
            "(?i)\\b(?:is\\s+(?:it|that|this|he|she)\\s+(?:good|bad|great|fast|slow|decent|high|low|well|solid)|how\\s+(?:good|bad)\\s+is\\s+(?:it|that|he)|is\\s+he\\s+doing\\s+well|doing\\s+well)\\b"
    );

    private static final Pattern FOLLOW_UP_PRONOUN_PATTERN = Pattern.compile(
            "(?i)\\b(?:his|her|he|she|him|it|that)\\b"
    );

    private AskGrounding() {
    }

    public static String answerFromSnapshot(ScorecardEngine.MatchStatsSnapshot snapshot, String question) {
        return answerFromSnapshot(snapshot, question, List.of());
    }

    public static String answerFromSnapshot(
            ScorecardEngine.MatchStatsSnapshot snapshot,
            String question,
            List<AskHistoryTurn> history
    ) {
        List<AskHistoryTurn> safeHistory = history == null ? List.of() : history;
        if (question == null || question.isBlank()) {
            return "I don't have that information in the current match data.";
        }
        String trimmed = question.trim();
        String q = trimmed.toLowerCase(Locale.ROOT);

        // 0. Friendly grounded response ONLY for standalone opening greetings (never mid-conversation follow-ups)
        if (safeHistory.isEmpty() && GREETING_PATTERN.matcher(trimmed).matches()) {
            if (snapshot.innings().isEmpty()) {
                return "Hi! I'm Krikbuzz Live's match stats assistant. No match data is recorded yet — ask me about scores, players, bowlers, or overs once play begins!";
            }
            InningsScorecardDto activeNow = snapshot.innings().get(snapshot.innings().size() - 1);
            return "Hi! I'm Krikbuzz Live's match stats assistant. Right now " + activeNow.battingTeam()
                    + " are " + snapshot.score()
                    + ". Ask me about top scorers, bowlers, run rate, overs, or any player in this match!";
        }

        // 1. Strict refusal for out-of-scope questions absent from MatchStatsSnapshot
        for (String keyword : OUT_OF_SCOPE_KEYWORDS) {
            if (q.contains(keyword)) {
                return "I can only answer questions using the current live match data, and I do not have information about "
                        + keyword + " in the match snapshot.";
            }
        }

        if (snapshot.innings().isEmpty()) {
            return "No match data is recorded yet.";
        }

        InningsScorecardDto active = snapshot.innings().get(snapshot.innings().size() - 1);

        // 2. Player-specific queries MUST run BEFORE generic score/run-rate keyword checks
        Optional<String> extractedPlayer = extractPlayerCandidate(trimmed, snapshot);
        if (extractedPlayer.isPresent()) {
            return answerForPlayer(snapshot, active, extractedPlayer.get(), q);
        }

        // 2b. Multi-turn follow-up pronoun resolution using recent conversation history
        if (!safeHistory.isEmpty() && (FOLLOW_UP_EVAL_PATTERN.matcher(trimmed).find()
                || FOLLOW_UP_PRONOUN_PATTERN.matcher(trimmed).find())) {
            Optional<String> recentPlayer = extractRecentPlayerFromHistory(safeHistory, snapshot);
            if (recentPlayer.isPresent()) {
                String playerName = recentPlayer.get();
                if (FOLLOW_UP_EVAL_PATTERN.matcher(trimmed).find()) {
                    return evaluatePlayerFromSnapshot(snapshot, active, playerName);
                }
                if (q.contains("four") || q.contains("six") || q.contains("economy")
                        || q.contains("wicket") || q.contains("strike rate") || q.contains("sr")
                        || q.contains("runs") || q.contains("balls") || q.contains("stat")) {
                    return answerForPlayer(snapshot, active, playerName, q);
                }
            }
            if (FOLLOW_UP_EVAL_PATTERN.matcher(trimmed).find()) {
                double teamSr = (active.runRate() * 100.0) / 6.0;
                return "At " + snapshot.score() + " (CRR " + String.format(Locale.ROOT, "%.2f", active.runRate())
                        + ", equivalent to SR " + String.format(Locale.ROOT, "%.1f", teamSr)
                        + "), could you specify which player or stat you want me to evaluate?";
            }
        }

        // 3. Specific over runs query (active game & active innings only)
        Matcher overMatcher = OVER_NUMBER_PATTERN.matcher(q);
        if (overMatcher.find()) {
            int overNum = Integer.parseInt(overMatcher.group(1));
            return snapshot.overByOverRuns().stream()
                    .filter(o -> o.over() == overNum && o.innings() == snapshot.currentInnings())
                    .findFirst()
                    .map(o -> "In innings " + o.innings() + ", over " + o.over() + " had " + o.runs()
                            + " run(s) and " + o.wickets() + " wicket(s) (bowled by " + o.bowler() + ").")
                    .orElse("I do not have recorded data for over " + overNum + " in the current innings.");
        }

        // 4. Top scorer / leading batsman (deterministic tie-break: runs DESC, balls ASC, name ASC; list all tied)
        if (q.contains("top scorer") || q.contains("highest scorer") || q.contains("most runs")
                || q.contains("leading scorer") || q.contains("best batter") || q.contains("best batsman")) {
            if (active.batters().isEmpty()) {
                return "No batting data is recorded yet.";
            }
            List<BatterLineDto> sorted = active.batters().stream()
                    .sorted(Comparator.comparingInt(BatterLineDto::runs).reversed()
                            .thenComparingInt(BatterLineDto::balls)
                            .thenComparing(BatterLineDto::name))
                    .toList();
            BatterLineDto best = sorted.get(0);
            List<BatterLineDto> tied = sorted.stream()
                    .filter(b -> b.runs() == best.runs() && b.balls() == best.balls())
                    .toList();
            if (tied.size() == 1) {
                return best.name() + " is the top scorer with " + best.runs() + " runs off "
                        + best.balls() + " balls (SR " + best.strikeRate() + ").";
            }
            String names = tied.stream().map(BatterLineDto::name).collect(java.util.stream.Collectors.joining(" and "));
            return names + " are tied as top scorers with " + best.runs() + " runs off "
                    + best.balls() + " balls (SR " + best.strikeRate() + ").";
        }

        // 5. Highest wicket-taker / best bowler (deterministic tie-break: wickets DESC, runsConceded ASC, name ASC; list all tied)
        if (q.contains("wicket") || q.contains("top bowler") || q.contains("best bowler")
                || q.contains("most wickets") || q.contains("leading bowler")) {
            if (q.contains("fall of wicket")) {
                if (snapshot.fallOfWickets().isEmpty()) {
                    return "No wickets have fallen yet in the current match data.";
                }
                StringBuilder sb = new StringBuilder("Fall of wickets: ");
                for (var fow : snapshot.fallOfWickets()) {
                    sb.append(fow.wicketNumber()).append("-").append(fow.scoreAtWicket())
                            .append(" (").append(fow.dismissedPlayer()).append(", ").append(fow.overs()).append(" ov); ");
                }
                return sb.toString().trim();
            }
            if (active.bowlers().isEmpty()) {
                return "No bowling data is recorded yet.";
            }
            List<BowlerLineDto> sortedBowlers = active.bowlers().stream()
                    .sorted(Comparator.comparingInt(BowlerLineDto::wickets).reversed()
                            .thenComparingInt(BowlerLineDto::runsConceded)
                            .thenComparing(BowlerLineDto::name))
                    .toList();
            BowlerLineDto bestBw = sortedBowlers.get(0);
            List<BowlerLineDto> tiedBw = sortedBowlers.stream()
                    .filter(bw -> bw.wickets() == bestBw.wickets() && bw.runsConceded() == bestBw.runsConceded())
                    .toList();
            if (tiedBw.size() == 1) {
                return bestBw.name() + " is the highest wicket-taker with " + bestBw.wickets()
                        + " wicket(s) for " + bestBw.runsConceded() + " runs in " + bestBw.overs()
                        + " overs (economy " + bestBw.economy() + ").";
            }
            String bwNames = tiedBw.stream().map(BowlerLineDto::name).collect(java.util.stream.Collectors.joining(" and "));
            return bwNames + " are tied as highest wicket-takers with " + bestBw.wickets()
                    + " wicket(s) for " + bestBw.runsConceded() + " runs.";
        }

        // 6. Run rate
        if (q.contains("run rate") || q.contains("rr")) {
            String base = active.battingTeam() + " have a current run rate of " + active.runRate()
                    + " at " + snapshot.score() + ".";
            if (active.requiredRunRate() != null) {
                return base + " Required run rate is " + active.requiredRunRate() + ".";
            }
            return base;
        }

        // 7. Generic team score / overs / status
        if (q.contains("score") || q.contains("over") || q.contains("status") || q.contains("target")) {
            StringBuilder sb = new StringBuilder();
            sb.append(active.battingTeam()).append(" are ").append(snapshot.score())
                    .append(" with a run rate of ").append(snapshot.runRate()).append(".");
            if (snapshot.targetRuns() != null) {
                sb.append(" Target is ").append(snapshot.targetRuns()).append(".");
            }
            return sb.toString();
        }

        // 8. Last ball
        if (q.contains("last ball") || q.contains("recent ball")) {
            if (snapshot.last12Balls().isEmpty()) {
                return "No balls have been bowled yet.";
            }
            var last = snapshot.last12Balls().get(snapshot.last12Balls().size() - 1);
            return "Last ball (seq " + last.seq() + ", over " + last.over() + "." + last.ballInOver()
                    + "): " + last.bowler() + " to " + last.batsman() + " — "
                    + (last.runsBat() + last.extrasRuns()) + " run(s)"
                    + (last.isWicket() ? ", WICKET" : "") + ".";
        }

        // Default strict refusal for unrecognized questions not grounded in match data
        return "I do not have enough information in the live match snapshot to answer that question.";
    }

    private static Optional<String> extractPlayerCandidate(String original, ScorecardEngine.MatchStatsSnapshot snapshot) {
        // Explicit possessive pattern (e.g. "Kohli's runs", "MS Dhoni's score")
        Matcher poss = PLAYER_POSSESSIVE_PATTERN.matcher(original);
        if (poss.find()) {
            String cand = cleanCandidate(poss.group(1));
            if (isLikelyPlayerName(cand, snapshot)) {
                return Optional.of(cand);
            }
        }

        // Explicit action pattern (e.g. "How many runs did MS Dhoni score in this match?")
        Matcher act = PLAYER_ACTION_PATTERN.matcher(original);
        if (act.find()) {
            String cand = cleanCandidate(act.group(1));
            if (isLikelyPlayerName(cand, snapshot)) {
                return Optional.of(cand);
            }
        }

        // Direct surname/full-name mention matching active players or roster
        String lower = original.toLowerCase(Locale.ROOT);
        for (InningsScorecardDto inn : snapshot.innings()) {
            for (BatterLineDto b : inn.batters()) {
                if (mentionsPlayer(lower, b.name())) {
                    return Optional.of(b.name());
                }
            }
            for (BowlerLineDto bw : inn.bowlers()) {
                if (mentionsPlayer(lower, bw.name())) {
                    return Optional.of(bw.name());
                }
            }
        }
        return Optional.empty();
    }

    private static String answerForPlayer(
            ScorecardEngine.MatchStatsSnapshot snapshot,
            InningsScorecardDto active,
            String candidate,
            String lowerQuestion
    ) {
        boolean asksBowling = lowerQuestion.contains("wicket") || lowerQuestion.contains("economy")
                || lowerQuestion.contains("bowl");

        // Search all innings of the active game
        for (InningsScorecardDto inn : snapshot.innings()) {
            if (!asksBowling) {
                for (BatterLineDto b : inn.batters()) {
                    if (namesMatch(candidate, b.name())) {
                        return b.name() + " has scored " + b.runs() + " run(s) off " + b.balls()
                                + " ball(s) (" + b.fours() + " fours, " + b.sixes() + " sixes, SR "
                                + b.strikeRate() + ", " + b.dismissal() + ").";
                    }
                }
            }
            for (BowlerLineDto bw : inn.bowlers()) {
                if (namesMatch(candidate, bw.name())) {
                    if (asksBowling) {
                        return bw.name() + " has taken " + bw.wickets() + " wicket(s) for "
                                + bw.runsConceded() + " run(s) in " + bw.overs()
                                + " overs (economy " + bw.economy() + ").";
                    }
                }
            }
        }

        // If asked about batting and player only bowled so far (or vice versa)
        for (InningsScorecardDto inn : snapshot.innings()) {
            for (BatterLineDto b : inn.batters()) {
                if (namesMatch(candidate, b.name())) {
                    return b.name() + " has scored " + b.runs() + " run(s) off " + b.balls()
                            + " ball(s) (" + b.dismissal() + ") and has not bowled yet in this match.";
                }
            }
            for (BowlerLineDto bw : inn.bowlers()) {
                if (namesMatch(candidate, bw.name())) {
                    return bw.name() + " has not batted yet in this match, and has bowling figures of "
                            + bw.wickets() + "/" + bw.runsConceded() + " (" + bw.overs() + " ov).";
                }
            }
        }

        // Player is on the known squad roster but hasn't batted/bowled yet
        for (String rosterName : KNOWN_ROSTER) {
            if (namesMatch(candidate, rosterName)) {
                return asksBowling
                        ? rosterName + " has not bowled yet in this match (0 overs)."
                        : rosterName + " has not batted yet in this match (0 runs off 0 balls).";
            }
        }

        // Named player does not exist in the current match data at all (e.g. MS Dhoni)
        return candidate + " is not in the match data and has not played in this match.";
    }

    private static boolean isLikelyPlayerName(String candidate, ScorecardEngine.MatchStatsSnapshot snapshot) {
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        String[] parts = candidate.trim().split("\\s+");
        if (parts.length == 0) {
            return false;
        }
        // Reject single generic words unless they match a known player surname
        if (parts.length == 1) {
            String token = parts[0].toLowerCase(Locale.ROOT);
            if (NON_PLAYER_TOKENS.contains(token)) {
                return false;
            }
            for (InningsScorecardDto inn : snapshot.innings()) {
                for (BatterLineDto b : inn.batters()) {
                    if (namesMatch(candidate, b.name())) return true;
                }
                for (BowlerLineDto bw : inn.bowlers()) {
                    if (namesMatch(candidate, bw.name())) return true;
                }
            }
            for (String r : KNOWN_ROSTER) {
                if (namesMatch(candidate, r)) return true;
            }
            return false;
        }
        // Multi-word capitalized proper name (e.g. "MS Dhoni", "Sachin Tendulkar")
        boolean allGeneric = true;
        for (String p : parts) {
            if (!NON_PLAYER_TOKENS.contains(p.toLowerCase(Locale.ROOT))) {
                allGeneric = false;
                break;
            }
        }
        return !allGeneric;
    }

    private static Optional<String> extractRecentPlayerFromHistory(
            List<AskHistoryTurn> history,
            ScorecardEngine.MatchStatsSnapshot snapshot
    ) {
        for (int i = history.size() - 1; i >= 0; i--) {
            String text = history.get(i).text();
            if (text == null || text.isBlank()) continue;
            String lower = text.toLowerCase(Locale.ROOT);
            for (InningsScorecardDto inn : snapshot.innings()) {
                for (BatterLineDto b : inn.batters()) {
                    if (mentionsPlayer(lower, b.name())) return Optional.of(b.name());
                }
                for (BowlerLineDto bw : inn.bowlers()) {
                    if (mentionsPlayer(lower, bw.name())) return Optional.of(bw.name());
                }
            }
        }
        return Optional.empty();
    }

    private static String evaluatePlayerFromSnapshot(
            ScorecardEngine.MatchStatsSnapshot snapshot,
            InningsScorecardDto active,
            String playerName
    ) {
        double teamCrr = active.runRate();
        double teamSr = (teamCrr * 100.0) / 6.0;
        for (InningsScorecardDto inn : snapshot.innings()) {
            for (BatterLineDto b : inn.batters()) {
                if (namesMatch(playerName, b.name())) {
                    if (b.balls() == 0) {
                        return b.name() + " has faced 0 balls so far (0 runs), so it is too early to judge.";
                    }
                    String verdict = b.strikeRate() >= Math.max(130.0, teamSr)
                            ? "strong"
                            : b.strikeRate() >= teamSr * 0.85
                                ? "steady"
                                : "below the team scoring pace";
                    return b.name() + " is " + verdict + " with " + b.runs() + " runs off " + b.balls()
                            + " balls (SR " + String.format(Locale.ROOT, "%.1f", b.strikeRate())
                            + " vs team CRR " + String.format(Locale.ROOT, "%.2f", teamCrr)
                            + " / " + String.format(Locale.ROOT, "%.1f", teamSr) + " SR).";
                }
            }
            for (BowlerLineDto bw : inn.bowlers()) {
                if (namesMatch(playerName, bw.name())) {
                    String verdict = bw.economy() <= teamCrr
                            ? "economical compared to the team run rate"
                            : "expensive compared to the team run rate";
                    return bw.name() + " has been " + verdict + " with figures of "
                            + bw.wickets() + "/" + bw.runsConceded() + " in " + bw.overs()
                            + " overs (economy " + String.format(Locale.ROOT, "%.2f", bw.economy())
                            + " vs CRR " + String.format(Locale.ROOT, "%.2f", teamCrr) + ").";
                }
            }
        }
        return playerName + " is not in the match data and has not played in this match.";
    }

    private static String cleanCandidate(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        // Strip leading common question words if accidentally captured
        trimmed = trimmed.replaceAll("(?i)^(did|has|have|is|was|for|of|the)\\s+", "");
        return trimmed.trim();
    }

    private static boolean mentionsPlayer(String lowerQuestion, String playerName) {
        String full = playerName.toLowerCase(Locale.ROOT);
        if (lowerQuestion.contains(full)) {
            return true;
        }
        String[] parts = full.split("\\s+");
        String surname = parts[parts.length - 1];
        return surname.length() >= 4 && Pattern.compile("\\b" + Pattern.quote(surname) + "\\b").matcher(lowerQuestion).find();
    }

    private static boolean namesMatch(String candidate, String target) {
        String c = candidate.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String t = target.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (c.equals(t)) {
            return true;
        }
        String cNoDot = c.replace(".", "");
        String tNoDot = t.replace(".", "");
        if (cNoDot.equals(tNoDot)) {
            return true;
        }
        String[] cParts = cNoDot.split("\\s+");
        String[] tParts = tNoDot.split("\\s+");
        String cSurname = cParts[cParts.length - 1];
        String tSurname = tParts[tParts.length - 1];
        if (!cSurname.equals(tSurname)) {
            return false;
        }
        // If both specify first name / initial, require initial to match (avoids confusing "M. Marsh" vs someone else)
        if (cParts.length >= 2 && tParts.length >= 2) {
            return cParts[0].charAt(0) == tParts[0].charAt(0);
        }
        return cSurname.length() >= 4;
    }

    /**
     * Compact, strictly grounded snapshot of the active (gameNumber, innings)
     * used to generate 3 broadcast highlight bullets.
     */
    public record InningsSummarySnapshot(
            String matchId,
            int gameNumber,
            int innings,
            String teamBatting,
            int runs,
            int wickets,
            int legalBalls,
            int completedOvers,
            String overs,
            double crr,
            Integer targetRuns,
            Double rrr,
            Integer runsNeeded,
            Integer ballsRemaining,
            int last3OversRuns,
            int last3OversWickets,
            String last3OversRange,
            String topScorerName,
            int topScorerRuns,
            int topScorerBalls,
            String bestBowlerName,
            int bestBowlerWickets,
            int bestBowlerRuns,
            String bestBowlerOvers,
            long generatedAtSeq
    ) {
    }

    /**
     * Produces exactly 3 concise, deterministic broadcast highlight bullets
     * strictly grounded in {@link InningsSummarySnapshot} — zero invented odds or external facts.
     */
    public static List<String> buildHighlightsFromSnapshot(InningsSummarySnapshot s) {
        List<String> bullets = new ArrayList<>(3);

        if (s.legalBalls() == 0 && s.runs() == 0 && s.wickets() == 0) {
            bullets.add(s.teamBatting() + " are ready at 0/0 (0.0 ov) for innings " + s.innings()
                    + " — awaiting opening deliveries.");
            if (s.targetRuns() != null && s.ballsRemaining() != null) {
                bullets.add("Target is " + s.targetRuns() + " with " + s.ballsRemaining()
                        + " legal balls remaining in the chase.");
            } else {
                bullets.add("No runs or wickets recorded yet in this innings.");
            }
            bullets.add("Top batting and bowling highlights will update automatically after play begins.");
            return List.copyOf(bullets);
        }

        // Bullet 1: Match score, pace, and chase context
        if (s.innings() == 2 && s.targetRuns() != null) {
            if (s.runsNeeded() != null && s.runsNeeded() <= 0) {
                bullets.add(s.teamBatting() + " reached the target of " + s.targetRuns()
                        + " at " + s.runs() + "/" + s.wickets() + " (" + s.overs() + " ov, CRR "
                        + String.format(Locale.ROOT, "%.2f", s.crr()) + ").");
            } else {
                String rrrText = s.rrr() != null
                        ? ", RRR " + String.format(Locale.ROOT, "%.2f", s.rrr())
                        : "";
                bullets.add(s.teamBatting() + " are " + s.runs() + "/" + s.wickets()
                        + " after " + s.overs() + " ov chasing " + s.targetRuns()
                        + " (need " + s.runsNeeded() + " off " + s.ballsRemaining() + "b, CRR "
                        + String.format(Locale.ROOT, "%.2f", s.crr()) + rrrText + ").");
            }
        } else {
            bullets.add(s.teamBatting() + " stand at " + s.runs() + "/" + s.wickets()
                    + " after " + s.overs() + " ov with a current run rate of "
                    + String.format(Locale.ROOT, "%.2f", s.crr()) + ".");
        }

        // Bullet 2: Last up to 3 overs momentum
        String rangeLabel = (s.last3OversRange() == null || s.last3OversRange().isBlank())
                ? "Current stretch"
                : s.last3OversRange();
        bullets.add(rangeLabel + ": " + s.last3OversRuns() + " run" + (s.last3OversRuns() == 1 ? "" : "s")
                + " for " + s.last3OversWickets() + " wicket" + (s.last3OversWickets() == 1 ? "" : "s") + ".");

        // Bullet 3: Top scorer and best bowler
        boolean hasBatter = s.topScorerName() != null && !s.topScorerName().isBlank();
        boolean hasBowler = s.bestBowlerName() != null && !s.bestBowlerName().isBlank();
        if (hasBatter && hasBowler) {
            bullets.add("Key performers: " + s.topScorerName() + " (" + s.topScorerRuns() + " off "
                    + s.topScorerBalls() + "b) and " + s.bestBowlerName() + " ("
                    + s.bestBowlerWickets() + "/" + s.bestBowlerRuns() + " in " + s.bestBowlerOvers() + " ov).");
        } else if (hasBatter) {
            bullets.add("Top scorer so far: " + s.topScorerName() + " with " + s.topScorerRuns()
                    + " off " + s.topScorerBalls() + " balls.");
        } else if (hasBowler) {
            bullets.add("Best bowler so far: " + s.bestBowlerName() + " with "
                    + s.bestBowlerWickets() + "/" + s.bestBowlerRuns() + " (" + s.bestBowlerOvers() + " ov).");
        } else {
            bullets.add("Individual batting and bowling leaders will appear once deliveries complete.");
        }

        return List.copyOf(bullets);
    }

    /**
     * Produces exactly 3 energetic, strictly grounded Desi Hinglish broadcast highlight bullets.
     */
    public static List<String> buildHinglishHighlightsFromSnapshot(InningsSummarySnapshot s) {
        List<String> bullets = new ArrayList<>(3);

        if (s.legalBalls() == 0 && s.runs() == 0 && s.wickets() == 0) {
            bullets.add(s.teamBatting() + " taiyaar hai 0/0 (0.0 ov) par innings " + s.innings()
                    + " ke liye — pehli gend ka intezaar!");
            if (s.targetRuns() != null && s.ballsRemaining() != null) {
                bullets.add("Target hai " + s.targetRuns() + " runs, aur " + s.ballsRemaining()
                        + " legal balls baaki hain chase mein.");
            } else {
                bullets.add("Abhi tak koi run ya wicket nahi aaya hai is innings mein.");
            }
            bullets.add("Khel shuru hote hi batting aur bowling ke top performers yahan dikhenge.");
            return List.copyOf(bullets);
        }

        // Bullet 1: Score / chase status in Hinglish
        if (s.innings() == 2 && s.targetRuns() != null) {
            if (s.runsNeeded() != null && s.runsNeeded() <= 0) {
                bullets.add(s.teamBatting() + " ne " + s.targetRuns() + " ka target haasil kar liya — "
                        + s.runs() + "/" + s.wickets() + " (" + s.overs() + " ov, CRR "
                        + String.format(Locale.ROOT, "%.2f", s.crr()) + ")!");
            } else {
                String rrrText = s.rrr() != null
                        ? ", RRR " + String.format(Locale.ROOT, "%.2f", s.rrr())
                        : "";
                bullets.add(s.teamBatting() + " hai " + s.runs() + "/" + s.wickets() + " (" + s.overs()
                        + " ov), jeet ke liye " + s.runsNeeded() + " runs chahiye " + s.ballsRemaining()
                        + " balls mein (CRR " + String.format(Locale.ROOT, "%.2f", s.crr()) + rrrText + ").");
            }
        } else {
            bullets.add(s.teamBatting() + " ka score hai " + s.runs() + "/" + s.wickets()
                    + " (" + s.overs() + " ov), run rate chal raha hai "
                    + String.format(Locale.ROOT, "%.2f", s.crr()) + ".");
        }

        // Bullet 2: Recent stretch momentum
        String rangeLabel = (s.last3OversRange() == null || s.last3OversRange().isBlank())
                ? "Pichhla stretch"
                : s.last3OversRange();
        bullets.add(rangeLabel + " mein aaye " + s.last3OversRuns() + " run"
                + (s.last3OversRuns() == 1 ? "" : "s") + " aur gire " + s.last3OversWickets()
                + " wicket" + (s.last3OversWickets() == 1 ? "" : "s") + ".");

        // Bullet 3: Top performers
        boolean hasBatter = s.topScorerName() != null && !s.topScorerName().isBlank();
        boolean hasBowler = s.bestBowlerName() != null && !s.bestBowlerName().isBlank();
        if (hasBatter && hasBowler) {
            bullets.add("Chamke hain " + s.topScorerName() + " (" + s.topScorerRuns() + " runs, "
                    + s.topScorerBalls() + "b) aur gendbaazi mein " + s.bestBowlerName() + " ("
                    + s.bestBowlerWickets() + "/" + s.bestBowlerRuns() + ", " + s.bestBowlerOvers() + " ov).");
        } else if (hasBatter) {
            bullets.add("Top scorer abhi tak: " + s.topScorerName() + " — " + s.topScorerRuns()
                    + " runs off " + s.topScorerBalls() + " balls.");
        } else if (hasBowler) {
            bullets.add("Sabse badhiya gendbaazi: " + s.bestBowlerName() + " ("
                    + s.bestBowlerWickets() + "/" + s.bestBowlerRuns() + ", " + s.bestBowlerOvers() + " ov).");
        } else {
            bullets.add("Batting aur bowling leaders kuch hi deliveries mein update honge.");
        }

        return List.copyOf(bullets);
    }
}
