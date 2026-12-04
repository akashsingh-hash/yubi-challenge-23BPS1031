package com.voiceguard.domain;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Canonical domain representation of an audited debt-collection voice call.
 */
public record Call(
        String callId,
        String borrowerId,
        String lenderId,
        String borrowerTimezone,
        OffsetDateTime startedAt,
        OffsetDateTime endedAt,
        List<Turn> turns,
        List<ToolCall> toolCalls) {

    public Call {
        requireNonBlank(callId, "callId");
        requireNonBlank(borrowerId, "borrowerId");
        requireNonBlank(lenderId, "lenderId");
        Objects.requireNonNull(startedAt, "startedAt must not be null");
        if (endedAt != null && endedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("endedAt must not be before startedAt");
        }
        turns = DefensiveCopies.copyList(turns, "turns");
        toolCalls = DefensiveCopies.copyList(toolCalls, "toolCalls");
    }

    private static void requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
    }
}
