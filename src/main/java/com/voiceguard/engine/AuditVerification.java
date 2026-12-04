package com.voiceguard.engine;

/**
 * Result of checking an audit chain against its summary metadata.
 */
public record AuditVerification(
        boolean valid,
        int recordCount,
        String headHash,
        String message) {
}
