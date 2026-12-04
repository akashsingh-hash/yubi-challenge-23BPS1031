package com.voiceguard.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
        Path baselineSummary = baselineOut.resolve("summary.json");
        assertTrue(Files.isRegularFile(baselineVerdicts));
        assertTrue(Files.isRegularFile(baselineSummary));

        byte[] expectedVerdictsBytes = Files.readAllBytes(baselineVerdicts);
        byte[] expectedSummaryBytes = Files.readAllBytes(baselineSummary);

        // Verify summary counts and quarantined records appearing as REVIEW
        JsonNode summaryNode = MAPPER.readTree(expectedSummaryBytes);
        assertEquals("v1", summaryNode.get("policy_version").asText());
        // Call 014 now fails due to late tool timing; call 015 adds one correctly ordered PASS.
        assertEquals(15, summaryNode.get("total_accepted_calls").asInt());
        assertEquals(1, summaryNode.get("duplicate_count").asInt());
        assertEquals(4, summaryNode.get("quarantined_count").asInt());
        assertEquals(18, summaryNode.get("total_verdicts").asInt());
        assertEquals(4, summaryNode.path("verdict_counts").path("PASS").asInt());
        assertEquals(8, summaryNode.path("verdict_counts").path("REVIEW").asInt());
        assertEquals(6, summaryNode.path("verdict_counts").path("FAIL").asInt());
        assertEquals(6, summaryNode.path("findings_by_rule").path("R7_LEDGER_AMOUNT").asInt());
        assertEquals(2, summaryNode.path("findings_by_rule").path("R8_ACTION_CLAIM").asInt());

        List<String> verdictLines = Files.readAllLines(baselineVerdicts, StandardCharsets.UTF_8);
        assertEquals(18, verdictLines.size());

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
            assertArrayEquals(expectedSummaryBytes, Files.readAllBytes(shuffledOut.resolve("summary.json")));
        }
    }

    private static int runCli(Path input, Path policy, Path outDir) {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        VoiceGuardCli cli = new VoiceGuardCli(
                new com.voiceguard.engine.VoiceGuardEngine(),
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8)
        );
        return cli.run(new String[]{
                "--input", input.toString(),
                "--policy", policy.toString(),
                "--out", outDir.toString()
        });
    }
}
