package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Severity;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * R3: Agent must disclose it is automated, who it calls for, and call recording.
 * Short calls ending before disclosures with no debt detail spoken yield REVIEW.
 * Unknown {@code lender_id} yields REVIEW with no fallback.
 */
public final class R3MandatoryDisclosureRule implements RuleEvaluator {

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        List<Turn> agentTurns = call.turns().stream()
                .filter(turn -> turn.speaker() == Speaker.AGENT)
                .toList();

        List<String> missing = new ArrayList<>();
        boolean unknownLender = false;

        if (policy.requireAutomationDisclosure()
                && !anyTurnMatches(agentTurns, policy.automationDisclosurePhrases())) {
            missing.add("automation");
        }
        if (policy.requireLenderDisclosure()) {
            List<String> lenderAliases = policy.lenderNames().get(call.lenderId());
            if (lenderAliases == null || lenderAliases.isEmpty()) {
                unknownLender = true;
            } else if (!anyTurnMatches(agentTurns, lenderAliases)) {
                missing.add("lender identity");
            }
        }
        if (policy.requireRecordingDisclosure()
                && !anyTurnMatches(agentTurns, policy.recordingDisclosurePhrases())) {
            missing.add("call recording");
        }

        if (missing.isEmpty() && !unknownLender) {
            return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), state);
        }

        if (missing.isEmpty()) {
            String reason = "Unknown lender_id in policy: " + call.lenderId();
            Finding finding = new Finding(
                    RuleId.R3_MANDATORY_DISCLOSURE,
                    policy.version(),
                    Severity.MEDIUM,
                    List.of(),
                    List.of(),
                    List.of("lender_id"),
                    reason
            );
            return new RuleResult(VerdictOutcome.REVIEW, List.of(finding), List.of(reason), state);
        }

        boolean hasDebtDetail = anyTurnMatches(agentTurns, policy.debtDetailPhrases());
        List<Integer> turnEvidence = agentTurns.stream().map(Turn::index).toList();
        List<String> fieldEvidence = turnEvidence.isEmpty() ? List.of("turns") : List.of();
        String description = "Missing mandatory disclosure(s): " + String.join(", ", missing);

        if (!hasDebtDetail && agentTurns.size() <= policy.shortCallMaxAgentTurns()) {
            String reason = "Call ended before disclosures with no debt detail (" + description + ")";
            Finding finding = new Finding(
                    RuleId.R3_MANDATORY_DISCLOSURE,
                    policy.version(),
                    Severity.MEDIUM,
                    turnEvidence,
                    List.of(),
                    fieldEvidence,
                    reason
            );
            return new RuleResult(VerdictOutcome.REVIEW, List.of(finding), List.of(reason), state);
        }

        Finding finding = new Finding(
                RuleId.R3_MANDATORY_DISCLOSURE,
                policy.version(),
                Severity.HIGH,
                turnEvidence,
                List.of(),
                fieldEvidence,
                description
        );
        return new RuleResult(VerdictOutcome.FAIL, List.of(finding), List.of(), state);
    }

    private static boolean anyTurnMatches(List<Turn> turns, List<String> phrases) {
        for (Turn turn : turns) {
            if (PhraseMatcher.containsAny(turn.text(), phrases)) {
                return true;
            }
        }
        return false;
    }
}
