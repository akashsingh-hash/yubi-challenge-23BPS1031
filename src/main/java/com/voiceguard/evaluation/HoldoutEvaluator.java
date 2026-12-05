package com.voiceguard.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Severity;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.engine.BatchEvaluationResult;
import com.voiceguard.ingest.IngestedCall;
import com.voiceguard.ingest.QuarantinedRecord;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Scores deterministic rule findings against a CSV of non-PASS expected outcomes.
 */
public final class HoldoutEvaluator {

    public static final String REPORT_FILE_NAME = "evaluation-report.json";
    private static final double WILSON_Z_95 = 1.959963984540054;

    private static final ObjectMapper REPORT_MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    public EvaluationReport evaluate(BatchEvaluationResult batch, Path labelsPath) throws IOException {
        List<String> schemaErrors = new ArrayList<>();
        Map<LabelKey, VerdictOutcome> labels = loadLabels(batch, labelsPath, schemaErrors);
        for (QuarantinedRecord record : batch.ingestionBatch().quarantined()) {
            schemaErrors.add("Input line " + record.lineNumber() + " is quarantined: " + record.detail());
        }

        List<Map<String, Object>> ruleMetrics = new ArrayList<>();
        if (schemaErrors.isEmpty()) {
            Map<String, Map<RuleId, VerdictOutcome>> actual = actualRuleOutcomes(batch);
            Set<String> callIds = new HashSet<>();
            for (IngestedCall accepted : batch.ingestionBatch().acceptedCalls()) {
                callIds.add(accepted.call().callId());
            }
            for (RuleId ruleId : RuleId.values()) {
                ruleMetrics.add(metricsForRule(ruleId, callIds, labels, actual));
            }
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("calls_evaluated", batch.ingestionBatch().acceptedCalls().size());
        report.put("policy_version", batch.summary().policyVersion());
        report.put("label_rows", labels.size());
        report.put("missing_labels_treated_as", VerdictOutcome.PASS.name());
        report.put("metric_definition", "Binary FAIL detection: REVIEW counts as non-FAIL in the confusion "
                + "matrix and is also reported separately. Expected REVIEW cases are excluded from TP/FP/FN/TN.");
        report.put("schema_errors", List.copyOf(schemaErrors));
        report.put("rules", List.copyOf(ruleMetrics));
        return new EvaluationReport(report, schemaErrors, labels.size(),
                batch.ingestionBatch().acceptedCalls().size());
    }

    public void writeReport(EvaluationReport report, Path outputDir) throws IOException {
        Files.createDirectories(outputDir);
        Files.writeString(outputDir.resolve(REPORT_FILE_NAME),
                REPORT_MAPPER.writeValueAsString(report.data()) + "\n",
                StandardCharsets.UTF_8);
    }

    public record EvaluationReport(
            Map<String, Object> data,
            List<String> schemaErrors,
            int labelRows,
            int callsEvaluated) {
        public EvaluationReport {
            data = Map.copyOf(data);
            schemaErrors = List.copyOf(schemaErrors);
        }
    }

    private static Map<LabelKey, VerdictOutcome> loadLabels(
            BatchEvaluationResult batch,
            Path labelsPath,
            List<String> errors) throws IOException {
        List<String> lines = Files.readAllLines(labelsPath, StandardCharsets.UTF_8);
        Map<LabelKey, VerdictOutcome> labels = new HashMap<>();
        if (lines.isEmpty()) {
            errors.add("Labels CSV is empty; expected header call_id,rule_id,expected");
            return labels;
        }

        List<String> header;
        try {
            header = parseCsvLine(lines.getFirst());
        } catch (IllegalArgumentException e) {
            errors.add("Labels CSV header: " + e.getMessage());
            return labels;
        }
        if (header.size() > 0 && header.getFirst().startsWith("\uFEFF")) {
            header.set(0, header.getFirst().substring(1));
        }
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i).trim();
            if (columns.putIfAbsent(name, i) != null) {
                errors.add("Labels CSV header contains duplicate column: " + name);
            }
        }
        Set<String> required = Set.of("call_id", "rule_id", "expected");
        if (!columns.keySet().equals(required)) {
            errors.add("Labels CSV must contain exactly call_id,rule_id,expected columns");
            return labels;
        }

