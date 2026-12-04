package com.voiceguard.ingest;

import java.util.Objects;

/**
 * Record of an input JSONL line or call version diverted to quarantine.
 */
public record QuarantinedRecord(
        long lineNumber,
        String rawLine,
        String callId,
        String lineHash,
        QuarantineReason reason,
        String detail) {

    public QuarantinedRecord {
        if (lineNumber < 1) {
            throw new IllegalArgumentException("lineNumber must be >= 1");
        }
        Objects.requireNonNull(rawLine, "rawLine must not be null");
        if (lineHash == null || lineHash.isBlank()) {
            throw new IllegalArgumentException("lineHash must not be blank");
        }
        Objects.requireNonNull(reason, "reason must not be null");
        if (detail == null || detail.isBlank()) {
            throw new IllegalArgumentException("detail must not be blank");
        }
    }

    /**
     * Returns the verdict key: {@code callId} if readable, otherwise {@code lineHash}.
     */
    public String verdictKey() {
        return (callId != null && !callId.isBlank()) ? callId : lineHash;
    }
}
