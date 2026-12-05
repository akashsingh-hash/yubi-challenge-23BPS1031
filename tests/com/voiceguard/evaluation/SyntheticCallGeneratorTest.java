package com.voiceguard.evaluation;

import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.engine.BatchEvaluationResult;
import com.voiceguard.engine.VoiceGuardEngine;
import com.voiceguard.policy.PolicyLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyntheticCallGeneratorTest {

    @TempDir
    Path tempDir;

    @Test
    void sameSeedProducesValidUniqueCallsWithStablePassingVerdicts() throws Exception {
        Path first = tempDir.resolve("first.jsonl");
        Path second = tempDir.resolve("second.jsonl");
        Path differentSeed = tempDir.resolve("different-seed.jsonl");
        SyntheticCallGenerator.write(first, 20, 42L);
        SyntheticCallGenerator.write(second, 20, 42L);
        SyntheticCallGenerator.write(differentSeed, 20, 43L);

        assertArrayEquals(Files.readAllBytes(first), Files.readAllBytes(second));
        assertFalse(java.util.Arrays.equals(
                Files.readAllBytes(first), Files.readAllBytes(differentSeed)));

        List<String> lines = Files.readAllLines(first, StandardCharsets.UTF_8);
        assertEquals(20, lines.size());

        BatchEvaluationResult result = new VoiceGuardEngine().evaluateLines(
                lines,
                new PolicyLoader().load(Path.of("policies/policy-v1.json"))
        );
        assertEquals(20, result.summary().totalAcceptedCalls());
        assertEquals(0, result.summary().duplicateCount());
        assertEquals(0, result.summary().quarantinedCount());
        assertEquals(20, result.summary().totalVerdicts());
        assertTrue(result.verdicts().stream().allMatch(v -> v.outcome() == VerdictOutcome.PASS));
    }
}
