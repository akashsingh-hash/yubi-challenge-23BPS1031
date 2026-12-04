package com.voiceguard.engine;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.voiceguard.domain.DefensiveCopies;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Severity;
import com.voiceguard.domain.VerdictOutcome;

import java.util.List;
import java.util.Objects;

/**
 * Stable semantic differences between verdicts produced by two policies.
 */
public record ReplayDiff(
        @JsonProperty("policy_a_version")
        String policyAVersion,
        @JsonProperty("policy_b_version")
        String policyBVersion,
        List<ChangedVerdict> changedVerdicts) {

    public ReplayDiff {
        if (policyAVersion == null || policyAVersion.isBlank()
                || policyBVersion == null || policyBVersion.isBlank()) {
            throw new IllegalArgumentException("policy versions must not be blank");
        }
        changedVerdicts = DefensiveCopies.copyList(changedVerdicts, "changedVerdicts");
    }

    public record ChangedVerdict(
            String key,
            String callId,
            VerdictSnapshot policyA,
            VerdictSnapshot policyB) {

        public ChangedVerdict {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("key must not be blank");
            }
            Objects.requireNonNull(policyA, "policyA must not be null");
            Objects.requireNonNull(policyB, "policyB must not be null");
        }
    }

    public record VerdictSnapshot(VerdictOutcome outcome, List<FindingSnapshot> findings) {

        public VerdictSnapshot {
            Objects.requireNonNull(outcome, "outcome must not be null");
            findings = DefensiveCopies.copyList(findings, "findings");
        }
    }

    public record FindingSnapshot(
            RuleId ruleId,
            Severity severity,
            List<Integer> evidenceTurnIndexes,
            List<Integer> evidenceToolCallIndexes,
            List<String> evidenceCallFields,
            String explanation) {

        public FindingSnapshot {
            Objects.requireNonNull(ruleId, "ruleId must not be null");
            Objects.requireNonNull(severity, "severity must not be null");
            evidenceTurnIndexes = DefensiveCopies.copyList(evidenceTurnIndexes, "evidenceTurnIndexes");
            evidenceToolCallIndexes = DefensiveCopies.copyList(
                    evidenceToolCallIndexes, "evidenceToolCallIndexes");
            evidenceCallFields = DefensiveCopies.copyList(evidenceCallFields, "evidenceCallFields");
            if (explanation == null || explanation.isBlank()) {
                throw new IllegalArgumentException("explanation must not be blank");
            }
        }
    }
}
