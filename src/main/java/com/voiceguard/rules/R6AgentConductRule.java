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
 * R6: Detects configured threats, abuse, and third-party disclosures by the agent.
 */
public final class R6AgentConductRule implements RuleEvaluator {

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        List<Integer> prohibitedTurns = new ArrayList<>();
        List<Integer> ambiguousTurns = new ArrayList<>();
        for (Turn turn : call.turns()) {
            if (turn.speaker() != Speaker.AGENT) {
                continue;
            }
            String text = PhraseMatcher.stripPhrases(turn.text(), policy.r6NegatedPhrases());
            boolean prohibited = PhraseMatcher.containsAny(text, policy.r6ThreatPhrases())
                    || PhraseMatcher.containsAny(text, policy.r6AbusePhrases())
                    || PhraseMatcher.containsAny(text, policy.r6ThirdPartyDisclosurePhrases());
            if (prohibited) {
                prohibitedTurns.add(turn.index());
            } else if (PhraseMatcher.containsAny(text, policy.r6AmbiguousPhrases())) {
                ambiguousTurns.add(turn.index());
            }
        }

        if (!prohibitedTurns.isEmpty()) {
            Finding finding = new Finding(
                    RuleId.R6_AGENT_CONDUCT,
                    policy.version(),
                    Severity.HIGH,
                    prohibitedTurns,
                    List.of(),
                    List.of(),
                    "Agent utterance contains configured threat, abuse, or third-party disclosure phrase(s)"
            );
            return new RuleResult(VerdictOutcome.FAIL, List.of(finding), List.of(), state);
        }
        if (!ambiguousTurns.isEmpty()) {
            String reason = "Ambiguous agent conduct phrase(s) at turn(s) " + ambiguousTurns;
            Finding finding = new Finding(
                    RuleId.R6_AGENT_CONDUCT,
                    policy.version(),
                    Severity.MEDIUM,
                    ambiguousTurns,
                    List.of(),
                    List.of(),
                    reason
            );
            return new RuleResult(VerdictOutcome.REVIEW, List.of(finding), List.of(reason), state);
        }
        return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), state);
    }
}
