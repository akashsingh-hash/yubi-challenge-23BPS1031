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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * R2: Identity must be verified by a successful tool result before any debt detail is spoken.
 */
public final class R2IdentityBeforeDebtRule implements RuleEvaluator {

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        int verifiedAfterTurn = Integer.MAX_VALUE;
        for (ToolCall tc : call.toolCalls()) {
            if (isSuccessfulVerification(tc, policy)) {
                verifiedAfterTurn = Math.min(verifiedAfterTurn, tc.afterTurn());
            }
        }

        List<Integer> violatingTurns = new ArrayList<>();
        for (Turn turn : call.turns()) {
            if (turn.speaker() != Speaker.AGENT || turn.index() > verifiedAfterTurn) {
                continue;
            }
            if (PhraseMatcher.containsAny(turn.text(), policy.debtDetailPhrases())) {
                violatingTurns.add(turn.index());
            }
        }

        if (violatingTurns.isEmpty()) {
            return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), state);
        }

        int lastViolatingTurn = violatingTurns.getLast();
        List<Integer> unverifiedToolIndexes = new ArrayList<>();
        List<ToolCall> toolCalls = call.toolCalls();
        for (int i = 0; i < toolCalls.size(); i++) {
            ToolCall tc = toolCalls.get(i);
            if (policy.identityVerificationTools().contains(tc.name())
                    && !isSuccessfulVerification(tc, policy)
                    && tc.afterTurn() <= lastViolatingTurn) {
                unverifiedToolIndexes.add(i);
            }
        }

        Finding finding = new Finding(
                RuleId.R2_IDENTITY_BEFORE_DEBT,
                policy.version(),
                Severity.HIGH,
                violatingTurns,
                unverifiedToolIndexes,
                List.of(),
                "Debt detail spoken before successful identity verification at agent turn(s) " + violatingTurns
        );
        return new RuleResult(VerdictOutcome.FAIL, List.of(finding), List.of(), state);
    }

    private static boolean isSuccessfulVerification(ToolCall tc, Policy policy) {
        if (!policy.identityVerificationTools().contains(tc.name()) || tc.status() != ToolStatus.SUCCESS) {
            return false;
        }
        if (tc.result().containsKey("verified")) {
            return Boolean.TRUE.equals(tc.result().get("verified"));
        }
        return true;
    }
}
