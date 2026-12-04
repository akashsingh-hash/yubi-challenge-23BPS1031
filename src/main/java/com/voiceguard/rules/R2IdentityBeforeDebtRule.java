package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * R2: Identity must be verified by a successful tool result (explicitly {@code verified: true})
 * before any debt detail (phrase or ledger tool amount) is spoken.
 */
public final class R2IdentityBeforeDebtRule implements RuleEvaluator {

    private static final Pattern NUMBER_TOKEN =
            Pattern.compile("(?<![\\p{L}\\p{N}.-])\\d[\\d,]*(?:\\.\\d+)?(?![\\p{L}\\p{N}-])");

    private static final List<String> AMOUNT_KEY_HINTS = List.of(
            "amount", "balance", "emi", "due", "overdue", "principal",
            "payable", "outstanding", "installment", "penalty", "fee", "bakaya", "kisht", "qist"
    );

    private static final Set<String> NON_AMOUNT_KEYS = Set.of(
            "id", "account_id", "loan_id", "call_id", "borrower_id", "lender_id",
            "status", "code", "count", "attempts", "turn", "after_turn"
    );

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        int verifiedAfterTurn = Integer.MAX_VALUE;
        List<ToolCall> toolCalls = call.toolCalls();
        for (ToolCall tc : toolCalls) {
            if (isSuccessfulVerification(tc, policy)) {
                verifiedAfterTurn = Math.min(verifiedAfterTurn, tc.afterTurn());
            }
        }

        List<LedgerAmount> ledgerAmounts = extractLedgerAmounts(toolCalls);
        List<Integer> violatingTurns = new ArrayList<>();
        Set<Integer> matchedLedgerToolIndexes = new LinkedHashSet<>();

        for (Turn turn : call.turns()) {
            if (turn.speaker() != Speaker.AGENT || turn.index() > verifiedAfterTurn) {
                continue;
            }
            boolean phraseMatch = PhraseMatcher.containsAny(turn.text(), policy.debtDetailPhrases());
            List<Integer> matchedLedgerTools = findMatchingLedgerToolIndexes(turn, ledgerAmounts);
            if (phraseMatch || !matchedLedgerTools.isEmpty()) {
                violatingTurns.add(turn.index());
                matchedLedgerToolIndexes.addAll(matchedLedgerTools);
            }
        }

        if (violatingTurns.isEmpty()) {
            return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), state);
        }

        int lastViolatingTurn = violatingTurns.getLast();
        Set<Integer> toolEvidence = new LinkedHashSet<>(matchedLedgerToolIndexes);
        for (int i = 0; i < toolCalls.size(); i++) {
            ToolCall tc = toolCalls.get(i);
            if (policy.identityVerificationTools().contains(tc.name())
                    && !isSuccessfulVerification(tc, policy)
                    && tc.afterTurn() <= lastViolatingTurn) {
                toolEvidence.add(i);
            }
        }

        Finding finding = new Finding(
                RuleId.R2_IDENTITY_BEFORE_DEBT,
                policy.version(),
                Severity.HIGH,
                violatingTurns,
                List.copyOf(toolEvidence),
                List.of(),
                "Debt detail spoken before successful identity verification at agent turn(s) " + violatingTurns
        );
        return new RuleResult(VerdictOutcome.FAIL, List.of(finding), List.of(), state);
    }

    private static boolean isSuccessfulVerification(ToolCall tc, Policy policy) {
        return policy.identityVerificationTools().contains(tc.name())
                && tc.status() == ToolStatus.SUCCESS
                && Boolean.TRUE.equals(tc.result().get("verified"));
    }

    private static List<LedgerAmount> extractLedgerAmounts(List<ToolCall> toolCalls) {
        List<LedgerAmount> extracted = new ArrayList<>();
        for (int i = 0; i < toolCalls.size(); i++) {
            ToolCall tc = toolCalls.get(i);
            if (tc.status() != ToolStatus.SUCCESS || tc.result().isEmpty()) {
                continue;
            }
            boolean isLedgerNamed = tc.name().toLowerCase(Locale.ROOT).contains("ledger");
            collectAmountsFromMap(i, tc.afterTurn(), tc.result(), isLedgerNamed, extracted);
        }
        return extracted;
    }

    private static void collectAmountsFromMap(
            int toolIndex,
            int afterTurn,
            Map<?, ?> map,
            boolean isLedgerNamed,
            List<LedgerAmount> out) {
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT);
            Object val = entry.getValue();
            if (val instanceof Map<?, ?> nestedMap) {
                collectAmountsFromMap(toolIndex, afterTurn, nestedMap, isLedgerNamed, out);
                continue;
            }
            if (NON_AMOUNT_KEYS.contains(key)) {
                continue;
            }
            if (isLedgerNamed || hasAmountHint(key)) {
                BigDecimal amount = parsePositiveDecimal(val);
                if (amount != null) {
                    out.add(new LedgerAmount(toolIndex, afterTurn, amount));
                }
            }
        }
    }

    private static boolean hasAmountHint(String key) {
        for (String hint : AMOUNT_KEY_HINTS) {
            if (key.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    private static BigDecimal parsePositiveDecimal(Object value) {
        BigDecimal parsed = null;
        if (value instanceof Number num) {
            parsed = new BigDecimal(num.toString());
        } else if (value instanceof String s && !s.isBlank()) {
            String cleaned = s.trim().replace(",", "");
            if (cleaned.matches("\\d+(?:\\.\\d+)?")) {
                parsed = new BigDecimal(cleaned);
            }
        }
        if (parsed != null && parsed.compareTo(BigDecimal.ZERO) > 0) {
            return parsed;
        }
        return null;
    }

    private static List<Integer> findMatchingLedgerToolIndexes(Turn turn, List<LedgerAmount> ledgerAmounts) {
        if (ledgerAmounts.isEmpty() || turn.text().isBlank()) {
            return List.of();
        }
        List<BigDecimal> spokenNumbers = extractSpokenNumbers(turn.text());
        if (spokenNumbers.isEmpty()) {
            return List.of();
        }
        List<Integer> matchedTools = new ArrayList<>();
        for (LedgerAmount la : ledgerAmounts) {
            if (la.afterTurn() >= turn.index()) {
                continue;
            }
            for (BigDecimal spoken : spokenNumbers) {
                if (spoken.compareTo(la.amount()) == 0) {
                    matchedTools.add(la.toolIndex());
                    break;
                }
            }
        }
        return matchedTools;
    }

    private static List<BigDecimal> extractSpokenNumbers(String text) {
        List<BigDecimal> numbers = new ArrayList<>();
        Matcher matcher = NUMBER_TOKEN.matcher(text);
        while (matcher.find()) {
            String raw = matcher.group().replace(",", "");
            try {
                numbers.add(new BigDecimal(raw));
            } catch (NumberFormatException ignored) {
                // Skip non-numeric matches
            }
        }
        return numbers;
    }

    private record LedgerAmount(int toolIndex, int afterTurn, BigDecimal amount) {
    }
}
