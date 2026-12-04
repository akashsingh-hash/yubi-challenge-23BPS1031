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
        IngestionBatch ingestionBatch) {

    public BatchEvaluationResult {
        verdicts = DefensiveCopies.copyList(verdicts, "verdicts");
        Objects.requireNonNull(summary, "summary must not be null");
        Objects.requireNonNull(ingestionBatch, "ingestionBatch must not be null");
    }
}
