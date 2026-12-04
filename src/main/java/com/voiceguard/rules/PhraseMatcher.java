package com.voiceguard.rules;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Shared boundary-aware phrase matching utilities driven by policy phrase lists.
 */
final class PhraseMatcher {

    private PhraseMatcher() {
    }

    static boolean containsAny(String text, List<String> phrases) {
        if (text == null || text.isBlank() || phrases.isEmpty()) {
            return false;
        }
        String normalizedText = normalize(text);
        for (String phrase : phrases) {
            if (compilePhrasePattern(phrase).matcher(normalizedText).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Masks out all occurrences of {@code excludedPhrases} before checking target phrases,
     * preventing negation phrases like "don't stop calling" from matching "stop calling".
     */
    static String stripPhrases(String text, List<String> excludedPhrases) {
        if (text == null || text.isBlank() || excludedPhrases.isEmpty()) {
            return text == null ? "" : normalize(text);
        }
        String current = normalize(text);
        for (String phrase : excludedPhrases) {
            current = compilePhrasePattern(phrase).matcher(current).replaceAll(" ");
        }
        return normalize(current);
    }

    private static String normalize(String input) {
        return input.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }

    private static Pattern compilePhrasePattern(String phrase) {
        String normalizedPhrase = normalize(phrase);
        String[] tokens = normalizedPhrase.split(" ");
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) {
                body.append("\\s+");
            }
            body.append(Pattern.quote(tokens[i]));
        }
        String prefix = startsWithWordChar(normalizedPhrase) ? "(?<![\\p{L}\\p{N}_])" : "";
        String suffix = endsWithWordChar(normalizedPhrase) ? "(?![\\p{L}\\p{N}_])" : "";
        return Pattern.compile(prefix + body + suffix);
    }

    private static boolean startsWithWordChar(String s) {
        if (s.isEmpty()) {
            return false;
        }
        int cp = s.codePointAt(0);
        return Character.isLetterOrDigit(cp) || cp == '_';
    }

    private static boolean endsWithWordChar(String s) {
        if (s.isEmpty()) {
            return false;
        }
        int cp = s.codePointBefore(s.length());
        return Character.isLetterOrDigit(cp) || cp == '_';
    }
}
