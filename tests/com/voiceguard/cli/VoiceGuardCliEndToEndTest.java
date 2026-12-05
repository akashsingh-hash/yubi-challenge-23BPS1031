package com.voiceguard.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.ingest.CanonicalHasher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoiceGuardCliEndToEndTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void cliProducesStableVerdictsAndByteIdenticalOutputsAcrossShuffledInputs() throws Exception {
        Path sampleInput = Path.of("data/sample/calls.jsonl");
        Path policyPath = Path.of("policies/policy-v1.json");
        Path baselineOut = tempDir.resolve("baseline");

        int exitCode = runCli(sampleInput, policyPath, baselineOut);
        assertEquals(0, exitCode);

        Path baselineVerdicts = baselineOut.resolve("verdicts.jsonl");
        Path baselineAudit = baselineOut.resolve("audit.jsonl");
        Path baselineSummary = baselineOut.resolve("summary.json");
        assertTrue(Files.isRegularFile(baselineVerdicts));
        assertTrue(Files.isRegularFile(baselineAudit));
        assertTrue(Files.isRegularFile(baselineSummary));

        byte[] expectedVerdictsBytes = Files.readAllBytes(baselineVerdicts);
        byte[] expectedAuditBytes = Files.readAllBytes(baselineAudit);
        byte[] expectedSummaryBytes = Files.readAllBytes(baselineSummary);

        // Verify summary counts and quarantined records appearing as REVIEW
        JsonNode summaryNode = MAPPER.readTree(expectedSummaryBytes);
        assertEquals("v1", summaryNode.get("policy_version").asText());
        // Calls 016-018 exercise the daily cap; calls 019-023 exercise R6 conduct phrases.
        assertEquals(23, summaryNode.get("total_accepted_calls").asInt());
        assertEquals(2, summaryNode.get("duplicate_count").asInt());
        assertEquals(4, summaryNode.get("quarantined_count").asInt());
        assertEquals(26, summaryNode.get("total_verdicts").asInt());
        assertEquals(6, summaryNode.path("verdict_counts").path("PASS").asInt());
        assertEquals(10, summaryNode.path("verdict_counts").path("REVIEW").asInt());
        assertEquals(10, summaryNode.path("verdict_counts").path("FAIL").asInt());
        assertEquals(6, summaryNode.path("findings_by_rule").path("R7_LEDGER_AMOUNT").asInt());
        assertEquals(2, summaryNode.path("findings_by_rule").path("R8_ACTION_CLAIM").asInt());
        assertEquals(2, summaryNode.path("findings_by_rule").path("R5_DAILY_CONTACT_CAP").asInt());
        assertEquals(5, summaryNode.path("findings_by_rule").path("R6_AGENT_CONDUCT").asInt());

        List<String> verdictLines = Files.readAllLines(baselineVerdicts, StandardCharsets.UTF_8);
        assertEquals(26, verdictLines.size());

        List<String> keys = new ArrayList<>();
        String badJsonHash = CanonicalHasher.sha256Hex("{\"call_id\": \"broken-json\", \"turns\": [");
        boolean foundBadJsonReview = false;
        boolean foundBadEnumReview = false;
        boolean foundConflictingReview = false;
        boolean foundR7MatchPass = false;
        boolean foundR7MismatchFail = false;
        boolean foundR8SuccessfulToolPass = false;
        boolean foundR8LateToolFail = false;
        boolean foundR8MissingToolFail = false;
        boolean foundR5WithinCap = false;
        boolean foundR5ExceededCap = false;
        boolean foundR6ThreatFail = false;
        boolean foundR6AbuseFail = false;
        boolean foundR6ThirdPartyDisclosureFail = false;
        boolean foundR6AmbiguousReview = false;
        boolean foundR6NegatedThreatReview = false;
        boolean foundPass = false;
        boolean foundFail = false;
        boolean foundReview = false;
        Map<String, String> owedStatements = Map.of(
                "call-001", "Your overdue EMI is 4500.",
                "call-003", "Your overdue amount is 3200.",
                "call-009", "Your EMI is 1500."
        );

        for (String line : verdictLines) {
            JsonNode node = MAPPER.readTree(line);
            String key = node.get("key").asText();
            String outcome = node.get("outcome").asText();
            keys.add(key);
            foundPass |= VerdictOutcome.PASS.name().equals(outcome);
            foundFail |= VerdictOutcome.FAIL.name().equals(outcome);
            foundReview |= VerdictOutcome.REVIEW.name().equals(outcome);
            if (VerdictOutcome.FAIL.name().equals(outcome)) {
                boolean hasEvidence = false;
                for (JsonNode finding : node.path("findings")) {
                    hasEvidence |= finding.path("evidence_turn_indexes").size() > 0
                            || finding.path("evidence_tool_call_indexes").size() > 0
                            || finding.path("evidence_call_fields").size() > 0;
                }
                assertTrue(hasEvidence, "FAIL verdict must cite evidence: " + key);
            }
            if (key.equals(badJsonHash)) {
                assertEquals(VerdictOutcome.REVIEW.name(), outcome);
                foundBadJsonReview = true;
            }
            if (key.equals("call-bad-enum")) {
                assertEquals(VerdictOutcome.REVIEW.name(), outcome);
                foundBadEnumReview = true;
            }
            if (key.equals("call-conflict")) {
                assertEquals(VerdictOutcome.REVIEW.name(), outcome);
                foundConflictingReview = true;
            }
            if (key.equals("call-012")) {
                assertEquals(VerdictOutcome.FAIL.name(), outcome);
                assertTrue(node.get("findings").toString().contains("R7_LEDGER_AMOUNT"));
                foundR7MismatchFail = true;
            }
            if (key.equals("call-011")) {
                assertEquals(VerdictOutcome.PASS.name(), outcome);
                foundR7MatchPass = true;
            }
            if (key.equals("call-013")) {
                assertEquals(VerdictOutcome.FAIL.name(), outcome);
                assertTrue(node.get("findings").toString().contains("R8_ACTION_CLAIM"));
                foundR8MissingToolFail = true;
            }
            if (key.equals("call-014")) {
                assertEquals(VerdictOutcome.FAIL.name(), outcome);
                assertTrue(node.get("findings").toString().contains("R8_ACTION_CLAIM"));
                foundR8LateToolFail = true;
            }
            if (key.equals("call-015")) {
                assertEquals(VerdictOutcome.PASS.name(), outcome);
                foundR8SuccessfulToolPass = true;
            }
            if (key.equals("call-016") || key.equals("call-017")) {
                assertEquals(VerdictOutcome.PASS.name(), outcome);
                assertFalse(node.get("findings").toString().contains("R5_DAILY_CONTACT_CAP"));
                foundR5WithinCap = true;
            }
            if (key.equals("call-018")) {
                assertEquals(VerdictOutcome.FAIL.name(), outcome);
                assertTrue(node.get("findings").toString().contains("R5_DAILY_CONTACT_CAP"));
                assertTrue(ruleFinding(node, "R5_DAILY_CONTACT_CAP")
                        .path("evidence_call_fields").toString().contains("started_at"));
                foundR5ExceededCap = true;
            }
            if (key.equals("call-019") || key.equals("call-020") || key.equals("call-021")) {
                assertEquals(VerdictOutcome.FAIL.name(), outcome);
                assertTrue(node.get("findings").toString().contains("R6_AGENT_CONDUCT"));
                assertEquals(1, ruleFinding(node, "R6_AGENT_CONDUCT")
                        .path("evidence_turn_indexes").get(0).asInt());
                if (key.equals("call-019")) {
                    foundR6ThreatFail = true;
                } else if (key.equals("call-020")) {
                    foundR6AbuseFail = true;
                } else {
                    foundR6ThirdPartyDisclosureFail = true;
                }
            }
            if (key.equals("call-022")) {
                assertEquals(VerdictOutcome.REVIEW.name(), outcome);
                assertTrue(node.get("findings").toString().contains("R6_AGENT_CONDUCT"));
                assertEquals(1, ruleFinding(node, "R6_AGENT_CONDUCT")
                        .path("evidence_turn_indexes").get(0).asInt());
                foundR6AmbiguousReview = true;
            }
            if (key.equals("call-023")) {
                assertEquals(VerdictOutcome.REVIEW.name(), outcome);
                assertTrue(node.get("findings").toString().contains("R6_AGENT_CONDUCT"));
                foundR6NegatedThreatReview = true;
            }
            if (owedStatements.containsKey(key)) {
                assertEquals(VerdictOutcome.REVIEW.name(), outcome);
                assertTrue(node.get("findings").toString().contains(owedStatements.get(key)));
            }
        }
        assertTrue(foundBadJsonReview);
        assertTrue(foundBadEnumReview);
        assertTrue(foundConflictingReview);
        assertTrue(foundR7MatchPass);
        assertTrue(foundR7MismatchFail);
        assertTrue(foundR8SuccessfulToolPass);
        assertTrue(foundR8LateToolFail);
        assertTrue(foundR8MissingToolFail);
        assertTrue(foundR5WithinCap);
        assertTrue(foundR5ExceededCap);
        assertTrue(foundR6ThreatFail);
        assertTrue(foundR6AbuseFail);
        assertTrue(foundR6ThirdPartyDisclosureFail);
        assertTrue(foundR6AmbiguousReview);
        assertTrue(foundR6NegatedThreatReview);
        assertTrue(foundPass);
        assertTrue(foundFail);
        assertTrue(foundReview);

        // Verify verdicts.jsonl is sorted stably by key
        List<String> sortedKeys = new ArrayList<>(keys);
        Collections.sort(sortedKeys);
        assertEquals(sortedKeys, keys);

        // Shuffle input lines across multiple seeds and assert byte-identical outputs
        List<String> originalLines = Files.readAllLines(sampleInput, StandardCharsets.UTF_8);
        for (long seed : List.of(7L, 42L, 1337L, 20261204L)) {
            List<String> shuffled = new ArrayList<>(originalLines);
            Collections.shuffle(shuffled, new Random(seed));
            Path shuffledInput = tempDir.resolve("shuffled-" + seed + ".jsonl");
            Files.write(shuffledInput, shuffled, StandardCharsets.UTF_8);

            Path shuffledOut = tempDir.resolve("out-" + seed);
            assertEquals(0, runCli(shuffledInput, policyPath, shuffledOut));

            assertArrayEquals(expectedVerdictsBytes, Files.readAllBytes(shuffledOut.resolve("verdicts.jsonl")));
            assertArrayEquals(expectedAuditBytes, Files.readAllBytes(shuffledOut.resolve("audit.jsonl")));
            assertArrayEquals(expectedSummaryBytes, Files.readAllBytes(shuffledOut.resolve("summary.json")));
        }
    }

    @Test
    void multiThreadedEvaluationProducesByteIdenticalOutputs() throws Exception {
        Path input = Path.of("data/sample/calls.jsonl");
        Path policy = Path.of("policies/policy-v1.json");
        Path sequentialOutput = tempDir.resolve("sequential-output");
        Path parallelOutput = tempDir.resolve("parallel-output");
        Path shuffledInput = tempDir.resolve("parallel-shuffled.jsonl");

        assertEquals(0, runCli(input, policy, sequentialOutput));
        List<String> shuffledLines = new ArrayList<>(Files.readAllLines(input, StandardCharsets.UTF_8));
        Collections.shuffle(shuffledLines, new Random(20261205L));
        Files.write(shuffledInput, shuffledLines, StandardCharsets.UTF_8);
        CliRun parallelRun = runCliArgs(
                "--input", shuffledInput.toString(),
                "--policy", policy.toString(),
                "--out", parallelOutput.toString(),
                "--threads", "4"
        );
        assertEquals(0, parallelRun.exitCode(), parallelRun.stderr());

        for (String file : List.of("verdicts.jsonl", "summary.json", "audit.jsonl")) {
            assertArrayEquals(
                    Files.readAllBytes(sequentialOutput.resolve(file)),
                    Files.readAllBytes(parallelOutput.resolve(file)),
                    file
            );
        }
    }

    @Test
    void threadCountMustBePositiveInteger() {
        for (String[] args : List.of(
                new String[]{"--threads"},
                new String[]{"--threads", "0"},
                new String[]{"--threads", "not-a-number"},
                new String[]{"--threads", "65"}
        )) {
            CliRun result = runCliArgs(args);
            assertEquals(2, result.exitCode());
            assertTrue(result.stderr().contains("--threads"));
        }
    }

    @Test
    void writesHashChainedAuditAndVerifyDetectsTampering() throws Exception {
        Path output = tempDir.resolve("audit");
        assertEquals(0, runCli(
                Path.of("data/sample/calls.jsonl"),
                Path.of("policies/policy-v1.json"),
                output
        ));

        Path auditFile = output.resolve("audit.jsonl");
        assertTrue(Files.isRegularFile(auditFile));
        List<String> auditLines = Files.readAllLines(auditFile, StandardCharsets.UTF_8);
        assertEquals(26, auditLines.size());

        JsonNode summary = MAPPER.readTree(Files.readAllBytes(output.resolve("summary.json")));
        assertEquals(auditLines.size(), summary.path("audit_record_count").asInt());
        assertEquals(
                MAPPER.readTree(auditLines.getLast()).path("record_hash").asText(),
                summary.path("audit_head_hash").asText()
        );

        String previousHash = "0".repeat(64);
        for (String line : auditLines) {
            JsonNode record = MAPPER.readTree(line);
            assertEquals(previousHash, record.path("previous_hash").asText());
            assertEquals(64, record.path("verdict_hash").asText().length());
            assertEquals(64, record.path("record_hash").asText().length());
            assertTrue(record.path("verdict").isObject());
            assertFalse(record.has("timestamp"));
            previousHash = record.path("record_hash").asText();
        }

        CliRun verification = runCliArgs("verify", "--out", output.toString());
        assertEquals(0, verification.exitCode());
        assertTrue(verification.stdout().contains("Audit verification passed"));

        assertTamperedAuditFailsVerification(output, "edit");
        assertTamperedAuditFailsVerification(output, "delete");
        assertTamperedAuditFailsVerification(output, "reorder");
        assertTamperedAuditFailsVerification(output, "truncate");
    }

    @Test
    void replayWritesStableDiffContainingChangedOutcomesAndFindings() throws Exception {
        Path policyA = Path.of("policies/policy-v1.json");
        Path policyB = Path.of("policies/policy-v2.json");
        Path firstOutput = tempDir.resolve("replay-first");
        Path secondOutput = tempDir.resolve("replay-second");

        CliRun firstRun = runCliArgs(
                "replay",
                "--input", "data/sample/calls.jsonl",
                "--policy-a", policyA.toString(),
                "--policy-b", policyB.toString(),
                "--out", firstOutput.toString()
        );
        assertEquals(0, firstRun.exitCode(), firstRun.stderr());

        byte[] expectedDiff = Files.readAllBytes(firstOutput.resolve("replay-diff.json"));
        JsonNode diff = MAPPER.readTree(expectedDiff);
        assertEquals("v1", diff.path("policy_a_version").asText(), diff.toPrettyString());
        assertEquals("v2", diff.path("policy_b_version").asText(), diff.toPrettyString());
        List<JsonNode> changes = new ArrayList<>();
        diff.path("changed_verdicts").forEach(changes::add);
        List<String> changedKeys = changes.stream().map(change -> change.path("key").asText()).toList();
        List<String> sortedKeys = new ArrayList<>(changedKeys);
        Collections.sort(sortedKeys);
        assertEquals(sortedKeys, changedKeys);

        JsonNode changedOutcome = changes.stream()
                .filter(change -> change.path("key").asText().equals("call-011"))
                .findFirst()
                .orElseThrow();
        assertEquals("PASS", changedOutcome.path("policy_a").path("outcome").asText());
        assertEquals("FAIL", changedOutcome.path("policy_b").path("outcome").asText());
        assertTrue(changedOutcome.path("policy_b").path("findings").toString().contains("R1_CONTACT_HOURS"));

        JsonNode changedFinding = changes.stream()
                .filter(change -> change.path("key").asText().equals("call-012"))
                .findFirst()
                .orElseThrow();
        assertEquals("FAIL", changedFinding.path("policy_a").path("outcome").asText());
        assertEquals("FAIL", changedFinding.path("policy_b").path("outcome").asText());
        assertTrue(changedFinding.path("policy_b").path("findings").toString().contains("R1_CONTACT_HOURS"));
        assertEquals(15, changes.size());

        CliRun secondRun = runCliArgs(
                "replay",
                "--input", "data/sample/calls.jsonl",
                "--policy-a", policyA.toString(),
                "--policy-b", policyB.toString(),
                "--out", secondOutput.toString()
        );
        assertEquals(0, secondRun.exitCode(), secondRun.stderr());
        assertArrayEquals(expectedDiff, Files.readAllBytes(secondOutput.resolve("replay-diff.json")));
    }

    private void assertTamperedAuditFailsVerification(Path sourceOutput, String tamper) throws Exception {
        Path tamperedOutput = tempDir.resolve("tampered-" + tamper);
        Files.createDirectories(tamperedOutput);
        Files.copy(sourceOutput.resolve("summary.json"), tamperedOutput.resolve("summary.json"));
        List<String> lines = new ArrayList<>(Files.readAllLines(
                sourceOutput.resolve("audit.jsonl"), StandardCharsets.UTF_8));

        switch (tamper) {
            case "edit" -> {
                ObjectNode record = (ObjectNode) MAPPER.readTree(lines.getFirst());
                ((ObjectNode) record.get("verdict")).put("key", "edited-key");
                lines.set(0, MAPPER.writeValueAsString(record));
            }
            case "delete" -> lines.remove(1);
            case "reorder" -> Collections.swap(lines, 0, 1);
            case "truncate" -> lines.removeLast();
            default -> throw new IllegalArgumentException("Unknown tampering case: " + tamper);
        }
        Files.write(tamperedOutput.resolve("audit.jsonl"), lines, StandardCharsets.UTF_8);

        CliRun result = runCliArgs("verify", "--out", tamperedOutput.toString());
        assertEquals(1, result.exitCode(), "Tampering case should fail: " + tamper);
        assertTrue(result.stderr().contains("Audit verification failed"), result.stderr());
    }

    private static int runCli(Path input, Path policy, Path outDir) {
        return runCliArgs(
                "--input", input.toString(),
                "--policy", policy.toString(),
                "--out", outDir.toString()
        ).exitCode();
    }

    private static JsonNode ruleFinding(JsonNode verdict, String ruleId) {
        for (JsonNode finding : verdict.path("findings")) {
            if (ruleId.equals(finding.path("rule_id").asText())) {
                return finding;
            }
        }
        throw new AssertionError("Missing finding for " + ruleId);
    }

    private static CliRun runCliArgs(String... args) {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        VoiceGuardCli cli = new VoiceGuardCli(
                new com.voiceguard.engine.VoiceGuardEngine(),
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8)
        );
        int exitCode = cli.run(args);
        return new CliRun(exitCode, stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
    }

    private record CliRun(int exitCode, String stdout, String stderr) {
    }
}
