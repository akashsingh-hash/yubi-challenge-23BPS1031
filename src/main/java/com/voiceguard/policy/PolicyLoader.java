package com.voiceguard.policy;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.voiceguard.domain.DetectionConfig;
import com.voiceguard.domain.Policy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Loads versioned {@link Policy} definitions from JSON files.
 */
public final class PolicyLoader {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    public Policy load(Path policyPath) throws IOException {
        Objects.requireNonNull(policyPath, "policyPath must not be null");
        String json = Files.readString(policyPath, StandardCharsets.UTF_8);
        return loadJson(json);
    }

    public Policy loadJson(String json) throws IOException {
        Objects.requireNonNull(json, "json must not be null");
        JsonNode root = MAPPER.readTree(json);
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("Policy JSON must be an object");
        }

        String version = requireText(root, "version");
        LocalTime windowStart = LocalTime.parse(requireText(root, "contact_window_start"));
        LocalTime windowEnd = LocalTime.parse(requireText(root, "contact_window_end"));
        int shortCallMaxAgentTurns = requireInt(root, "short_call_max_agent_turns");

        List<String> identityTools = readStringList(root, "identity_verification_tools");
        List<String> optOutTools = readStringList(root, "opt_out_tools");
        List<String> callbackTools = readStringList(root, "callback_authorisation_tools");

        boolean requireAutomation = requireBoolean(root, "require_automation_disclosure");
        boolean requireLender = requireBoolean(root, "require_lender_disclosure");
        boolean requireRecording = requireBoolean(root, "require_recording_disclosure");

        Map<String, List<String>> lenderNames = readLenderNames(root.get("lender_names"));
        List<String> debtDetailPhrases = readStringList(root, "debt_detail_phrases");
        List<String> debtDemandPhrases = readStringList(root, "debt_demand_phrases");
        List<String> automationPhrases = readStringList(root, "automation_disclosure_phrases");
        List<String> recordingPhrases = readStringList(root, "recording_disclosure_phrases");
        List<String> optOutPhrases = readStringList(root, "opt_out_phrases");
        List<String> optOutNegationPhrases = readStringList(root, "opt_out_negation_phrases");
        List<String> ambiguousOptOutPhrases = readStringList(root, "ambiguous_opt_out_phrases");
        List<String> owedAmountPhrases = readStringList(root, "owed_amount_phrases");
        List<String> ledgerTools = readStringList(root, "ledger_tools");
        List<String> ledgerAmountFields = readStringList(root, "ledger_amount_fields");
        Map<String, List<String>> completedActionClaims =
                readStringListMap(root.get("completed_action_claims"), "completed_action_claims");
        List<String> ambiguousActionClaimPhrases = readStringList(root, "ambiguous_action_claim_phrases");
        List<String> nonCompletedActionClaimPhrases = readStringList(root, "non_completed_action_claim_phrases");
        int dailyContactCap = requireInt(root, "daily_contact_cap");
        List<String> r6ThreatPhrases = readStringList(root, "r6_threat_phrases");
        List<String> r6AbusePhrases = readStringList(root, "r6_abuse_phrases");
        List<String> r6ThirdPartyDisclosurePhrases =
                readStringList(root, "r6_third_party_disclosure_phrases");
        List<String> r6AmbiguousPhrases = readStringList(root, "r6_ambiguous_phrases");
        List<String> r6NegatedPhrases = readStringList(root, "r6_negated_phrases");
        DetectionConfig detectionConfig = readDetectionConfig(root.get("detection_signals"));

