package com.voiceguard.engine;

import com.voiceguard.domain.DefensiveCopies;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Deterministic batch summary written to {@code summary.json}.
 */
public record BatchSummary(
        String policyVersion,
        int totalAcceptedCalls,
        int duplicateCount,
        int quarantinedCount,
        int totalVerdicts,
        Map<String, Integer> verdictCounts,
        Map<String, Integer> findingsByRule,
        List<String> conflictedBorrowers,
        String auditHeadHash,
        int auditRecordCount) {

    public BatchSummary {
        if (policyVersion == null || policyVersion.isBlank()) {
            throw new IllegalArgumentException("policyVersion must not be blank");
        }
        Objects.requireNonNull(verdictCounts, "verdictCounts must not be null");
        Objects.requireNonNull(findingsByRule, "findingsByRule must not be null");
        verdictCounts = Collections.unmodifiableMap(new LinkedHashMap<>(verdictCounts));
        findingsByRule = Collections.unmodifiableMap(new LinkedHashMap<>(findingsByRule));
        conflictedBorrowers = DefensiveCopies.copyList(conflictedBorrowers, "conflictedBorrowers");
        if (auditHeadHash == null || !auditHeadHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("auditHeadHash must be a lowercase SHA-256 hash");
        }
        if (auditRecordCount < 0) {
            throw new IllegalArgumentException("auditRecordCount must be >= 0");
        }
    }
}
