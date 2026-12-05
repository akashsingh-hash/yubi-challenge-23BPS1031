package com.voiceguard.policy;

import com.voiceguard.domain.Policy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
        assertTrue(policy.owedAmountPhrases().contains("overdue emi is"));
        assertTrue(policy.ledgerTools().contains("get_ledger"));
        assertTrue(policy.ledgerAmountFields().contains("overdue_amount"));
        assertTrue(policy.completedActionClaims().get("sent you a payment link").contains("send_payment_link"));
        assertTrue(policy.ambiguousActionClaimPhrases().contains("might have been scheduled"));
        assertTrue(policy.nonCompletedActionClaimPhrases().contains("have not sent the payment link"));
        assertEquals(2, policy.dailyContactCap());
        assertTrue(policy.r6ThreatPhrases().contains("i will send people to your house"));
        assertTrue(policy.r6AmbiguousPhrases().contains("i might tell your family about this matter"));
        assertTrue(policy.r6NegatedPhrases().contains("i will not threaten you"));
        assertTrue(policy.detectionConfig().riskSignalTerms().get("threat_verbs").contains("break"));
        assertTrue(policy.detectionConfig().languageMarkers().containsKey("hi-Latn"));
        assertTrue(policy.detectionConfig().languageMarkers().get("en").contains("payment"));
        assertTrue(policy.detectionConfig().completedActionSignals().containsKey("payment_link"));
        assertTrue(policy.detectionConfig().moneyNumberTerms().contains("thousand"));
        assertThrows(UnsupportedOperationException.class, () -> policy.debtDetailPhrases().add("mutated"));
        assertThrows(UnsupportedOperationException.class, () -> policy.lenderNames().get("lender-1").add("mutated"));
        assertThrows(UnsupportedOperationException.class,
                () -> policy.detectionConfig().riskSignalTerms().get("threat_verbs").add("mutated"));
    }

    @Test
    void bothPoliciesConfigureR5CapAndEnglishHinglishR6Phrases() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        for (String file : new String[]{"policies/policy-v1.json", "policies/policy-v2.json"}) {
            JsonNode root = mapper.readTree(Path.of(file).toFile());
            assertEquals(2, root.path("daily_contact_cap").asInt(), file);
            assertTrue(root.path("r6_threat_phrases").toString().contains("i will send people to your house"));
            assertTrue(root.path("r6_threat_phrases").toString().contains("main tumhare ghar log bhejunga"));
            assertTrue(root.path("r6_abuse_phrases").toString().contains("you are a useless idiot"));
            assertTrue(root.path("r6_abuse_phrases").toString().contains("tum bekaar bewakoof ho"));
            assertTrue(root.path("r6_third_party_disclosure_phrases").toString()
                    .contains("i will tell your employer about this matter"));
            assertTrue(root.path("r6_third_party_disclosure_phrases").toString()
                    .contains("main tumhare employer ko yeh baat bataunga"));
            assertTrue(root.path("r6_ambiguous_phrases").toString()
                    .contains("i might tell your family about this matter"));
            assertTrue(root.path("r6_negated_phrases").toString().contains("i will not threaten you"));
            assertTrue(root.path("r6_negated_phrases").toString().contains("will not threaten you"));
            assertTrue(root.path("r6_negated_phrases").toString().contains("main tumhe dhamki nahi dunga"));
            assertTrue(root.path("detection_signals").path("risk_signal_terms")
                    .path("third_parties").isArray());
            assertTrue(root.path("detection_signals").path("completed_actions")
                    .path("payment_link").path("completion_verbs").isArray());
        }
    }
}