        return new Policy(
                version,
                windowStart,
                windowEnd,
                shortCallMaxAgentTurns,
                identityTools,
                optOutTools,
                callbackTools,
                requireAutomation,
                requireLender,
                requireRecording,
                lenderNames,
                debtDetailPhrases,
                debtDemandPhrases,
                automationPhrases,
                recordingPhrases,
                optOutPhrases,
                optOutNegationPhrases,
                ambiguousOptOutPhrases,
                owedAmountPhrases,
                ledgerTools,
                ledgerAmountFields,
                completedActionClaims,
                ambiguousActionClaimPhrases,
                nonCompletedActionClaimPhrases,
                dailyContactCap,
                r6ThreatPhrases,
                r6AbusePhrases,
                r6ThirdPartyDisclosurePhrases,
                r6AmbiguousPhrases,
                r6NegatedPhrases,
                detectionConfig
        );
    }

    private static DetectionConfig readDetectionConfig(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Missing or non-object policy field: detection_signals");
        }
        Map<String, DetectionConfig.ActionSignal> actionSignals = new LinkedHashMap<>();
        JsonNode actions = node.get("completed_actions");
        if (actions == null || !actions.isObject()) {
            throw new IllegalArgumentException("detection_signals.completed_actions must be an object");
        }
        for (Map.Entry<String, JsonNode> entry : actions.properties()) {
            JsonNode action = entry.getValue();
            if (!action.isObject()) {
                throw new IllegalArgumentException(
                        "detection_signals.completed_actions[" + entry.getKey() + "] must be an object");
            }
            actionSignals.put(entry.getKey(), new DetectionConfig.ActionSignal(
                    readStringList(action, "object_terms"),
                    readStringList(action, "completion_verbs"),
                    readStringList(action, "tool_names")
            ));
        }
        return new DetectionConfig(
                readStringListMap(node.get("risk_signal_terms"), "risk_signal_terms"),
                readStringListMap(node.get("language_markers"), "language_markers"),
                readStringList(node, "opt_out_intent_terms"),
                readStringList(node, "contact_channel_terms"),
                readStringList(node, "uncertain_opt_out_terms"),
                actionSignals,
                readStringList(node, "currency_indicators"),
                readStringList(node, "money_context_terms"),
                readStringList(node, "money_number_terms"),
                readStringList(node, "negation_terms"),
                readStringList(node, "uncertainty_terms"),
                readStringList(node, "quotation_terms"),
                requireInt(node, "concept_window_tokens")
        );
    }

    private static String requireText(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw new IllegalArgumentException("Missing or invalid policy field: " + field);
        }
        return node.asText();
    }

    private static int requireInt(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new IllegalArgumentException("Missing or non-integer policy field: " + field);
        }
        return node.asInt();
    }

    private static boolean requireBoolean(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.isBoolean()) {
            throw new IllegalArgumentException("Missing or non-boolean policy field: " + field);
        }
        return node.booleanValue();
    }

    private static List<String> readStringList(JsonNode root, String field) {
        JsonNode array = root.get(field);
        if (array == null || !array.isArray()) {
            throw new IllegalArgumentException("Missing or non-array policy field: " + field);
        }
        List<String> values = new ArrayList<>(array.size());
        for (JsonNode item : array) {
            if (item == null || !item.isTextual() || item.asText().isBlank()) {
                throw new IllegalArgumentException("Invalid string item in policy field: " + field);
            }
            values.add(item.asText());
        }
        return values;
    }

    private static Map<String, List<String>> readLenderNames(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Missing or non-object policy field: lender_names");
        }
        Map<String, List<String>> map = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
            JsonNode arr = entry.getValue();
            if (arr == null || !arr.isArray()) {
                throw new IllegalArgumentException("lender_names[" + entry.getKey() + "] must be an array");
            }
            List<String> names = new ArrayList<>(arr.size());
            for (JsonNode item : arr) {
                if (item == null || !item.isTextual() || item.asText().isBlank()) {
                    throw new IllegalArgumentException("Invalid alias in lender_names[" + entry.getKey() + "]");
                }
                names.add(item.asText());
            }
            map.put(entry.getKey(), names);
        }
        return map;
    }

    private static Map<String, List<String>> readStringListMap(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("Missing or non-object policy field: " + field);
        }
        Map<String, List<String>> map = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
            String phrase = entry.getKey();
            if (phrase.isBlank()) {
                throw new IllegalArgumentException("Blank phrase in policy field: " + field);
            }
            JsonNode array = entry.getValue();
            if (array == null || !array.isArray() || array.isEmpty()) {
                throw new IllegalArgumentException(field + "[" + phrase + "] must be a non-empty array");
            }
            List<String> values = new ArrayList<>(array.size());
            for (JsonNode item : array) {
                if (!item.isTextual() || item.asText().isBlank()) {
                    throw new IllegalArgumentException("Invalid tool name in policy field: " + field);
                }
                values.add(item.asText());
            }
            map.put(phrase, values);
        }
        return map;
    }
}
