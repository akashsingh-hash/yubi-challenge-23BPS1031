package com.voiceguard.domain;

import java.time.LocalTime;
import java.util.List;
import java.util.Objects;

/**
 * Versioned policy configuration governing deterministic compliance rules.
 */
public record Policy(
        String version,
        LocalTime contactWindowStart,
        LocalTime contactWindowEnd,
        List<String> identityVerificationTools,
        List<String> optOutTools,
        List<String> callbackAuthorisationTools,
        boolean requireAutomationDisclosure,
        boolean requireLenderDisclosure,
        boolean requireRecordingDisclosure) {

    public Policy {
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("version must not be blank");
        }
        Objects.requireNonNull(contactWindowStart, "contactWindowStart must not be null");
        Objects.requireNonNull(contactWindowEnd, "contactWindowEnd must not be null");
        if (!contactWindowStart.isBefore(contactWindowEnd)) {
            throw new IllegalArgumentException("contactWindowStart must be before contactWindowEnd");
        }
        identityVerificationTools = DefensiveCopies.copyList(
                identityVerificationTools, "identityVerificationTools");
        optOutTools = DefensiveCopies.copyList(optOutTools, "optOutTools");
        callbackAuthorisationTools = DefensiveCopies.copyList(
                callbackAuthorisationTools, "callbackAuthorisationTools");
    }
}
