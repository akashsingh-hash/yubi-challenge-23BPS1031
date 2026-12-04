package com.voiceguard.domain;

/**
 * Composite key scoping cross-call borrower state (such as opt-out) to a borrower-lender pair.
 */
public record BorrowerLenderKey(String borrowerId, String lenderId) {

    public BorrowerLenderKey {
        if (borrowerId == null || borrowerId.isBlank()) {
            throw new IllegalArgumentException("borrowerId must not be blank");
        }
        if (lenderId == null || lenderId.isBlank()) {
            throw new IllegalArgumentException("lenderId must not be blank");
        }
    }
}
