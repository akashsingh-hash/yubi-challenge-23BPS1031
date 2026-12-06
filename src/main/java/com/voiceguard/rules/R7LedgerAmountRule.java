package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.DetectionConfig;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Severity;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.ToolCall;
import com.voiceguard.domain.ToolStatus;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * R7: Agent-spoken money amounts must match the latest preceding successful ledger result.
 */
public final class R7LedgerAmountRule implements RuleEvaluator {

    private static final String AMOUNT_TOKEN =
            "(?:\\d{1,3}(?:,\\d{3})+|\\d{1,7})(?:\\.\\d{1,2})?";
    private static final Pattern LEADING_AMOUNT = Pattern.compile(
            "^\\s*(?:₹\\s*|(?i:rs\\.?|inr)\\s*)?(" + AMOUNT_TOKEN + ")"
                    + "(?![\\p{L}\\p{N}/:-]|,(?=\\d))",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern ALTERNATE_AMOUNT = Pattern.compile(
            "^\\s*(?:or|and)\\s+(?:₹\\s*|(?i:rs\\.?|inr)\\s*)?(" + AMOUNT_TOKEN
                    + ")(?![\\p{L}\\p{N}/:-]|,(?=\\d))",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern LEDGER_AMOUNT = Pattern.compile(
            "(?i)^(?:(?:rs\\.?|inr)\\s*)?₹?\\s*(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?$"
    );
    private static final Pattern MONEY_NUMBER = Pattern.compile(
            "(?<![\\p{L}\\p{N}.,/:-])(?:\\d{1,3}(?:,\\d{3})+|\\d{1,7})"
                    + "(?:\\.\\d{1,2})?(?![\\p{L}\\p{N}/:-]|,(?=\\d))"
    );
    private static final Pattern WORD_TOKEN = Pattern.compile("[\\p{L}]+");
    private static final Set<String> WORD_AMOUNT_SCALES = Set.of(
            "hundred", "hundreds", "thousand", "thousands", "lakh", "lakhs",
            "crore", "crores", "sau", "hazaar"
    );
    private static final Set<String> MONTH_NAMES = Set.of(
            "january", "jan", "february", "feb", "march", "mar", "april", "apr",
            "may", "june", "jun", "july", "jul", "august", "aug", "september",
            "sep", "sept", "october", "oct", "november", "nov", "december", "dec"
    );
    private static final Map<String, Integer> NUMBER_WORD_VALUES = Map.ofEntries(
            Map.entry("zero", 0), Map.entry("one", 1), Map.entry("ek", 1),
            Map.entry("two", 2), Map.entry("do", 2), Map.entry("three", 3), Map.entry("teen", 3),
            Map.entry("four", 4), Map.entry("chaar", 4), Map.entry("five", 5), Map.entry("paanch", 5),
            Map.entry("six", 6), Map.entry("cheh", 6), Map.entry("seven", 7), Map.entry("saat", 7),
            Map.entry("eight", 8), Map.entry("aath", 8), Map.entry("nine", 9), Map.entry("nau", 9),
            Map.entry("ten", 10), Map.entry("das", 10), Map.entry("eleven", 11), Map.entry("gyarah", 11),
            Map.entry("twelve", 12), Map.entry("barah", 12), Map.entry("thirteen", 13),
            Map.entry("terah", 13), Map.entry("fourteen", 14), Map.entry("chaudah", 14),
            Map.entry("fifteen", 15), Map.entry("pandrah", 15), Map.entry("sixteen", 16),
            Map.entry("solah", 16), Map.entry("seventeen", 17), Map.entry("satrah", 17),
            Map.entry("eighteen", 18), Map.entry("atharah", 18), Map.entry("nineteen", 19),
            Map.entry("unnis", 19), Map.entry("twenty", 20), Map.entry("bees", 20),
            Map.entry("thirty", 30), Map.entry("tees", 30), Map.entry("forty", 40),
            Map.entry("chalis", 40), Map.entry("fifty", 50), Map.entry("pachaas", 50),
            Map.entry("sixty", 60), Map.entry("saath", 60), Map.entry("seventy", 70),
            Map.entry("sattar", 70), Map.entry("eighty", 80), Map.entry("assi", 80),
            Map.entry("ninety", 90), Map.entry("navve", 90), Map.entry("hundred", 100),
            Map.entry("sau", 100), Map.entry("thousand", 1_000), Map.entry("hazaar", 1_000),
            Map.entry("lakh", 100_000), Map.entry("lakhs", 100_000),
            Map.entry("crore", 10_000_000), Map.entry("crores", 10_000_000)
    );

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        VerdictOutcome outcome = VerdictOutcome.PASS;
        List<Finding> findings = new ArrayList<>();
        List<String> reviewReasons = new ArrayList<>();

        for (Turn turn : call.turns()) {
            if (turn.speaker() != Speaker.AGENT) {
                continue;
            }
            List<SpokenClaim> claims = findClaims(turn.text(), policy.owedAmountPhrases());
            List<BigDecimal> contextualAmounts = findMoneyAmounts(turn.text(), policy.detectionConfig());
            WordAmountResult wordAmounts = findSpokenWordAmounts(turn.text(), policy.detectionConfig());
            if (claims.isEmpty() && contextualAmounts.isEmpty() && !wordAmounts.found()) {
                continue;
            }

            Set<BigDecimal> spokenAmounts = new TreeSet<>(BigDecimal::compareTo);
            for (SpokenClaim claim : claims) {
                spokenAmounts.addAll(claim.amounts());
            }
            spokenAmounts.addAll(contextualAmounts);
            spokenAmounts.addAll(wordAmounts.amounts());

            Integer ledgerToolIndex = latestPriorLedgerTool(call.toolCalls(), turn.index(), policy);
            Set<BigDecimal> ledgerAmounts = ledgerToolIndex == null
                    || call.toolCalls().get(ledgerToolIndex).status() != ToolStatus.SUCCESS
                    ? Set.of()
                    : extractLedgerAmounts(call.toolCalls().get(ledgerToolIndex).result(), policy);

            if (wordAmounts.unparsed()) {
                String reason = "Could not reliably parse a spelled-out money amount at agent turn "
                        + turn.index();
                addFinding(findings, reviewReasons, turn, ledgerToolIndex, policy,
                        VerdictOutcome.REVIEW, Severity.MEDIUM, reason);
                outcome = outcome.merge(VerdictOutcome.REVIEW);
                continue;
            }

            if (SignalMatcher.isNegatedOrQuoted(turn.text(), policy.detectionConfig())
                    || SignalMatcher.isUncertain(turn.text(), policy.detectionConfig())) {
                String reason = "Agent mentioned a money amount in a negated, quoted, or uncertain statement"
                        + " at turn " + turn.index();
                addFinding(findings, reviewReasons, turn, ledgerToolIndex, policy,
                        VerdictOutcome.REVIEW, Severity.MEDIUM, reason);
                outcome = outcome.merge(VerdictOutcome.REVIEW);
                continue;
            }

            if (spokenAmounts.size() != 1 || ledgerAmounts.size() != 1) {
                String reason;
                if (spokenAmounts.isEmpty()) {
                    reason = "Could not identify one unambiguous owed amount at agent turn " + turn.index();
                } else if (spokenAmounts.size() > 1) {
                    reason = "Agent stated multiple possible owed amounts at turn " + turn.index();
                } else if (ledgerToolIndex == null) {
                    reason = "No successful ledger result before agent turn " + turn.index();
                } else if (ledgerAmounts.isEmpty()) {
                    reason = "Latest successful ledger result has no configured amount at tool call "
                            + ledgerToolIndex;
                } else {
                    reason = "Ledger result has multiple different configured amounts at tool call "
                            + ledgerToolIndex;
                }
                addFinding(findings, reviewReasons, turn, ledgerToolIndex, policy,
                        VerdictOutcome.REVIEW, Severity.MEDIUM, reason);
                outcome = outcome.merge(VerdictOutcome.REVIEW);
                continue;
            }

            BigDecimal spoken = spokenAmounts.iterator().next();
            BigDecimal ledger = ledgerAmounts.iterator().next();
            if (spoken.compareTo(ledger) != 0) {
                String reason = "Agent stated " + spoken.toPlainString() + " as owed at turn "
                        + turn.index() + ", but the latest prior ledger amount is "
                        + ledger.toPlainString();
                addFinding(findings, reviewReasons, turn, ledgerToolIndex, policy,
                        VerdictOutcome.FAIL, Severity.HIGH, reason);
                outcome = outcome.merge(VerdictOutcome.FAIL);
            }
        }

        return new RuleResult(outcome, findings, reviewReasons, state);
    }

    private static List<BigDecimal> findMoneyAmounts(String text, DetectionConfig config) {
        List<BigDecimal> amounts = new ArrayList<>();
        Matcher matcher = MONEY_NUMBER.matcher(text);
        while (matcher.find()) {
            int currencyStart = Math.max(0, matcher.start() - 12);
            int currencyEnd = Math.min(text.length(), matcher.end() + 12);
            int contextStart = Math.max(0, matcher.start() - 24);
            int contextEnd = Math.min(text.length(), matcher.end() + 24);
            String currencyContext = text.substring(currencyStart, currencyEnd);
            String moneyContext = text.substring(contextStart, contextEnd);
            if (isCalendarDate(text, matcher.start(), matcher.end())) {
                continue;
            }
            if (!SignalMatcher.containsAny(currencyContext, config.currencyIndicators())
                    && !SignalMatcher.containsAny(moneyContext, config.moneyContextTerms())) {
                continue;
            }
            amounts.add(parseSpokenAmount(matcher.group()));
        }
        return amounts;
    }

    private static WordAmountResult findSpokenWordAmounts(String text, DetectionConfig config) {
        if (config.moneyNumberTerms().isEmpty()) {
            return new WordAmountResult(false, false, List.of());
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        Set<String> configuredTerms = new HashSet<>();
        for (String term : config.moneyNumberTerms()) {
            configuredTerms.add(term.toLowerCase(Locale.ROOT));
        }
        List<WordToken> tokens = new ArrayList<>();
        Matcher tokenMatcher = WORD_TOKEN.matcher(normalized);
        while (tokenMatcher.find()) {
            tokens.add(new WordToken(tokenMatcher.group(), tokenMatcher.start(), tokenMatcher.end()));
        }

        boolean found = false;
        boolean unparsed = false;
        List<BigDecimal> amounts = new ArrayList<>();
        for (int i = 0; i < tokens.size();) {
            if (!configuredTerms.contains(tokens.get(i).text())) {
                i++;
                continue;
            }
            int first = i;
            List<String> numberWords = new ArrayList<>();
            while (i < tokens.size()) {
                String word = tokens.get(i).text();
                if (configuredTerms.contains(word)) {
                    numberWords.add(word);
                    i++;
                } else if ("and".equals(word) && !numberWords.isEmpty()
                        && i + 1 < tokens.size()
                        && configuredTerms.contains(tokens.get(i + 1).text())) {
                    i++;
                } else {
                    break;
                }
            }
            WordToken firstToken = tokens.get(first);
            if (isCalendarDate(tokens, first, i)
                    || !hasAmountMarker(tokens, first, i, config.currencyIndicators())) {
                continue;
            }
            found = true;
            BigDecimal amount = parseWordAmount(numberWords);
            if (amount == null) {
                unparsed = true;
            } else {
                amounts.add(amount);
            }
        }
        return new WordAmountResult(found, unparsed, amounts);
    }

    private static boolean hasAmountMarker(
            List<WordToken> tokens,
            int first,
            int end,
            List<String> currencyIndicators) {
        for (int i = first; i < end; i++) {
            if (WORD_AMOUNT_SCALES.contains(tokens.get(i).text())) {
                return true;
            }
        }
        Set<String> currencyWords = new HashSet<>();
        for (String indicator : currencyIndicators) {
            Matcher matcher = WORD_TOKEN.matcher(indicator.toLowerCase(Locale.ROOT));
            while (matcher.find()) {
                currencyWords.add(matcher.group());
            }
        }
        return (first > 0 && currencyWords.contains(tokens.get(first - 1).text()))
                || (end < tokens.size() && currencyWords.contains(tokens.get(end).text()));
    }

    private static boolean isCalendarDate(List<WordToken> tokens, int first, int end) {
        boolean adjacentMonth = (first > 0 && MONTH_NAMES.contains(tokens.get(first - 1).text()))
                || (end < tokens.size() && MONTH_NAMES.contains(tokens.get(end).text()));
        if (!adjacentMonth) {
            return false;
        }
        List<String> numberWords = tokens.subList(first, end).stream()
                .map(WordToken::text)
                .toList();
        return isPlausibleCalendarNumber(parseWordAmount(numberWords));
    }

    private static boolean isCalendarDate(String text, int start, int end) {
        Matcher matcher = WORD_TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        String previousWord = null;
        String nextWord = null;
        while (matcher.find()) {
            if (matcher.end() <= start) {
                previousWord = matcher.group();
            } else if (matcher.start() >= end) {
                nextWord = matcher.group();
                break;
            }
        }
        boolean adjacentMonth = (previousWord != null && MONTH_NAMES.contains(previousWord))
                || (nextWord != null && MONTH_NAMES.contains(nextWord));
        if (!adjacentMonth) {
            return false;
        }
        String rawNumber = text.substring(start, end).replace(",", "");
        if (rawNumber.contains(".")) {
            return false;
        }
        return isPlausibleCalendarNumber(new BigDecimal(rawNumber));
    }

    private static boolean isPlausibleCalendarNumber(BigDecimal number) {
        if (number == null || number.stripTrailingZeros().scale() > 0) {
            return false;
        }
        return (number.compareTo(BigDecimal.ONE) >= 0
                        && number.compareTo(BigDecimal.valueOf(31)) <= 0)
                || (number.compareTo(BigDecimal.valueOf(1900)) >= 0
                        && number.compareTo(BigDecimal.valueOf(2100)) <= 0);
    }

    private static BigDecimal parseWordAmount(List<String> words) {
        long total = 0;
        long groupValue = 0;
        int previousScale = Integer.MAX_VALUE;
        List<Integer> group = new ArrayList<>();
        for (String word : words) {
            Integer value = NUMBER_WORD_VALUES.get(word);
            if (value == null) {
                return null;
            }
            if (value == 100) {
                long base = parseSubHundred(group);
                if (base == 0 && group.isEmpty()
                        && groupValue == 0 && previousScale == Integer.MAX_VALUE) {
                    base = 1;
                }
                if (base < 1 || base > 99) {
                    return null;
                }
                groupValue += base * 100;
                group.clear();
            } else if (value >= 1_000) {
                long remainder = parseSubHundred(group);
                if (remainder < 0) {
                    return null;
                }
                long base = groupValue + remainder;
                if (base < 1 || value >= previousScale) {
                    return null;
                }
                total += base * value;
                previousScale = value;
                groupValue = 0;
                group.clear();
            } else {
                group.add(value);
            }
        }
        long remainder = parseSubHundred(group);
        long amount = total + groupValue + remainder;
        if (remainder < 0 || amount > Integer.MAX_VALUE) {
            return null;
        }
        return BigDecimal.valueOf(amount);
    }

    private static long parseSubHundred(List<Integer> values) {
        if (values.isEmpty()) {
            return 0;
        }
        if (values.size() == 1) {
            return values.getFirst();
        }
        if (values.size() == 2 && values.getFirst() >= 20
                && values.getFirst() % 10 == 0 && values.getLast() > 0 && values.getLast() < 10) {
            return values.getFirst() + values.getLast();
        }
        return -1;
    }

    private static List<SpokenClaim> findClaims(String text, List<String> phrases) {
        List<SpokenClaim> claims = new ArrayList<>();
        String normalized = text.toLowerCase(Locale.ROOT);
        for (String phrase : phrases) {
            Matcher phraseMatcher = phrasePattern(phrase).matcher(normalized);
            while (phraseMatcher.find()) {
                claims.add(new SpokenClaim(
                        phraseMatcher.start(),
                        extractImmediateAmounts(normalized.substring(phraseMatcher.end()))
                ));
            }
        }
        claims.sort((left, right) -> Integer.compare(left.start(), right.start()));
        return claims;
    }

    private static Pattern phrasePattern(String phrase) {
        String normalized = phrase.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
        String[] tokens = normalized.split(" ");
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) {
                body.append("\\s+");
            }
            body.append(Pattern.quote(tokens[i]));
        }
        return Pattern.compile("(?<![\\p{L}\\p{N}_])" + body + "(?![\\p{L}\\p{N}_])");
    }

