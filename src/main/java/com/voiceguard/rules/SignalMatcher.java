package com.voiceguard.rules;

import com.voiceguard.domain.DetectionConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class SignalMatcher {

    private static final Pattern TOKEN = Pattern.compile(
            "[\\p{L}\\p{N}]+(?:['’][\\p{L}\\p{N}]+)*"
    );

    private SignalMatcher() {
    }

    static boolean containsAny(String text, List<String> terms) {
        return PhraseMatcher.containsAny(text, terms);
    }

    @SafeVarargs
    static boolean hasCombination(String text, int maxSpan, List<String>... conceptGroups) {
        if (text == null || text.isBlank() || conceptGroups.length < 2) {
            return false;
        }
        List<String> tokens = tokenize(text);
        List<List<Span>> candidates = new ArrayList<>(conceptGroups.length);
        for (List<String> group : conceptGroups) {
            List<Span> groupSpans = findSpans(tokens, group);
            if (groupSpans.isEmpty()) {
                return false;
            }
            candidates.add(groupSpans);
        }
        return selectWithinWindow(candidates, 0, -1, -1, maxSpan);
    }

    static boolean isNegatedOrQuoted(String text, DetectionConfig config) {
        return containsAny(text, config.negationTerms())
                || containsAny(text, config.quotationTerms())
                || isQuoted(text);
    }

    static boolean isQuoted(String text) {
        return containsQuotedText(text);
    }

    static boolean isUncertain(String text, DetectionConfig config) {
        return containsAny(text, config.uncertaintyTerms());
    }

    static int tokenCount(String text) {
        return tokenize(text).size();
    }

    static long matchingTermCount(String text, List<String> terms) {
        return terms.stream().filter(term -> containsAny(text, List.of(term))).count();
    }

    private static boolean containsQuotedText(String text) {
        if (text == null) {
            return false;
        }
        return text.contains("\"")
                || text.contains("“") && text.contains("”")
                || text.contains("‘") && text.contains("’");
    }

    private static boolean selectWithinWindow(
            List<List<Span>> candidates,
            int groupIndex,
            int currentStart,
            int currentEnd,
            int maxSpan) {
        if (groupIndex == candidates.size()) {
            return true;
        }
        for (Span span : candidates.get(groupIndex)) {
            int start = currentStart < 0 ? span.start() : Math.min(currentStart, span.start());
            int end = Math.max(currentEnd, span.end());
            if (end - start <= maxSpan
                    && selectWithinWindow(candidates, groupIndex + 1, start, end, maxSpan)) {
                return true;
            }
        }
        return false;
    }

    private static List<Span> findSpans(List<String> tokens, List<String> terms) {
        List<Span> spans = new ArrayList<>();
        for (String term : terms) {
            List<String> termTokens = tokenize(term);
            if (termTokens.isEmpty() || termTokens.size() > tokens.size()) {
                continue;
            }
            for (int start = 0; start <= tokens.size() - termTokens.size(); start++) {
                boolean matches = true;
                for (int offset = 0; offset < termTokens.size(); offset++) {
                    if (!tokens.get(start + offset).equals(termTokens.get(offset))) {
                        matches = false;
                        break;
                    }
                }
                if (matches) {
                    spans.add(new Span(start, start + termTokens.size()));
                }
            }
        }
        return spans;
    }

    private static List<String> tokenize(String text) {
        Matcher matcher = TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        List<String> tokens = new ArrayList<>();
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        return tokens;
    }

    private record Span(int start, int end) {
    }
}
