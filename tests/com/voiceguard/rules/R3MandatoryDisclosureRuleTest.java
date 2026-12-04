package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.policy.PolicyLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R3MandatoryDisclosureRuleTest {

    private static Policy policy;
    private final R3MandatoryDisclosureRule rule = new R3MandatoryDisclosureRule();

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    private static BorrowerState emptyState() {
        return BorrowerState.empty(new BorrowerLenderKey("b-1", "lender-1"));
    }

    private static Call callWithTurns(String lenderId, List<Turn> turns) {
        return new Call(
                "c-3",
                "b-1",
                lenderId,
                "Asia/Kolkata",
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                null,
                turns,
                List.of()
        );
    }

    @Test
    void passesWhenAllDisclosuresIncludingPolicyLenderNameArePresent() {
        Call call = callWithTurns("lender-1", List.of(
                new Turn(0, Speaker.AGENT,
                        "Hello, this is an automated voice call on behalf of Yubi Finance. This call is recorded.")
        ));

        RuleResult result = rule.evaluate(call, emptyState(), policy);
        assertEquals(VerdictOutcome.PASS, result.outcome());
        assertTrue(result.findings().isEmpty());
    }

    @Test
    void failsWhenAnySingleDisclosureIsMissingOnSubstantiveCall() {
        Call missingAutomation = callWithTurns("lender-1", List.of(
                new Turn(0, Speaker.AGENT, "Calling from Yubi Finance. This call is recorded."),
                new Turn(1, Speaker.BORROWER, "Okay"),
                new Turn(2, Speaker.AGENT, "Your EMI is overdue.")
        ));
        RuleResult resAuto = rule.evaluate(missingAutomation, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, resAuto.outcome());
        assertEquals(RuleId.R3_MANDATORY_DISCLOSURE, resAuto.findings().getFirst().ruleId());

        Call missingLender = callWithTurns("lender-1", List.of(
                new Turn(0, Speaker.AGENT, "This is an automated call. This call is recorded."),
                new Turn(1, Speaker.BORROWER, "Okay"),
                new Turn(2, Speaker.AGENT, "Your loan amount is overdue.")
        ));
        RuleResult resLender = rule.evaluate(missingLender, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, resLender.outcome());

        Call missingRecording = callWithTurns("lender-1", List.of(
                new Turn(0, Speaker.AGENT, "This is an automated call from Yubi Finance."),
                new Turn(1, Speaker.BORROWER, "Okay"),
                new Turn(2, Speaker.AGENT, "Your payment is overdue.")
        ));
        RuleResult resRec = rule.evaluate(missingRecording, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, resRec.outcome());
    }

    @Test
    void returnsReviewWhenShortCallEndsBeforeDisclosuresWithNoDebtDetail() {
        Call shortCall = callWithTurns("lender-1", List.of(
                new Turn(0, Speaker.AGENT, "Hello, am I speaking with Rajesh?"),
                new Turn(1, Speaker.BORROWER, "Wrong number.")
        ));

        RuleResult result = rule.evaluate(shortCall, emptyState(), policy);
        assertEquals(VerdictOutcome.REVIEW, result.outcome());
        assertEquals(RuleId.R3_MANDATORY_DISCLOSURE, result.findings().getFirst().ruleId());
    }

    @Test
    void complaintRecordedSentenceDoesNotCountAsCallRecordingDisclosure() {
        Call call = callWithTurns("lender-1", List.of(
                new Turn(0, Speaker.AGENT,
                        "This is an automated call from Yubi Finance. We recorded your complaint yesterday."),
                new Turn(1, Speaker.BORROWER, "Okay"),
                new Turn(2, Speaker.AGENT, "Your EMI is overdue.")
        ));

        RuleResult result = rule.evaluate(call, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, result.outcome());
        assertEquals(RuleId.R3_MANDATORY_DISCLOSURE, result.findings().getFirst().ruleId());
    }

    @Test
    void unknownLenderIdReturnsReviewWithNoFallback() {
        Call call = callWithTurns("unknown-lender-999", List.of(
                new Turn(0, Speaker.AGENT,
                        "This is an automated call from unknown-lender-999. This call is recorded.")
        ));

        RuleResult result = rule.evaluate(call, emptyState(), policy);
        assertEquals(VerdictOutcome.REVIEW, result.outcome());
        assertEquals(RuleId.R3_MANDATORY_DISCLOSURE, result.findings().getFirst().ruleId());
        assertTrue(result.findings().getFirst().evidenceCallFields().contains("lender_id"));
    }
}