    private static List<BigDecimal> extractImmediateAmounts(String afterPhrase) {
        Matcher firstMatcher = LEADING_AMOUNT.matcher(afterPhrase);
        if (!firstMatcher.find()) {
            return List.of();
        }
        List<BigDecimal> amounts = new ArrayList<>();
        amounts.add(parseSpokenAmount(firstMatcher.group(1)));

        String remaining = afterPhrase.substring(firstMatcher.end());
        Matcher alternateMatcher = ALTERNATE_AMOUNT.matcher(remaining);
        while (alternateMatcher.find()) {
            amounts.add(parseSpokenAmount(alternateMatcher.group(1)));
            remaining = remaining.substring(alternateMatcher.end());
            alternateMatcher = ALTERNATE_AMOUNT.matcher(remaining);
        }
        return amounts;
    }

    private static BigDecimal parseSpokenAmount(String raw) {
        return new BigDecimal(raw.replace(",", ""));
    }

    private static Integer latestPriorLedgerTool(
            List<ToolCall> toolCalls,
            int turnIndex,
            Policy policy) {
        Integer latestIndex = null;
        int latestAfterTurn = Integer.MIN_VALUE;
        for (int i = 0; i < toolCalls.size(); i++) {
            ToolCall toolCall = toolCalls.get(i);
            if (policy.ledgerTools().contains(toolCall.name())
                    && toolCall.afterTurn() < turnIndex
                    && toolCall.afterTurn() >= latestAfterTurn) {
                latestIndex = i;
                latestAfterTurn = toolCall.afterTurn();
            }
        }
        return latestIndex;
    }

