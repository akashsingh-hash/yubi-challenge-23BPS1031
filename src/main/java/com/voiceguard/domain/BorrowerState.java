package com.voiceguard.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Cross-call state scoped to a (borrower_id, lender_id) pair.
 */
public record BorrowerState(
        BorrowerLenderKey key,
        boolean optedOut,
        OffsetDateTime optOutCallStartedAt,
        OffsetDateTime optedOutAt,
        String optOutCallId,
        List<ConsentWindow> callbackAuthorisations,
        Map<LocalDate, Set<String>> dailyContactCallIds) {

    public BorrowerState {
        Objects.requireNonNull(key, "key must not be null");
        callbackAuthorisations = DefensiveCopies.copyList(callbackAuthorisations, "callbackAuthorisations");
        Objects.requireNonNull(dailyContactCallIds, "dailyContactCallIds must not be null");
        Map<LocalDate, Set<String>> contactsCopy = new LinkedHashMap<>();
        dailyContactCallIds.forEach((date, callIds) -> contactsCopy.put(
                Objects.requireNonNull(date, "dailyContactCallIds date must not be null"),
                Set.copyOf(Objects.requireNonNull(callIds, "dailyContactCallIds values must not be null"))));
        dailyContactCallIds = Collections.unmodifiableMap(contactsCopy);
    }

    public BorrowerState(
            BorrowerLenderKey key,
            boolean optedOut,
            OffsetDateTime optOutCallStartedAt,
            OffsetDateTime optedOutAt,
            String optOutCallId,
            List<ConsentWindow> callbackAuthorisations) {
        this(key, optedOut, optOutCallStartedAt, optedOutAt, optOutCallId, callbackAuthorisations, Map.of());
    }

    public static BorrowerState empty(BorrowerLenderKey key) {
        return new BorrowerState(key, false, null, null, null, List.of(), Map.of());
    }
}
