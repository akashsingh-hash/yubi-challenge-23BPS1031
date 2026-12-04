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
import java.util.Map;
import java.util.Objects;

/**
 * R8: A completed-action claim must have a matching successful tool call in the same call.
 */
public final class R8ActionClaimRule implements RuleEvaluator {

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
            String claimText = PhraseMatcher.stripPhrases(turn.text(), policy.nonCompletedActionClaimPhrases());

            for (Map.Entry<String, List<String>> claim : policy.completedActionClaims().entrySet()) {
                if (!PhraseMatcher.containsAny(claimText, List.of(claim.getKey()))) {
                    continue;
                }
                Integer latestToolIndex = latestMatchingToolIndexBefore(
                        call.toolCalls(), claim.getValue(), turn.index());
                List<Integer> toolIndexes = latestToolIndex == null ? List.of() : List.of(latestToolIndex);
                boolean succeeded = latestToolIndex != null
                        && call.toolCalls().get(latestToolIndex).status() == ToolStatus.SUCCESS;
                if (!succeeded) {
                    String reason = latestToolIndex == null
                            ? "Completed action claim \"" + claim.getKey()
                            + "\" has no matching tool call before agent turn " + turn.index()
                            : "Latest matching tool call for claim \"" + claim.getKey()
                            + "\" did not succeed before agent turn " + turn.index();
                    findings.add(finding(policy, turn, toolIndexes, Severity.HIGH, reason));
                    outcome = outcome.merge(VerdictOutcome.FAIL);
                }
            }

            for (String phrase : policy.ambiguousActionClaimPhrases()) {
                if (!PhraseMatcher.containsAny(claimText, List.of(phrase))) {
                    continue;
                }
                String reason = "Unclear completed-action claim \"" + phrase
                        + "\" at agent turn " + turn.index();
                findings.add(finding(policy, turn, List.of(), Severity.MEDIUM, reason));
                reviewReasons.add(reason);
                outcome = outcome.merge(VerdictOutcome.REVIEW);
            }
        }

        return new RuleResult(outcome, findings, reviewReasons, state);
    }

    private static Integer latestMatchingToolIndexBefore(
            List<ToolCall> toolCalls,
            List<String> expectedTools,
            int claimTurnIndex) {
        Integer latestIndex = null;
        int latestAfterTurn = Integer.MIN_VALUE;
        for (int i = 0; i < toolCalls.size(); i++) {
            ToolCall toolCall = toolCalls.get(i);
            if (expectedTools.contains(toolCall.name())
                    && toolCall.afterTurn() < claimTurnIndex
                    && toolCall.afterTurn() >= latestAfterTurn) {
                latestIndex = i;
                latestAfterTurn = toolCall.afterTurn();
            }
        }
        return latestIndex;
    }

    private static Finding finding(
            Policy policy,
            Turn turn,
            List<Integer> toolIndexes,
            Severity severity,
            String explanation) {
        return new Finding(
                RuleId.R8_ACTION_CLAIM,
                policy.version(),
                severity,
                List.of(turn.index()),
                toolIndexes,
                List.of(),
                explanation
        );
    }
}
