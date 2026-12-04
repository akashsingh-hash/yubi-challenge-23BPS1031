package com.voiceguard.ingest;

import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.DefensiveCopies;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Deterministic result of validating, hashing, and deduplicating a JSONL batch.
 */
public record IngestionBatch(
        List<IngestedCall> acceptedCalls,
        List<QuarantinedRecord> quarantined,
        List<CallVerdict> quarantinedVerdicts,
        Map<String, BorrowerConflict> conflictsByBorrower,
        int duplicateCount) {

    public IngestionBatch {
        acceptedCalls = DefensiveCopies.copyList(acceptedCalls, "acceptedCalls");
        quarantined = DefensiveCopies.copyList(quarantined, "quarantined");
        quarantinedVerdicts = DefensiveCopies.copyList(quarantinedVerdicts, "quarantinedVerdicts");
        Objects.requireNonNull(conflictsByBorrower, "conflictsByBorrower must not be null");
        conflictsByBorrower = Collections.unmodifiableMap(new TreeMap<>(conflictsByBorrower));
        if (duplicateCount < 0) {
            throw new IllegalArgumentException("duplicateCount must be >= 0");
        }
    }
}
