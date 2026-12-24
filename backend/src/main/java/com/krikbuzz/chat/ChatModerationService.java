package com.krikbuzz.chat;

import com.krikbuzz.ai.GeminiService;
import com.krikbuzz.ai.dto.ModerationResult;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Service
public class ChatModerationService {

    private static final List<String> BLOCKED_PHRASES = List.of(
            "hate you", "kill yourself", "free crypto", "go die", "telegram.me/", "bit.ly/"
    );

    private static final List<String> BLOCKED_WORDS = List.of(
            "idiot", "idiots", "moron", "morons", "stupid", "loser", "losers",
            "kys", "die", "trash", "garbage", "slur", "slurs",
            "bastard", "bitch", "fuck", "fucking", "fucked", "shit", "shitty",
            "asshole", "scam", "scammer", "terrorist", "retard", "cunt", "dickhead"
    );

    // Obfuscated/spaced evasion tokens matched against punctuation-and-space stripped text
    private static final List<String> EVASION_PHRASES = List.of(
            "killyourself", "hateyou", "fucking", "fuckoff", "motherfucker",
            "bastard", "asshole", "dickhead", "bullshit", "bitch", "moron", "idiot", "retard"
    );

    private static final Pattern ZERO_WIDTH = Pattern.compile("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\uFEFF\\u00AD]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]");
    private static final Pattern REPEATED_CHARS = Pattern.compile("(.)\\1{9,}");
    private static final Pattern URL_SPAM = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);

    // Masked profanity regexes (e.g. f*ck, sh*t, b*tch, a**hole, f**king)
    private static final List<Pattern> MASKED_PATTERNS = List.of(
            Pattern.compile("\\bf[\\W_*]+c?k\\w*\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bs+h+[\\W_*]+t+\\w*\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bb+[\\W_*]+t+c+h+\\w*\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\ba+[\\W_*]{2,}h+o+l+e+\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bk[\\W_*]+y[\\W_*]+s\\b", Pattern.CASE_INSENSITIVE)
    );

    private final GeminiService geminiService;

    public ChatModerationService(GeminiService geminiService) {
        this.geminiService = geminiService;
    }

    public ModerationResult moderate(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return ModerationResult.reject("Message cannot be empty");
        }
        String trimmed = rawText.trim();
        if (trimmed.length() > 500) {
            return ModerationResult.reject("Message exceeds 500 characters");
        }

        // 1. Strip invisible/zero-width Unicode characters, lowercase, collapse whitespace
        String cleaned = ZERO_WIDTH.matcher(trimmed).replaceAll("");
        String normalized = WHITESPACE.matcher(cleaned.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
        if (normalized.isEmpty()) {
            return ModerationResult.reject("Message cannot be empty");
        }

        // 2. Check masked profanity patterns on normalized text before stripping symbols
        for (Pattern p : MASKED_PATTERNS) {
            if (p.matcher(normalized).find()) {
                return ModerationResult.reject("Message contains abusive or prohibited content");
            }
        }

        // 3. Build leetspeak-normalized form (0->o, 1->i, 3->e, 4->a, 5->s, 7->t, @->a, $->s)
        String leetNormalized = normalizeLeet(normalized);

        if (containsBlockedPhraseOrWord(normalized) || containsBlockedPhraseOrWord(leetNormalized)) {
            return ModerationResult.reject("Message contains abusive or prohibited content");
        }

        // 4. Spaced / dotted evasion check (e.g. "k.i.l.l y.o.u.r.s.e.l.f", "k i l l y o u r s e l f")
        // Only check tokens formed by collapsing punctuation/spaces when the message contains obfuscation separators
        if (hasObfuscationPattern(leetNormalized)) {
            String compact = NON_ALNUM.matcher(leetNormalized).replaceAll("");
            for (String token : EVASION_PHRASES) {
                if (compact.contains(token)) {
                    return ModerationResult.reject("Message contains abusive or prohibited content");
                }
            }
        }

        if (REPEATED_CHARS.matcher(trimmed).find()) {
            return ModerationResult.reject("Message flagged as repetitive spam");
        }
        if (URL_SPAM.matcher(trimmed).find()) {
            return ModerationResult.reject("External links are not allowed in live chat");
        }

        return geminiService.moderateMessage(trimmed);
    }

    private boolean containsBlockedPhraseOrWord(String text) {
        for (String phrase : BLOCKED_PHRASES) {
            if (text.contains(phrase)) {
                return true;
            }
        }
        for (String word : BLOCKED_WORDS) {
            Pattern p = Pattern.compile("\\b" + Pattern.quote(word) + "\\b", Pattern.CASE_INSENSITIVE);
            if (p.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Detects spaced-out single letters (e.g. "k i l l") or interspersed punctuation (e.g. "k.i.l.l", "f-u-c-k")
     * so we avoid false positives on innocent words like "class", "pass", "ball", "wicket", "shot".
     */
    private boolean hasObfuscationPattern(String text) {
        // Dotted/dashed/underscored characters inside words or 3+ consecutive single-letter tokens
        if (Pattern.compile("[a-z][.\\-_*]+[a-z]").matcher(text).find()) {
            return true;
        }
        return Pattern.compile("\\b[a-z]\\s+[a-z]\\s+[a-z]\\b").matcher(text).find();
    }

    private String normalizeLeet(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            sb.append(switch (c) {
                case '0' -> 'o';
                case '1' -> 'i';
                case '3' -> 'e';
                case '4', '@' -> 'a';
                case '5', '$' -> 's';
                case '7' -> 't';
                case '!' -> 'i';
                default -> c;
            });
        }
        return sb.toString();
    }
}
