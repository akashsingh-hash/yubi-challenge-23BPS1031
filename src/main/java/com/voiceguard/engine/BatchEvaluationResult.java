package com.voiceguard.engine;

import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.DefensiveCopies;
import com.voiceguard.ingest.IngestionBatch;

import java.util.List;
import java.util.Objects;

/**
 * Complete deterministic output of evaluating an ingested batch under a policy.
 */
public record BatchEvaluationResult(
        List<CallVerdict> verdicts,
        BatchSummary summary,
        IngestionBatch ingestionBatch,
        List<AuditRecord> auditRecords) {

    public BatchEvaluationResult {
        verdicts = DefensiveCopies.copyList(verdicts, "verdicts");
        Objects.requireNonNull(summary, "summary must not be null");
        Objects.requireNonNull(ingestionBatch, "ingestionBatch must not be null");
        auditRecords = DefensiveCopies.copyList(auditRecords, "auditRecords");
        String actualHead = auditRecords.isEmpty()
                ? AuditLog.genesisHash()
                : auditRecords.getLast().recordHash();
        if (auditRecords.size() != summary.auditRecordCount()
                || !actualHead.equals(summary.auditHeadHash())) {
            throw new IllegalArgumentException("audit records must match summary metadata");
        }
    }
}
