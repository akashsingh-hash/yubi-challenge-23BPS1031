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
            String claimText = turn.text();
            DetectionConfig config = policy.detectionConfig();
            boolean negatedOrQuoted = SignalMatcher.isNegatedOrQuoted(claimText, config);
            boolean uncertain = SignalMatcher.isUncertain(claimText, config);
            List<String> evaluatedToolSets = new ArrayList<>();

            for (Map.Entry<String, List<String>> claim : policy.completedActionClaims().entrySet()) {
                if (!PhraseMatcher.containsAny(claimText, List.of(claim.getKey()))
                        || evaluatedToolSets.contains(toolSetKey(claim.getValue()))) {
                    continue;
                }
                String toolSetKey = toolSetKey(claim.getValue());
                evaluatedToolSets.add(toolSetKey);
                boolean nonCompleted = PhraseMatcher.containsAny(
                        claimText, policy.nonCompletedActionClaimPhrases());
                if (nonCompleted || negatedOrQuoted || uncertain) {
                    String reason = "Negated, quoted, or uncertain completed-action claim \""
                            + claim.getKey() + "\" at agent turn " + turn.index();
                    findings.add(finding(policy, turn, List.of(), Severity.MEDIUM, reason));
                    reviewReasons.add(reason);
                    outcome = outcome.merge(VerdictOutcome.REVIEW);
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

            for (Map.Entry<String, DetectionConfig.ActionSignal> signal
                    : config.completedActionSignals().entrySet()) {
                DetectionConfig.ActionSignal action = signal.getValue();
                boolean completed = SignalMatcher.hasCombination(
                        claimText,
                        config.conceptWindowTokens(),
                        action.objectTerms(),
                        action.completionVerbs()
                );
                boolean uncertainClaim = SignalMatcher.hasCombination(
                        claimText,
                        config.conceptWindowTokens(),
                        action.objectTerms(),
                        config.uncertaintyTerms()
                );
                String toolSetKey = toolSetKey(action.toolNames());
                if ((!completed && !uncertainClaim) || evaluatedToolSets.contains(toolSetKey)) {
                    continue;
                }
                evaluatedToolSets.add(toolSetKey);
                if (negatedOrQuoted || uncertain || uncertainClaim && !completed) {
                    String reason = "Negated, quoted, or uncertain completed-action signal \""
                            + signal.getKey() + "\" at agent turn " + turn.index();
                    findings.add(finding(policy, turn, List.of(), Severity.MEDIUM, reason));
                    reviewReasons.add(reason);
                    outcome = outcome.merge(VerdictOutcome.REVIEW);
                    continue;
                }
                Integer latestToolIndex = latestMatchingToolIndexBefore(
                        call.toolCalls(), action.toolNames(), turn.index());
                List<Integer> toolIndexes = latestToolIndex == null ? List.of() : List.of(latestToolIndex);
                boolean succeeded = latestToolIndex != null
                        && call.toolCalls().get(latestToolIndex).status() == ToolStatus.SUCCESS;
                if (!succeeded) {
                    String reason = latestToolIndex == null
                            ? "Completed action signal \"" + signal.getKey()
                            + "\" has no matching tool call before agent turn " + turn.index()
                            : "Latest matching tool call for action signal \"" + signal.getKey()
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

    private static String toolSetKey(List<String> toolNames) {
        return toolNames.stream().sorted().collect(java.util.stream.Collectors.joining("|"));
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
