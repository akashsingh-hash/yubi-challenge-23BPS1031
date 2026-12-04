package com.voiceguard.domain;

import java.util.List;
import java.util.Objects;

/**
 * Rule evaluation finding with turn, tool-call, and/or call-field evidence.
 */
public record Finding(
        RuleId ruleId,
        String policyVersion,
        Severity severity,
        List<Integer> evidenceTurnIndexes,
        List<Integer> evidenceToolCallIndexes,
        List<String> evidenceCallFields,
        String explanation) {

    public Finding {
        Objects.requireNonNull(ruleId, "ruleId must not be null");
        if (policyVersion == null || policyVersion.isBlank()) {
            throw new IllegalArgumentException("policyVersion must not be blank");
        }
        Objects.requireNonNull(severity, "severity must not be null");
        evidenceTurnIndexes = DefensiveCopies.copyList(evidenceTurnIndexes, "evidenceTurnIndexes");
        evidenceToolCallIndexes = DefensiveCopies.copyList(evidenceToolCallIndexes, "evidenceToolCallIndexes");
        evidenceCallFields = DefensiveCopies.copyList(evidenceCallFields, "evidenceCallFields");
        if (explanation == null || explanation.isBlank()) {
            throw new IllegalArgumentException("explanation must not be blank");
        }
    }

    /**
     * Returns true if at least one turn index, tool-call index, or call field name is cited.
     */
    public boolean hasEvidence() {
        return !evidenceTurnIndexes.isEmpty()
                || !evidenceToolCallIndexes.isEmpty()
                || !evidenceCallFields.isEmpty();
    }
}
