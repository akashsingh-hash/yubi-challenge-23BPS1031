package com.voiceguard.ingest;

/**
 * Categorised reasons why an input JSONL line or call version was quarantined.
 */
public enum QuarantineReason {
    MALFORMED_JSON,
    SCHEMA_VIOLATION,
    INVALID_TIMESTAMP,
    UNKNOWN_ENUM_VALUE,
    CONFLICTING_CONTENT_HASH
}
