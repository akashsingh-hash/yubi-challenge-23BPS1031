package com.voiceguard.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record DetectionConfig(
        Map<String, List<String>> riskSignalTerms,
        Map<String, List<String>> languageMarkers,
        List<String> optOutIntentTerms,
        List<String> contactChannelTerms,
        List<String> uncertainOptOutTerms,
        Map<String, ActionSignal> completedActionSignals,
        List<String> currencyIndicators,
        List<String> moneyContextTerms,
        List<String> moneyNumberTerms,
        List<String> negationTerms,
        List<String> uncertaintyTerms,
        List<String> quotationTerms,
        int conceptWindowTokens) {

    public DetectionConfig {
        riskSignalTerms = copyListMap(riskSignalTerms, "riskSignalTerms");
        languageMarkers = copyListMap(languageMarkers, "languageMarkers");
        optOutIntentTerms = DefensiveCopies.copyList(optOutIntentTerms, "optOutIntentTerms");
        contactChannelTerms = DefensiveCopies.copyList(contactChannelTerms, "contactChannelTerms");
        uncertainOptOutTerms = DefensiveCopies.copyList(uncertainOptOutTerms, "uncertainOptOutTerms");
        completedActionSignals = copyActionSignals(completedActionSignals);
        currencyIndicators = DefensiveCopies.copyList(currencyIndicators, "currencyIndicators");
        moneyContextTerms = DefensiveCopies.copyList(moneyContextTerms, "moneyContextTerms");
        moneyNumberTerms = DefensiveCopies.copyList(moneyNumberTerms, "moneyNumberTerms");
        negationTerms = DefensiveCopies.copyList(negationTerms, "negationTerms");
        uncertaintyTerms = DefensiveCopies.copyList(uncertaintyTerms, "uncertaintyTerms");
        quotationTerms = DefensiveCopies.copyList(quotationTerms, "quotationTerms");
        if (conceptWindowTokens < 1) {
            throw new IllegalArgumentException("conceptWindowTokens must be >= 1");
        }
    }

    public static DetectionConfig empty() {
        return new DetectionConfig(
                Map.of(), Map.of(), List.of(), List.of(), List.of(), Map.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), 12
        );
    }

    private static Map<String, List<String>> copyListMap(
            Map<String, List<String>> source,
            String field) {
        Objects.requireNonNull(source, field + " must not be null");
        Map<String, List<String>> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, List<String>> entry : source.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), field + " key must not be null");
            if (key.isBlank()) {
                throw new IllegalArgumentException(field + " key must not be blank");
            }
            List<String> terms = DefensiveCopies.copyList(entry.getValue(), field + "[" + key + "]");
            if (terms.isEmpty() && !source.isEmpty()) {
                throw new IllegalArgumentException(field + "[" + key + "] must not be empty");
            }
            copy.put(key, terms);
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<String, ActionSignal> copyActionSignals(Map<String, ActionSignal> source) {
        Objects.requireNonNull(source, "completedActionSignals must not be null");
        Map<String, ActionSignal> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, ActionSignal> entry : source.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "completedActionSignals key must not be null");
            if (key.isBlank()) {
                throw new IllegalArgumentException("completedActionSignals key must not be blank");
            }
            copy.put(key, Objects.requireNonNull(entry.getValue(),
                    "completedActionSignals[" + key + "] must not be null"));
        }
        return Collections.unmodifiableMap(copy);
    }

    public record ActionSignal(
            List<String> objectTerms,
            List<String> completionVerbs,
            List<String> toolNames) {

        public ActionSignal {
            objectTerms = DefensiveCopies.copyList(objectTerms, "objectTerms");
            completionVerbs = DefensiveCopies.copyList(completionVerbs, "completionVerbs");
            toolNames = DefensiveCopies.copyList(toolNames, "toolNames");
            if (objectTerms.isEmpty() || completionVerbs.isEmpty() || toolNames.isEmpty()) {
                throw new IllegalArgumentException(
                        "Action signal objectTerms, completionVerbs, and toolNames must not be empty");
            }
        }
    }
}
