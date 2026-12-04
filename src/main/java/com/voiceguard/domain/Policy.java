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
        List<String> ambiguousOptOutPhrases) {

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
}