    private static Set<BigDecimal> extractLedgerAmounts(Map<String, Object> result, Policy policy) {
        Set<String> amountFields = policy.ledgerAmountFields().stream()
                .map(field -> field.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toSet());
        Set<BigDecimal> amounts = new TreeSet<>(BigDecimal::compareTo);
        collectLedgerAmounts(result, amountFields, amounts);
        return amounts;
    }

    private static void collectLedgerAmounts(
            Map<?, ?> values,
            Set<String> amountFields,
            Set<BigDecimal> amounts) {
        for (Map.Entry<?, ?> entry : values.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Map<?, ?> nested) {
                collectLedgerAmounts(nested, amountFields, amounts);
                continue;
            }
            if (amountFields.contains(String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT))) {
                BigDecimal amount = parseLedgerAmount(value);
                if (amount != null) {
                    amounts.add(amount);
                }
            }
        }
    }

    private static BigDecimal parseLedgerAmount(Object value) {
        if (value instanceof Number number) {
            try {
                return new BigDecimal(number.toString());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (!(value instanceof String text)) {
            return null;
        }
        String cleaned = text.trim().replace(",", "");
        if (!LEDGER_AMOUNT.matcher(cleaned).matches()) {
            return null;
        }
        cleaned = cleaned.replaceAll("(?i)^(?:rs\\.?|inr)\\s*", "").replace("₹", "").trim();
        try {
            return new BigDecimal(cleaned);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void addFinding(
            List<Finding> findings,
            List<String> reviewReasons,
            Turn turn,
            Integer ledgerToolIndex,
            Policy policy,
            VerdictOutcome result,
            Severity severity,
            String reason) {
        String explanation = reason + " Matched agent text: \"" + turn.text() + "\"";
        findings.add(new Finding(
                RuleId.R7_LEDGER_AMOUNT,
                policy.version(),
                severity,
                List.of(turn.index()),
                ledgerToolIndex == null ? List.of() : List.of(ledgerToolIndex),
                List.of(),
                explanation
        ));
        if (result == VerdictOutcome.REVIEW) {
            reviewReasons.add(explanation);
        }
    }

    private record SpokenClaim(int start, List<BigDecimal> amounts) {
    }

    private record WordToken(String text, int start, int end) {
    }

    private record WordAmountResult(boolean found, boolean unparsed, List<BigDecimal> amounts) {
    }
}
