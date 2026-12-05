package com.voiceguard.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoiceGuardEvaluateCommandTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void evaluatesDevelopmentSetByRuleAndReportsReviewAndWilsonIntervals() throws Exception {
        Path output = tempDir.resolve("evaluation");
        CliRun run = runCli(
                "evaluate",
                "--input", "data/holdout/calls.jsonl",
                "--labels", "data/holdout/labels.csv",
                "--policy", "policies/policy-v1.json",
                "--out", output.toString()
        );

        assertEquals(0, run.exitCode(), run.stderr());
        JsonNode report = MAPPER.readTree(output.resolve("evaluation-report.json").toFile());
        assertEquals(60, report.path("calls_evaluated").asInt());
        assertEquals(45, report.path("label_rows").asInt());
        assertEquals(0, report.path("schema_errors").size());
        assertEquals("PASS", report.path("missing_labels_treated_as").asText());

        JsonNode r6 = rule(report, "R6_AGENT_CONDUCT");
        assertEquals(5, r6.path("true_positives").asInt());
        assertEquals(0, r6.path("false_positives").asInt());
        assertEquals(1, r6.path("false_negatives").asInt());
        assertEquals(53, r6.path("true_negatives").asInt());
        assertEquals(1, r6.path("expected_review").asInt());
        assertEquals(3, r6.path("review_predictions").asInt());
        assertEquals("1.000000", r6.path("precision").asText());
        assertTrue(r6.path("precision_wilson_95").path("lower").asDouble() < 1.0);
        assertEquals(1, r6.path("review_on_expected_review").asInt());
        assertEquals(1, r6.path("review_on_expected_pass").asInt());

        JsonNode r7 = rule(report, "R7_LEDGER_AMOUNT");
        assertEquals(0, r7.path("false_negatives").asInt());
        assertEquals(0, r7.path("review_on_expected_pass").asInt());
    }

    @Test
    void reportsInvalidLabelSchemaWithoutChangingInputFiles() throws Exception {
        Path labels = tempDir.resolve("invalid-labels.csv");
        Files.writeString(labels, "call_id,rule_id,expected\nh-001,NOT_A_RULE,FAIL\n",
                StandardCharsets.UTF_8);
        byte[] before = Files.readAllBytes(labels);
        Path output = tempDir.resolve("invalid-evaluation");

        CliRun run = runCli(
                "evaluate",
                "--input", "data/holdout/calls.jsonl",
                "--labels", labels.toString(),
                "--policy", "policies/policy-v1.json",
                "--out", output.toString()
        );

        assertEquals(2, run.exitCode());
        assertTrue(run.stderr().contains("schema"));
        assertTrue(Files.isRegularFile(output.resolve("evaluation-report.json")));
        assertEquals(1, MAPPER.readTree(output.resolve("evaluation-report.json").toFile())
                .path("schema_errors").size());
        assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(labels)));
    }

    @Test
    void reportsQuarantinedCallRowsAsSchemaErrors() throws Exception {
        Path input = tempDir.resolve("invalid-calls.jsonl");
        Files.writeString(input, "{malformed\n", StandardCharsets.UTF_8);
        Path labels = tempDir.resolve("no-labels.csv");
        Files.writeString(labels, "call_id,rule_id,expected\n", StandardCharsets.UTF_8);
        Path output = tempDir.resolve("invalid-calls-evaluation");

        CliRun run = runCli(
                "evaluate",
                "--input", input.toString(),
                "--labels", labels.toString(),
                "--policy", "policies/policy-v1.json",
                "--out", output.toString()
        );

        assertEquals(2, run.exitCode());
        assertTrue(run.stderr().contains("quarantined"));
        JsonNode report = MAPPER.readTree(output.resolve("evaluation-report.json").toFile());
        assertEquals(1, report.path("schema_errors").size());
        assertEquals(0, report.path("rules").size());
    }

    @Test
    void usesNaWhenPrecisionAndRecallHaveZeroDenominators() throws Exception {
        Path input = tempDir.resolve("clean.jsonl");
        String cleanCall = Files.readAllLines(Path.of("data/holdout/calls.jsonl"),
                StandardCharsets.UTF_8).getFirst();
        Files.writeString(input, cleanCall + System.lineSeparator(), StandardCharsets.UTF_8);
        Path labels = tempDir.resolve("empty-labels.csv");
        Files.writeString(labels, "call_id,rule_id,expected\n", StandardCharsets.UTF_8);
        Path output = tempDir.resolve("empty-evaluation");

        CliRun run = runCli(
                "evaluate",
                "--input", input.toString(),
                "--labels", labels.toString(),
                "--policy", "policies/policy-v1.json",
                "--out", output.toString()
        );

        assertEquals(0, run.exitCode(), run.stderr());
        JsonNode report = MAPPER.readTree(output.resolve("evaluation-report.json").toFile());
        JsonNode r1 = rule(report, "R1_CONTACT_HOURS");
        assertEquals("n/a", r1.path("precision").asText());
        assertEquals("n/a", r1.path("recall").asText());
        assertEquals("n/a", r1.path("precision_wilson_95").path("lower").asText());
    }

    private static JsonNode rule(JsonNode report, String ruleId) {
        for (JsonNode rule : report.path("rules")) {
            if (ruleId.equals(rule.path("rule_id").asText())) {
                return rule;
            }
        }
        throw new AssertionError("Missing evaluation metrics for " + ruleId);
    }

    private static CliRun runCli(String... args) {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        VoiceGuardCli cli = new VoiceGuardCli(
                new com.voiceguard.engine.VoiceGuardEngine(),
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8)
        );
        int exitCode = cli.run(args);
        return new CliRun(exitCode, stdout.toString(StandardCharsets.UTF_8),
                stderr.toString(StandardCharsets.UTF_8));
    }

    private record CliRun(int exitCode, String stdout, String stderr) {
    }
}
