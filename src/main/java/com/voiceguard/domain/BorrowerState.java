package com.voiceguard.domain;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Cross-call state scoped to a (borrower_id, lender_id) pair.
 */
public record BorrowerState(
        BorrowerLenderKey key,
        boolean optedOut,
        OffsetDateTime optOutCallStartedAt,
        OffsetDateTime optedOutAt,
        String optOutCallId,
        List<ConsentWindow> callbackAuthorisations) {

    public BorrowerState {
        Objects.requireNonNull(key, "key must not be null");
        callbackAuthorisations = DefensiveCopies.copyList(callbackAuthorisations, "callbackAuthorisations");
    }

    public static BorrowerState empty(BorrowerLenderKey key) {
        return new BorrowerState(key, false, null, null, null, List.of());
    }
}
