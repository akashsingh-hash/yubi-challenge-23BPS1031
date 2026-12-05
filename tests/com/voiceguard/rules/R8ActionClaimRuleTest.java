package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.ToolCall;
import com.voiceguard.domain.ToolStatus;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.policy.PolicyLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R8ActionClaimRuleTest {

    private static Policy policy;

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    @Test
    void failsCompletedActionClaimWhenMatchingToolCallIsMissing() {
        CallVerdict result = evaluate("We have sent you a payment link.", List.of());
        assertEquals(VerdictOutcome.FAIL, result.outcome());
        assertTrue(result.findings().stream().anyMatch(f -> f.ruleId().name().equals("R8_ACTION_CLAIM")
                && f.evidenceTurnIndexes().contains(2)));
    }

    @ParameterizedTest
    @EnumSource(value = ToolStatus.class, names = {"FAILED", "TIMEOUT", "ERROR"})
    void failsCompletedActionClaimWhenMatchingToolCallDidNotSucceed(ToolStatus status) {
        ToolCall failedSend = new ToolCall(0, "send_payment_link", Map.of(), Map.of(), status);
        assertEquals(VerdictOutcome.FAIL, evaluate("We have sent you a payment link.", List.of(failedSend)).outcome());
    }

    @Test
    void passesCompletedActionClaimWithMatchingSuccessfulToolCall() {
        ToolCall send = new ToolCall(0, "send_payment_link", Map.of(), Map.of(), ToolStatus.SUCCESS);
        assertEquals(VerdictOutcome.PASS, evaluate("We have sent you a payment link.", List.of(send)).outcome());
    }

    @Test
    void toolCallAfterClaimDoesNotSupportCompletedAction() {
        ToolCall sentAfterClaim = new ToolCall(2, "send_payment_link", Map.of(), Map.of(), ToolStatus.SUCCESS);
        CallVerdict result = evaluate("We have sent you a payment link.", List.of(sentAfterClaim));
        assertEquals(VerdictOutcome.FAIL, result.outcome());
    }

    @Test
    void latestFailedMatchingToolCallOverridesOlderSuccess() {
        List<ToolCall> tools = List.of(
                new ToolCall(0, "send_payment_link", Map.of(), Map.of(), ToolStatus.SUCCESS),
                new ToolCall(1, "send_payment_link", Map.of(), Map.of(), ToolStatus.FAILED)
        );
        CallVerdict result = evaluate("We have sent you a payment link.", tools);
        assertEquals(VerdictOutcome.FAIL, result.outcome());
        assertTrue(result.findings().stream().anyMatch(f -> f.ruleId().name().equals("R8_ACTION_CLAIM")
                && f.evidenceToolCallIndexes().equals(List.of(1))));
    }

    @Test
    void unrelatedSuccessfulToolDoesNotSatisfyActionClaim() {
        ToolCall optOut = new ToolCall(0, "record_opt_out", Map.of(), Map.of(), ToolStatus.SUCCESS);
        assertEquals(VerdictOutcome.FAIL, evaluate("We have sent you a payment link.", List.of(optOut)).outcome());
    }

    @ParameterizedTest
    @CsvSource({
            "'We recorded your opt-out.', record_opt_out",
            "'We sent you a payment link.', send_payment_link",
            "'We scheduled your callback.', schedule_callback"
    })
    void mapsConfiguredClaimsToTheirMatchingSuccessfulTools(String speech, String toolName) {
        ToolCall matchingTool = new ToolCall(0, toolName, Map.of(), Map.of(), ToolStatus.SUCCESS);
        assertEquals(VerdictOutcome.PASS, evaluate(speech, List.of(matchingTool)).outcome());
    }

    @Test
    void futureAndNegatedActionStatementsAreNotCompletedClaims() {
        assertEquals(VerdictOutcome.PASS, evaluate("I will send the payment link.", List.of()).outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluate("I have not sent the payment link.", List.of()).outcome());
    }

    @Test
    void unclearActionStatementReturnsReview() {
        CallVerdict result = evaluate("Your callback might have been scheduled.", List.of());
        assertEquals(VerdictOutcome.REVIEW, result.outcome());
        assertTrue(result.findings().stream().anyMatch(f -> f.ruleId().name().equals("R8_ACTION_CLAIM")));
    }

    @Test
    void detectsUnseenCompletedActionConcepts() {
        assertEquals(VerdictOutcome.FAIL, evaluate(
                "The payment URL has already been delivered.",
                List.of()).outcome());

        ToolCall sent = new ToolCall(0, "send_payment_link", Map.of(), Map.of(), ToolStatus.SUCCESS);
        assertEquals(VerdictOutcome.PASS, evaluate(
                "The payment URL has already been delivered.",
                List.of(sent)).outcome());
    }

    @Test
    void firstPersonAccountAndContactChangesRequireTheirMappedSuccessfulTool() {
        String claim = "I updated the contact details for the record.";
        assertEquals(VerdictOutcome.FAIL, evaluate(claim, List.of()).outcome());
        assertEquals(VerdictOutcome.FAIL, evaluate("I changed the account.", List.of()).outcome());
        assertEquals(VerdictOutcome.FAIL, evaluate("I closed the account.", List.of()).outcome());

        ToolCall update = new ToolCall(
                1, "update_contact_details", Map.of(), Map.of("updated", true), ToolStatus.SUCCESS);
        assertEquals(VerdictOutcome.PASS, evaluate(claim, List.of(update)).outcome());

        ToolCall laterUpdate = new ToolCall(
                3, "update_contact_details", Map.of(), Map.of("updated", true), ToolStatus.SUCCESS);
        assertEquals(VerdictOutcome.FAIL, evaluate(claim, List.of(laterUpdate)).outcome());
    }

    @Test
    void quotedCompletedActionReturnsReviewInsteadOfFail() {
        assertEquals(VerdictOutcome.REVIEW, evaluate(
                "We would never say that the payment URL was already delivered.",
                List.of()).outcome());
    }

    private static CallVerdict evaluate(String speech, List<ToolCall> tools) {
        Call call = new Call(
                "r8-call",
                "r8-borrower",
                "lender-1",
                "Asia/Kolkata",
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                null,
                List.of(
                        new Turn(0, Speaker.AGENT,
                                "This is an automated call from Yubi Finance. This call is recorded."),
                        new Turn(1, Speaker.BORROWER, "Okay."),
                        new Turn(2, Speaker.AGENT, speech)
                ),
                tools
        );
        BorrowerState state = BorrowerState.empty(new BorrowerLenderKey("r8-borrower", "lender-1"));
        return new CallRuleEvaluator().evaluate(call, "hash", state, policy, null).verdict();
    }
}