        Set<String> acceptedCallIds = new HashSet<>();
        for (IngestedCall call : batch.ingestionBatch().acceptedCalls()) {
            acceptedCallIds.add(call.call().callId());
        }
        Set<LabelKey> seen = new HashSet<>();
        for (int lineIndex = 1; lineIndex < lines.size(); lineIndex++) {
            String line = lines.get(lineIndex);
            if (line.isBlank()) {
                continue;
            }
            long lineNumber = lineIndex + 1L;
            List<String> cells;
            try {
                cells = parseCsvLine(line);
            } catch (IllegalArgumentException e) {
                errors.add("Labels CSV line " + lineNumber + ": " + e.getMessage());
                continue;
            }
            if (cells.size() != header.size()) {
                errors.add("Labels CSV line " + lineNumber + " has " + cells.size()
                        + " columns; expected " + header.size());
                continue;
            }

            String callId = cells.get(columns.get("call_id")).trim();
            String ruleName = cells.get(columns.get("rule_id")).trim();
            String expectedName = cells.get(columns.get("expected")).trim();
            if (callId.isEmpty() || ruleName.isEmpty() || expectedName.isEmpty()) {
                errors.add("Labels CSV line " + lineNumber + " has an empty required value");
                continue;
            }
            if (!acceptedCallIds.contains(callId)) {
                errors.add("Labels CSV line " + lineNumber + " references unknown or unevaluated call_id: "
                        + callId);
                continue;
            }

            RuleId ruleId;
            try {
                ruleId = RuleId.valueOf(ruleName);
            } catch (IllegalArgumentException e) {
                errors.add("Labels CSV line " + lineNumber + " has unknown rule_id: " + ruleName);
                continue;
            }
            VerdictOutcome expected;
            try {
                expected = VerdictOutcome.valueOf(expectedName);
            } catch (IllegalArgumentException e) {
                errors.add("Labels CSV line " + lineNumber
                        + " expected must be FAIL or REVIEW, got: " + expectedName);
                continue;
            }
            if (expected == VerdictOutcome.PASS) {
                errors.add("Labels CSV line " + lineNumber
                        + " must omit PASS labels; unlisted call/rule pairs default to PASS");
                continue;
            }

            LabelKey key = new LabelKey(callId, ruleId);
            if (!seen.add(key)) {
                errors.add("Labels CSV line " + lineNumber + " duplicates label for "
                        + callId + "/" + ruleId);
                continue;
            }
            labels.put(key, expected);
        }
        return labels;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        boolean closedQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char current = line.charAt(i);
            if (quoted) {
                if (current == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                        closedQuote = true;
                    }
                } else {
                    cell.append(current);
                }
            } else if (closedQuote) {
                if (current != ',') {
                    throw new IllegalArgumentException("unexpected character after quoted value");
                }
                cells.add(cell.toString());
                cell.setLength(0);
                closedQuote = false;
            } else if (current == ',') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else if (current == '"') {
                if (cell.length() != 0) {
                    throw new IllegalArgumentException("quote inside unquoted value");
                }
                quoted = true;
            } else {
                cell.append(current);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("unterminated quoted value");
        }
        cells.add(cell.toString());
        return cells;
    }

    private static Map<String, Map<RuleId, VerdictOutcome>> actualRuleOutcomes(BatchEvaluationResult batch) {
        Map<String, Map<RuleId, VerdictOutcome>> actual = new HashMap<>();
        for (CallVerdict verdict : batch.verdicts()) {
            if (verdict.callId() == null || verdict.callId().isBlank()) {
                continue;
            }
            Map<RuleId, VerdictOutcome> callOutcomes =
                    actual.computeIfAbsent(verdict.callId(), ignored -> new EnumMap<>(RuleId.class));
            for (Finding finding : verdict.findings()) {
                VerdictOutcome findingOutcome = finding.severity() == Severity.HIGH
                        || finding.severity() == Severity.CRITICAL
                        ? VerdictOutcome.FAIL
                        : VerdictOutcome.REVIEW;
                callOutcomes.merge(finding.ruleId(), findingOutcome, VerdictOutcome::merge);
            }
        }
        return actual;
    }

    private static Map<String, Object> metricsForRule(
            RuleId ruleId,
            Set<String> callIds,
            Map<LabelKey, VerdictOutcome> labels,
            Map<String, Map<RuleId, VerdictOutcome>> actual) {
        int expectedFail = 0;
        int expectedPass = 0;
        int expectedReview = 0;
        int actualFail = 0;
        int actualPass = 0;
        int actualReview = 0;
        int truePositive = 0;
        int falsePositive = 0;
        int falseNegative = 0;
        int trueNegative = 0;
        int reviewOnExpectedFail = 0;
        int reviewOnExpectedPass = 0;
        int reviewOnExpectedReview = 0;
        int failOnExpectedReview = 0;
        int passOnExpectedReview = 0;
        int matchedReviews = 0;

        for (String callId : callIds) {
            LabelKey key = new LabelKey(callId, ruleId);
            VerdictOutcome expected = labels.getOrDefault(key, VerdictOutcome.PASS);
            VerdictOutcome predicted = actual.getOrDefault(callId, Map.of())
                    .getOrDefault(ruleId, VerdictOutcome.PASS);
            if (predicted == VerdictOutcome.FAIL) {
                actualFail++;
            } else if (predicted == VerdictOutcome.REVIEW) {
                actualReview++;
            } else {
                actualPass++;
            }

            if (expected == VerdictOutcome.FAIL) {
                expectedFail++;
                if (predicted == VerdictOutcome.FAIL) {
                    truePositive++;
                } else {
                    falseNegative++;
                    if (predicted == VerdictOutcome.REVIEW) {
                        reviewOnExpectedFail++;
                    }
                }
            } else if (expected == VerdictOutcome.REVIEW) {
                expectedReview++;
                if (predicted == VerdictOutcome.REVIEW) {
                    matchedReviews++;
                    reviewOnExpectedReview++;
                } else if (predicted == VerdictOutcome.FAIL) {
                    failOnExpectedReview++;
                } else {
                    passOnExpectedReview++;
                }
            } else {
                expectedPass++;
                if (predicted == VerdictOutcome.FAIL) {
                    falsePositive++;
                } else {
                    trueNegative++;
                    if (predicted == VerdictOutcome.REVIEW) {
                        reviewOnExpectedPass++;
                    }
                }
            }
        }

        int predictedFailForPrecision = truePositive + falsePositive;
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("rule_id", ruleId.name());
        metrics.put("cases", callIds.size());
        metrics.put("expected_fail", expectedFail);
        metrics.put("expected_pass", expectedPass);
        metrics.put("expected_review", expectedReview);
        metrics.put("actual_fail", actualFail);
        metrics.put("actual_pass", actualPass);
        metrics.put("review_predictions", actualReview);
        metrics.put("true_positives", truePositive);
        metrics.put("false_positives", falsePositive);
        metrics.put("false_negatives", falseNegative);
        metrics.put("true_negatives", trueNegative);
        metrics.put("review_on_expected_fail", reviewOnExpectedFail);
        metrics.put("review_on_expected_pass", reviewOnExpectedPass);
        metrics.put("review_on_expected_review", reviewOnExpectedReview);
        metrics.put("matched_reviews", matchedReviews);
        metrics.put("fail_on_expected_review", failOnExpectedReview);
        metrics.put("pass_on_expected_review", passOnExpectedReview);
        metrics.put("precision", ratio(truePositive, predictedFailForPrecision));
        metrics.put("precision_wilson_95", wilson(truePositive, predictedFailForPrecision));
        metrics.put("recall", ratio(truePositive, expectedFail));
        metrics.put("recall_wilson_95", wilson(truePositive, expectedFail));
        return metrics;
    }

    private static String ratio(int numerator, int denominator) {
        return denominator == 0 ? "n/a" : decimal((double) numerator / denominator);
    }

    private static Map<String, String> wilson(int successes, int trials) {
        Map<String, String> interval = new LinkedHashMap<>();
        if (trials == 0) {
            interval.put("lower", "n/a");
            interval.put("upper", "n/a");
            return interval;
        }
        double zSquared = WILSON_Z_95 * WILSON_Z_95;
        double proportion = (double) successes / trials;
        double denominator = 1.0 + zSquared / trials;
        double center = (proportion + zSquared / (2.0 * trials)) / denominator;
        double margin = WILSON_Z_95
                * Math.sqrt(proportion * (1.0 - proportion) / trials
                + zSquared / (4.0 * trials * trials)) / denominator;
        interval.put("lower", decimal(Math.max(0.0, center - margin)));
        interval.put("upper", decimal(Math.min(1.0, center + margin)));
        return interval;
    }

    private static String decimal(double value) {
        return String.format(java.util.Locale.ROOT, "%.6f", value);
    }

    private record LabelKey(String callId, RuleId ruleId) {
    }
}
