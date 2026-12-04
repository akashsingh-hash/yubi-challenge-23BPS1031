package com.voiceguard.engine;

import com.voiceguard.domain.CallVerdict;

import java.util.Objects;

/**
 * One deterministic entry in the hash-chained verdict audit log.
 */
public record AuditRecord(
        String previousHash,
        String verdictHash,
        String recordHash,
        CallVerdict verdict) {

    public AuditRecord {
        requireHash(previousHash, "previousHash");
        requireHash(verdictHash, "verdictHash");
        requireHash(recordHash, "recordHash");
        Objects.requireNonNull(verdict, "verdict must not be null");
    }

    private static void requireHash(String value, String field) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(field + " must be a lowercase SHA-256 hash");
        }
    }
}
