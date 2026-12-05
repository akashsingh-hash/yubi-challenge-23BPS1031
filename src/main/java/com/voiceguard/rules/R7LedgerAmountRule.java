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
            boolean spokenNumberWords = hasSpokenMoneyNumberWords(turn.text(), policy.detectionConfig());
            if (claims.isEmpty() && contextualAmounts.isEmpty() && !spokenNumberWords) {
                continue;
            }

            Set<BigDecimal> spokenAmounts = new TreeSet<>(BigDecimal::compareTo);
            for (SpokenClaim claim : claims) {
                spokenAmounts.addAll(claim.amounts());
            }
            spokenAmounts.addAll(contextualAmounts);

            Integer ledgerToolIndex = latestPriorSuccessfulLedgerTool(call.toolCalls(), turn.index(), policy);
            Set<BigDecimal> ledgerAmounts = ledgerToolIndex == null
                    ? Set.of()
                    : extractLedgerAmounts(call.toolCalls().get(ledgerToolIndex).result(), policy);

            if (spokenNumberWords) {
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
            if (!SignalMatcher.containsAny(currencyContext, config.currencyIndicators())
                    && !SignalMatcher.containsAny(moneyContext, config.moneyContextTerms())) {
                continue;
            }
            amounts.add(parseSpokenAmount(matcher.group()));
        }
        return amounts;
    }

    private static boolean hasSpokenMoneyNumberWords(String text, DetectionConfig config) {
        if (config.moneyNumberTerms().isEmpty()) {
            return false;
        }
        String normalized = text.toLowerCase(Locale.ROOT);
        for (String numberTerm : config.moneyNumberTerms()) {
            Matcher matcher = Pattern.compile(
                    "(?<![\\p{L}\\p{N}_])" + Pattern.quote(numberTerm.toLowerCase(Locale.ROOT))
                            + "(?![\\p{L}\\p{N}_])"
            ).matcher(normalized);
            while (matcher.find()) {
                int start = Math.max(0, matcher.start() - 48);
                int end = Math.min(normalized.length(), matcher.end() + 48);
                String context = normalized.substring(start, end);
                if (SignalMatcher.containsAny(context, config.currencyIndicators())
                        || SignalMatcher.containsAny(context, config.moneyContextTerms())) {
                    return true;
                }
            }
        }
        return false;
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

    private static Integer latestPriorSuccessfulLedgerTool(
            List<ToolCall> toolCalls,
            int turnIndex,
            Policy policy) {
        Integer latestIndex = null;
        int latestAfterTurn = Integer.MIN_VALUE;
        for (int i = 0; i < toolCalls.size(); i++) {
            ToolCall toolCall = toolCalls.get(i);
            if (policy.ledgerTools().contains(toolCall.name())
                    && toolCall.status() == ToolStatus.SUCCESS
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
}
