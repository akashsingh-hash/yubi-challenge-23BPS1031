package com.voiceguard.ingest;

import com.voiceguard.domain.DefensiveCopies;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Tracks a borrower affected by conflicting or quarantined records,
 * so later calls for that borrower can be marked REVIEW unless already FAIL.
 * <p>
 * {@code earliestStartedAt} is {@code null} if any quarantined record for this borrower
 * had an unreadable timestamp, meaning the conflict window is unbounded (all calls affected).
 */
public record BorrowerConflict(
        String borrowerId,
        OffsetDateTime earliestStartedAt,
        List<String> conflictedCallIds) {

    public BorrowerConflict {
        if (borrowerId == null || borrowerId.isBlank()) {
            throw new IllegalArgumentException("borrowerId must not be blank");
        }
        conflictedCallIds = DefensiveCopies.copyList(conflictedCallIds, "conflictedCallIds");
        if (conflictedCallIds.isEmpty()) {
            throw new IllegalArgumentException("conflictedCallIds must not be empty");
        }
    }
}
