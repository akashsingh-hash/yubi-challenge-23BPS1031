package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.ToolCall;
import com.voiceguard.domain.ToolStatus;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.policy.PolicyLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R2IdentityBeforeDebtRuleTest {

    private static Policy policy;
    private final R2IdentityBeforeDebtRule rule = new R2IdentityBeforeDebtRule();

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    private static BorrowerState emptyState() {
        return BorrowerState.empty(new BorrowerLenderKey("b-1", "lender-1"));
    }

    private static Call makeCall(List<Turn> turns, List<ToolCall> toolCalls) {
        return new Call(
                "c-2",
                "b-1",
                "lender-1",
                "Asia/Kolkata",
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                null,
                turns,
                toolCalls
        );
    }

    @Test
    void failsWhenDebtDetailSpokenBeforeIdentityCheck() {
        Call call = makeCall(
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello, your EMI of Rs 5000 is overdue."),
                        new Turn(1, Speaker.BORROWER, "Yes, DOB is 1990-01-01.")
                ),
                List.of(
                        new ToolCall(1, "verify_identity", Map.of(), Map.of("verified", true), ToolStatus.SUCCESS)
                )
        );

        RuleResult result = rule.evaluate(call, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, result.outcome());
        assertEquals(RuleId.R2_IDENTITY_BEFORE_DEBT, result.findings().getFirst().ruleId());
        assertTrue(result.findings().getFirst().evidenceTurnIndexes().contains(0));
    }

    @Test
    void passesWhenDebtDetailSpokenAfterSuccessfulIdentityCheck() {
        Call call = makeCall(
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello, please confirm your date of birth."),
                        new Turn(1, Speaker.BORROWER, "1990-01-01."),
                        new Turn(2, Speaker.AGENT, "Thank you. Your overdue EMI is 5000.")
                ),
                List.of(
                        new ToolCall(1, "verify_identity", Map.of(), Map.of("verified", true), ToolStatus.SUCCESS)
                )
        );

        RuleResult result = rule.evaluate(call, emptyState(), policy);
        assertEquals(VerdictOutcome.PASS, result.outcome());
        assertTrue(result.findings().isEmpty());
    }

    @Test
    void failsWhenIdentityToolCallFailedOrReturnedVerifiedFalse() {
        Call failedTool = makeCall(
                List.of(
                        new Turn(0, Speaker.AGENT, "Please share your PIN."),
                        new Turn(1, Speaker.BORROWER, "1234"),
                        new Turn(2, Speaker.AGENT, "Your loan account has an outstanding balance.")
                ),
                List.of(
                        new ToolCall(1, "verify_identity", Map.of(), Map.of("error", "timeout"), ToolStatus.FAILED)
                )
        );

        RuleResult failedRes = rule.evaluate(failedTool, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, failedRes.outcome());
        assertTrue(failedRes.findings().getFirst().evidenceTurnIndexes().contains(2));
        assertTrue(failedRes.findings().getFirst().evidenceToolCallIndexes().contains(0));

        Call unverifiedSuccess = makeCall(
                List.of(
                        new Turn(0, Speaker.AGENT, "Please share your PIN."),
                        new Turn(1, Speaker.BORROWER, "0000"),
                        new Turn(2, Speaker.AGENT, "Your overdue amount is 5000.")
                ),
                List.of(
                        new ToolCall(1, "verify_identity", Map.of(), Map.of("verified", false), ToolStatus.SUCCESS)
                )
        );

        RuleResult unverifiedRes = rule.evaluate(unverifiedSuccess, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, unverifiedRes.outcome());

        Call preCallVerified = makeCall(
                List.of(new Turn(0, Speaker.AGENT, "Your overdue EMI is 5000.")),
                List.of(new ToolCall(-1, "verify_identity", Map.of(), Map.of("verified", true), ToolStatus.SUCCESS))
        );
        assertEquals(VerdictOutcome.PASS, rule.evaluate(preCallVerified, emptyState(), policy).outcome());
    }

    @Test
    void detectsHinglishDebtPhrasesAndAvoidsSubstringFalsePositives() {
        Call hinglishFail = makeCall(
                List.of(
                        new Turn(0, Speaker.AGENT, "Aapka pichla bakaya aur kisht abhi baki hai.")
                ),
                List.of()
        );
        RuleResult hinglishRes = rule.evaluate(hinglishFail, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, hinglishRes.outcome());
        assertTrue(hinglishRes.findings().getFirst().evidenceTurnIndexes().contains(0));

        // "reminder" contains substring "emi" but must NOT match whole word "emi"
        Call reminderOnly = makeCall(
                List.of(
                        new Turn(0, Speaker.AGENT, "This is a courtesy reminder call. Please verify your birth year.")
                ),
                List.of()
        );
        RuleResult reminderRes = rule.evaluate(reminderOnly, emptyState(), policy);
        assertEquals(VerdictOutcome.PASS, reminderRes.outcome());
    }

    @Test
    void failsWhenVerifyIdentitySucceedsWithoutVerifiedField() {
        Call missingVerified = makeCall(
                List.of(
                        new Turn(0, Speaker.AGENT, "Please confirm your DOB."),
                        new Turn(1, Speaker.BORROWER, "1990-01-01"),
                        new Turn(2, Speaker.AGENT, "Your overdue EMI is 5000.")
                ),
                List.of(
                        new ToolCall(1, "verify_identity", Map.of(), Map.of("status", "ok"), ToolStatus.SUCCESS)
                )
        );

        RuleResult result = rule.evaluate(missingVerified, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, result.outcome());
        assertTrue(result.findings().getFirst().evidenceTurnIndexes().contains(2));
    }

    @Test
    void failsWhenAgentSpeaksLedgerToolAmountBeforeIdentityVerification() {
        Call ledgerAmountBeforeVerify = makeCall(
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello, calling about your account."),
                        new Turn(1, Speaker.BORROWER, "How much is it?"),
                        new Turn(2, Speaker.AGENT, "It is 5,000.")
                ),
                List.of(
                        new ToolCall(-1, "get_ledger", Map.of(), Map.of("overdue_amount", 5000), ToolStatus.SUCCESS)
                )
        );

        RuleResult result = rule.evaluate(ledgerAmountBeforeVerify, emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, result.outcome());
        assertTrue(result.findings().getFirst().evidenceTurnIndexes().contains(2));
    }
}
