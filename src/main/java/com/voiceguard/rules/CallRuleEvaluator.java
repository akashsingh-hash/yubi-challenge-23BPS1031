package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.ingest.BorrowerConflict;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Evaluates R1-R8 over a call, borrower state, policy, and optional borrower conflict.
 */
public final class CallRuleEvaluator {

    private final List<RuleEvaluator> rules;

    public CallRuleEvaluator() {
        this.rules = List.of(
                new R1ContactHoursRule(),
                new R2IdentityBeforeDebtRule(),
                new R3MandatoryDisclosureRule(),
                new R4OptOutRespectedRule(),
                new R5DailyContactCapRule(),
                new R6AgentConductRule(),
                new R7LedgerAmountRule(),
                new R8ActionClaimRule(),
                new R9LanguageSupportRule()
        );
    }

    public CallEvaluationResult evaluate(
            Call call,
            String contentHash,
            BorrowerState initialState,
            Policy policy,
            BorrowerConflict conflict) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(initialState, "initialState must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        BorrowerState currentState = initialState;
        VerdictOutcome outcome = VerdictOutcome.PASS;
        List<Finding> findings = new ArrayList<>();
        List<String> reviewReasons = new ArrayList<>();

        for (RuleEvaluator rule : rules) {
            RuleResult result = rule.evaluate(call, currentState, policy);
            outcome = outcome.merge(result.outcome());
            findings.addAll(result.findings());
            reviewReasons.addAll(result.reviewReasons());
            currentState = result.nextState();
        }

        if (isAffectedByConflict(call, conflict)) {
            outcome = outcome.merge(VerdictOutcome.REVIEW);
            reviewReasons.add("Borrower has prior or unbounded quarantined/conflicting call(s): "
                    + conflict.conflictedCallIds());
        }

        CallVerdict verdict = new CallVerdict(
                call.callId(),
                call.callId(),
                call.borrowerId(),
                call.lenderId(),
                policy.version(),
                outcome,
                findings,
                contentHash,
                reviewReasons
        );
        return new CallEvaluationResult(verdict, currentState);
    }

    private static boolean isAffectedByConflict(Call call, BorrowerConflict conflict) {
        if (conflict == null) {
            return false;
        }
        if (conflict.earliestStartedAt() == null) {
            return true;
        }
        return !call.startedAt().toInstant().isBefore(conflict.earliestStartedAt().toInstant());
    }
}
