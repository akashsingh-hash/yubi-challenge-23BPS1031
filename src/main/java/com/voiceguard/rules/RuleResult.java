package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.DefensiveCopies;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.VerdictOutcome;

import java.util.List;
import java.util.Objects;

/**
 * Pure output of evaluating a rule over {@code (call, borrowerState, policy)}:
 * suggested outcome, findings, review reasons, and updated borrower state.
 */
public record RuleResult(
        VerdictOutcome outcome,
        List<Finding> findings,
        List<String> reviewReasons,
        BorrowerState nextState) {

    public RuleResult {
        Objects.requireNonNull(outcome, "outcome must not be null");
        findings = DefensiveCopies.copyList(findings, "findings");
        reviewReasons = DefensiveCopies.copyList(reviewReasons, "reviewReasons");
        Objects.requireNonNull(nextState, "nextState must not be null");
    }
}
