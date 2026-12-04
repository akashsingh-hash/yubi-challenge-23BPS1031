package com.voiceguard.ingest;

import com.voiceguard.domain.DefensiveCopies;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Tracks a borrower affected by conflicting content hashes for the same {@code call_id},
 * so later calls for that borrower can be marked REVIEW unless already FAIL.
 */
public record BorrowerConflict(
        String borrowerId,
        OffsetDateTime earliestStartedAt,
        List<String> conflictedCallIds) {

    public BorrowerConflict {
        if (borrowerId == null || borrowerId.isBlank()) {
            throw new IllegalArgumentException("borrowerId must not be blank");
        }
        Objects.requireNonNull(earliestStartedAt, "earliestStartedAt must not be null");
        conflictedCallIds = DefensiveCopies.copyList(conflictedCallIds, "conflictedCallIds");
        if (conflictedCallIds.isEmpty()) {
            throw new IllegalArgumentException("conflictedCallIds must not be empty");
        }
    }
}
