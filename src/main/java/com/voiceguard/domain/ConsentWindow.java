package com.voiceguard.domain;

import java.time.OffsetDateTime;
import java.util.Objects;

/**
 * Explicit borrower callback authorisation window granted by a successful tool call.
 */
public record ConsentWindow(
        OffsetDateTime start,
        OffsetDateTime expiry,
        String sourceCallId) {

    public ConsentWindow {
        Objects.requireNonNull(start, "start must not be null");
        Objects.requireNonNull(expiry, "expiry must not be null");
        if (expiry.isBefore(start)) {
            throw new IllegalArgumentException("expiry must not be before start");
        }
        if (sourceCallId == null || sourceCallId.isBlank()) {
            throw new IllegalArgumentException("sourceCallId must not be blank");
        }
    }
}
