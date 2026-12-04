package com.voiceguard.domain;

import java.util.List;
import java.util.Objects;

/**
 * Final verdict for a call or quarantined input line.
 * {@code key} is {@code callId} when readable, or the input line SHA-256 hash otherwise.
 */
public record CallVerdict(
        String key,
        String callId,
        String borrowerId,
        String lenderId,
        String policyVersion,
        VerdictOutcome outcome,
        List<Finding> findings,
        String contentHash,
        List<String> reviewReasons) {

    public CallVerdict {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("verdict key must not be blank");
        }
        Objects.requireNonNull(outcome, "outcome must not be null");
        findings = DefensiveCopies.copyList(findings, "findings");
        reviewReasons = DefensiveCopies.copyList(reviewReasons, "reviewReasons");
        if (outcome == VerdictOutcome.FAIL && findings.stream().noneMatch(Finding::hasEvidence)) {
            throw new IllegalArgumentException("FAIL verdict must have at least one finding with evidence");
        }
    }
}
