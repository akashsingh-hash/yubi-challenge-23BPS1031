package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.CallVerdict;

import java.util.Objects;

/**
 * Combined call verdict and resulting borrower state after evaluating call rules.
 */
public record CallEvaluationResult(CallVerdict verdict, BorrowerState nextState) {

    public CallEvaluationResult {
        Objects.requireNonNull(verdict, "verdict must not be null");
        Objects.requireNonNull(nextState, "nextState must not be null");
    }
}
