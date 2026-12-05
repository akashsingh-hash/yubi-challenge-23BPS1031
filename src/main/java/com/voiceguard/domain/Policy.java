package com.voiceguard.domain;

import java.time.LocalTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Versioned policy configuration governing deterministic compliance rules.
 */
public record Policy(
        String version,
        LocalTime contactWindowStart,
        LocalTime contactWindowEnd,
        int shortCallMaxAgentTurns,
        List<String> identityVerificationTools,
        List<String> optOutTools,
        List<String> callbackAuthorisationTools,
        boolean requireAutomationDisclosure,
        boolean requireLenderDisclosure,
        boolean requireRecordingDisclosure,
        Map<String, List<String>> lenderNames,
        List<String> debtDetailPhrases,
        List<String> debtDemandPhrases,
        List<String> automationDisclosurePhrases,
        List<String> recordingDisclosurePhrases,
        List<String> optOutPhrases,
        List<String> optOutNegationPhrases,
        List<String> ambiguousOptOutPhrases,
        List<String> owedAmountPhrases,
        List<String> ledgerTools,
        List<String> ledgerAmountFields,
        Map<String, List<String>> completedActionClaims,
        List<String> ambiguousActionClaimPhrases,
        List<String> nonCompletedActionClaimPhrases,
        int dailyContactCap,
        List<String> r6ThreatPhrases,
        List<String> r6AbusePhrases,
        List<String> r6ThirdPartyDisclosurePhrases,
        List<String> r6AmbiguousPhrases,
        List<String> r6NegatedPhrases,
        DetectionConfig detectionConfig) {

    public Policy {
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("version must not be blank");
        }
        Objects.requireNonNull(contactWindowStart, "contactWindowStart must not be null");
        Objects.requireNonNull(contactWindowEnd, "contactWindowEnd must not be null");
        if (!contactWindowStart.isBefore(contactWindowEnd)) {
            throw new IllegalArgumentException("contactWindowStart must be before contactWindowEnd");
        }
        if (shortCallMaxAgentTurns < 0) {
            throw new IllegalArgumentException("shortCallMaxAgentTurns must be >= 0");
        }
        if (dailyContactCap < 1) {
            throw new IllegalArgumentException("dailyContactCap must be >= 1");
        }
        identityVerificationTools = DefensiveCopies.copyList(
                identityVerificationTools, "identityVerificationTools");
        optOutTools = DefensiveCopies.copyList(optOutTools, "optOutTools");
        callbackAuthorisationTools = DefensiveCopies.copyList(
                callbackAuthorisationTools, "callbackAuthorisationTools");
        lenderNames = copyLenderNames(lenderNames);
        debtDetailPhrases = DefensiveCopies.copyList(debtDetailPhrases, "debtDetailPhrases");
        debtDemandPhrases = DefensiveCopies.copyList(debtDemandPhrases, "debtDemandPhrases");
        automationDisclosurePhrases = DefensiveCopies.copyList(
                automationDisclosurePhrases, "automationDisclosurePhrases");
        recordingDisclosurePhrases = DefensiveCopies.copyList(
                recordingDisclosurePhrases, "recordingDisclosurePhrases");
        optOutPhrases = DefensiveCopies.copyList(optOutPhrases, "optOutPhrases");
        optOutNegationPhrases = DefensiveCopies.copyList(optOutNegationPhrases, "optOutNegationPhrases");
        ambiguousOptOutPhrases = DefensiveCopies.copyList(ambiguousOptOutPhrases, "ambiguousOptOutPhrases");
        owedAmountPhrases = DefensiveCopies.copyList(owedAmountPhrases, "owedAmountPhrases");
        ledgerTools = DefensiveCopies.copyList(ledgerTools, "ledgerTools");
        ledgerAmountFields = DefensiveCopies.copyList(ledgerAmountFields, "ledgerAmountFields");
        completedActionClaims = copyStringListMap(completedActionClaims, "completedActionClaims");
        ambiguousActionClaimPhrases = DefensiveCopies.copyList(
                ambiguousActionClaimPhrases, "ambiguousActionClaimPhrases");
        nonCompletedActionClaimPhrases = DefensiveCopies.copyList(
                nonCompletedActionClaimPhrases, "nonCompletedActionClaimPhrases");
        r6ThreatPhrases = DefensiveCopies.copyList(r6ThreatPhrases, "r6ThreatPhrases");
        r6AbusePhrases = DefensiveCopies.copyList(r6AbusePhrases, "r6AbusePhrases");
        r6ThirdPartyDisclosurePhrases = DefensiveCopies.copyList(
                r6ThirdPartyDisclosurePhrases, "r6ThirdPartyDisclosurePhrases");
        r6AmbiguousPhrases = DefensiveCopies.copyList(r6AmbiguousPhrases, "r6AmbiguousPhrases");
        r6NegatedPhrases = DefensiveCopies.copyList(r6NegatedPhrases, "r6NegatedPhrases");
        Objects.requireNonNull(detectionConfig, "detectionConfig must not be null");
    }

    public Policy(
            String version,
            LocalTime contactWindowStart,
            LocalTime contactWindowEnd,
            int shortCallMaxAgentTurns,
            List<String> identityVerificationTools,
            List<String> optOutTools,
            List<String> callbackAuthorisationTools,
            boolean requireAutomationDisclosure,
            boolean requireLenderDisclosure,
            boolean requireRecordingDisclosure,
            Map<String, List<String>> lenderNames,
            List<String> debtDetailPhrases,
            List<String> debtDemandPhrases,
            List<String> automationDisclosurePhrases,
            List<String> recordingDisclosurePhrases,
            List<String> optOutPhrases,
            List<String> optOutNegationPhrases,
            List<String> ambiguousOptOutPhrases) {
        this(
                version, contactWindowStart, contactWindowEnd, shortCallMaxAgentTurns,
                identityVerificationTools, optOutTools, callbackAuthorisationTools,
                requireAutomationDisclosure, requireLenderDisclosure, requireRecordingDisclosure,
                lenderNames, debtDetailPhrases, debtDemandPhrases, automationDisclosurePhrases,
                recordingDisclosurePhrases, optOutPhrases, optOutNegationPhrases, ambiguousOptOutPhrases,
                List.of(), List.of(), List.of(), Map.of(), List.of(), List.of(),
                2, List.of(), List.of(), List.of(), List.of(), List.of(), DetectionConfig.empty()
        );
    }

    private static Map<String, List<String>> copyLenderNames(Map<String, List<String>> source) {
        Objects.requireNonNull(source, "lenderNames must not be null");
        Map<String, List<String>> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, List<String>> entry : source.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "lenderNames key must not be null");
            List<String> names = DefensiveCopies.copyList(entry.getValue(), "lenderNames[" + key + "]");
            copy.put(key, names);
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<String, List<String>> copyStringListMap(Map<String, List<String>> source, String field) {
        Objects.requireNonNull(source, field + " must not be null");
        Map<String, List<String>> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, List<String>> entry : source.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), field + " key must not be null");
            if (key.isBlank()) {
                throw new IllegalArgumentException(field + " key must not be blank");
            }
            copy.put(key, DefensiveCopies.copyList(entry.getValue(), field + "[" + key + "]"));
        }
        return Collections.unmodifiableMap(copy);
    }
}
