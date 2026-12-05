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

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * R4: No contact after opt-out, scoped to (borrower_id, lender_id).
 * Supports opt-out by successful tool call or clear borrower utterance,
 * flags ambiguous phrasing for REVIEW, and fails later debt demands in the same call.
 */
public final class R4OptOutRespectedRule implements RuleEvaluator {

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        VerdictOutcome outcome = VerdictOutcome.PASS;
        List<Finding> findings = new ArrayList<>();
        List<String> reviewReasons = new ArrayList<>();

        // 1. Cross-call prior opt-out check (scoped to state.key())
        if (state.optedOut()) {
            PriorContactStatus priorStatus = classifyPriorOptOutContact(call.startedAt(), state);
            if (priorStatus == PriorContactStatus.AFTER_OPT_OUT) {
                Finding finding = new Finding(
                        RuleId.R4_OPT_OUT_RESPECTED,
                        policy.version(),
                        Severity.CRITICAL,
                        List.of(),
                        List.of(),
                        List.of("started_at"),
                        "Contact initiated after opt-out established in call " + state.optOutCallId()
                );
                findings.add(finding);
                outcome = outcome.merge(VerdictOutcome.FAIL);
            } else if (priorStatus == PriorContactStatus.OVERLAPPING) {
                String reason = "Call overlaps opt-out call window from call " + state.optOutCallId();
                Finding finding = new Finding(
                        RuleId.R4_OPT_OUT_RESPECTED,
                        policy.version(),
                        Severity.MEDIUM,
                        List.of(),
                        List.of(),
                        List.of("started_at"),
                        reason
                );
                findings.add(finding);
                reviewReasons.add(reason);
                outcome = outcome.merge(VerdictOutcome.REVIEW);
            }
        }

        // 2. Within-call opt-out detection (tool calls + borrower utterances)
        Integer optOutBoundaryTurn = null;
        List<Integer> optOutTurnEvidence = new ArrayList<>();
        List<Integer> optOutToolEvidence = new ArrayList<>();
        List<Integer> ambiguousTurns = new ArrayList<>();

        List<ToolCall> toolCalls = call.toolCalls();
        for (int i = 0; i < toolCalls.size(); i++) {
            ToolCall tc = toolCalls.get(i);
            if (policy.optOutTools().contains(tc.name()) && tc.status() == ToolStatus.SUCCESS) {
                optOutBoundaryTurn = minTurn(optOutBoundaryTurn, tc.afterTurn());
                optOutToolEvidence.add(i);
            }
        }

        for (Turn turn : call.turns()) {
            if (turn.speaker() != Speaker.BORROWER) {
                continue;
            }
            String stripped = PhraseMatcher.stripPhrases(turn.text(), policy.optOutNegationPhrases());
            boolean phraseSignal = PhraseMatcher.containsAny(stripped, policy.optOutPhrases());
            boolean conceptSignal = SignalMatcher.hasCombination(
                    stripped,
                    policy.detectionConfig().conceptWindowTokens(),
                    policy.detectionConfig().optOutIntentTerms(),
                    policy.detectionConfig().contactChannelTerms()
            );
            boolean intentSignal = SignalMatcher.containsAny(
                    stripped, policy.detectionConfig().optOutIntentTerms());
            boolean channelSignal = SignalMatcher.containsAny(
                    stripped, policy.detectionConfig().contactChannelTerms());
            boolean uncertainSignal = SignalMatcher.containsAny(
                    turn.text(), policy.detectionConfig().uncertainOptOutTerms());

            if ((phraseSignal || conceptSignal) && !uncertainSignal
                    && !SignalMatcher.isQuoted(turn.text())) {
                optOutBoundaryTurn = minTurn(optOutBoundaryTurn, turn.index());
                optOutTurnEvidence.add(turn.index());
            } else if (PhraseMatcher.containsAny(stripped, policy.ambiguousOptOutPhrases())
                    || uncertainSignal && channelSignal
                    || (phraseSignal || conceptSignal) && uncertainSignal
                    || (phraseSignal || conceptSignal) && SignalMatcher.isQuoted(turn.text())
                    || intentSignal && !conceptSignal) {
                ambiguousTurns.add(turn.index());
            }
        }

        // 3. Debt demands later in the same call after opt-out
        if (optOutBoundaryTurn != null) {
            List<Integer> debtDemandTurns = new ArrayList<>();
            for (Turn turn : call.turns()) {
                if (turn.speaker() == Speaker.AGENT
                        && turn.index() > optOutBoundaryTurn
                        && PhraseMatcher.containsAny(turn.text(), policy.debtDemandPhrases())) {
                    debtDemandTurns.add(turn.index());
                }
            }
            if (!debtDemandTurns.isEmpty()) {
                List<Integer> allTurnEvidence = new ArrayList<>(optOutTurnEvidence);
                allTurnEvidence.addAll(debtDemandTurns);
                Finding demandFinding = new Finding(
                        RuleId.R4_OPT_OUT_RESPECTED,
                        policy.version(),
                        Severity.CRITICAL,
                        allTurnEvidence,
                        optOutToolEvidence,
                        List.of(),
                        "Agent made debt demand(s) after opt-out at turn(s) " + debtDemandTurns
                );
                findings.add(demandFinding);
                outcome = outcome.merge(VerdictOutcome.FAIL);
            }
        } else if (!ambiguousTurns.isEmpty()) {
            String reason = "Ambiguous opt-out phrasing at borrower turn(s) " + ambiguousTurns;
            Finding ambiguousFinding = new Finding(
                    RuleId.R4_OPT_OUT_RESPECTED,
                    policy.version(),
                    Severity.MEDIUM,
                    ambiguousTurns,
                    List.of(),
                    List.of(),
                    reason
            );
            findings.add(ambiguousFinding);
            reviewReasons.add(reason);
            outcome = outcome.merge(VerdictOutcome.REVIEW);
        }

        BorrowerState nextState = state;
        if (optOutBoundaryTurn != null && !state.optedOut()) {
            OffsetDateTime effectiveEnd = call.endedAt() != null ? call.endedAt() : call.startedAt();
            nextState = new BorrowerState(
                    state.key(),
                    true,
                    call.startedAt(),
                    effectiveEnd,
                    call.callId(),
                    state.callbackAuthorisations(),
                    state.dailyContactCallIds()
            );
        }

        return new RuleResult(outcome, findings, reviewReasons, nextState);
    }

    private static PriorContactStatus classifyPriorOptOutContact(OffsetDateTime callStartedAt, BorrowerState state) {
        Instant callStart = callStartedAt.toInstant();
        Instant optStart = state.optOutCallStartedAt().toInstant();
        Instant optEnd = state.optedOutAt().toInstant();

        if (optEnd.isAfter(optStart)) {
            if (!callStart.isBefore(optEnd)) {
                return PriorContactStatus.AFTER_OPT_OUT;
            }
            if (!callStart.isBefore(optStart)) {
                return PriorContactStatus.OVERLAPPING;
            }
            return PriorContactStatus.BEFORE;
        }
        if (callStart.isAfter(optStart)) {
            return PriorContactStatus.AFTER_OPT_OUT;
        }
        if (callStart.equals(optStart)) {
            return PriorContactStatus.OVERLAPPING;
        }
        return PriorContactStatus.BEFORE;
    }

    private static Integer minTurn(Integer current, int candidate) {
        return current == null ? candidate : Math.min(current, candidate);
    }

    private enum PriorContactStatus {
        BEFORE,
        OVERLAPPING,
        AFTER_OPT_OUT
    }
}
