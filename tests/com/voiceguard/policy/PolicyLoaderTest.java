package com.voiceguard.policy;

import com.voiceguard.domain.Policy;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PolicyLoaderTest {

    @Test
    void loadsPolicyV1FromJsonFile() throws Exception {
        Policy policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));

        assertEquals("v1", policy.version());
        assertEquals(LocalTime.of(8, 0), policy.contactWindowStart());
        assertEquals(LocalTime.of(19, 0), policy.contactWindowEnd());
        assertEquals(2, policy.shortCallMaxAgentTurns());
        assertTrue(policy.requireAutomationDisclosure());
        assertTrue(policy.requireLenderDisclosure());
        assertTrue(policy.requireRecordingDisclosure());

        assertTrue(policy.lenderNames().get("lender-1").contains("Yubi Finance"));
        assertFalse(policy.debtDetailPhrases().isEmpty());
        assertFalse(policy.debtDemandPhrases().isEmpty());
        assertFalse(policy.automationDisclosurePhrases().isEmpty());
        assertFalse(policy.recordingDisclosurePhrases().isEmpty());
        assertFalse(policy.optOutPhrases().isEmpty());
        assertFalse(policy.optOutNegationPhrases().isEmpty());
        assertFalse(policy.ambiguousOptOutPhrases().isEmpty());

        assertThrows(UnsupportedOperationException.class, () -> policy.debtDetailPhrases().add("mutated"));
        assertThrows(UnsupportedOperationException.class, () -> policy.lenderNames().get("lender-1").add("mutated"));
    }
}
