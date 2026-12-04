package com.voiceguard.domain;

import java.util.Objects;

/**
 * Final verdict outcome with strict precedence: FAIL > REVIEW > PASS.
 */
public enum VerdictOutcome {
    PASS(0),
    REVIEW(1),
    FAIL(2);

    private final int precedence;

    VerdictOutcome(int precedence) {
        this.precedence = precedence;
    }

    /**
     * Combines two outcomes according to FAIL > REVIEW > PASS precedence.
     */
    public VerdictOutcome merge(VerdictOutcome other) {
        Objects.requireNonNull(other, "other outcome must not be null");
        return this.precedence >= other.precedence ? this : other;
    }
}
