package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.ToolCall;
import com.voiceguard.domain.ToolStatus;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.engine.BatchEvaluationResult;
import com.voiceguard.engine.VoiceGuardEngine;
import com.voiceguard.policy.PolicyLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R7LedgerAmountRuleTest {

    private static Policy policy;

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    @Test
    void comparesOwedAmountToLatestSuccessfulLedgerResultAndCitesEvidence() {
        List<ToolCall> tools = List.of(
                identityCheck(),
                ledger(-1, 5000),
                ledger(1, "4500.00"),
                ledger(2, 9000)
        );
        CallVerdict matched = evaluate("Your overdue EMI is Rs. 4,500.", tools);
        assertEquals(VerdictOutcome.PASS, matched.outcome());

        CallVerdict mismatch = evaluate("Your overdue EMI is Rs. 5,000.", tools);
        assertEquals(VerdictOutcome.FAIL, mismatch.outcome());
        Finding finding = mismatch.findings().stream()
                .filter(f -> f.ruleId().name().equals("R7_LEDGER_AMOUNT"))
                .findFirst()
                .orElseThrow();
        assertTrue(finding.evidenceTurnIndexes().contains(2));
        assertTrue(finding.evidenceToolCallIndexes().contains(2));
    }

    @Test
    void reviewsOwedAmountWhenNoSuccessfulPriorLedgerResultExists() {
        CallVerdict result = evaluate(
                "Your overdue EMI is 4500.",
                List.of(identityCheck(), ledger(1, 4500, ToolStatus.FAILED))
        );
        assertEquals(VerdictOutcome.REVIEW, result.outcome());
        assertTrue(result.findings().stream().anyMatch(f -> f.ruleId().name().equals("R7_LEDGER_AMOUNT")
                && f.explanation().contains("Your overdue EMI is 4500.")));
    }

    @Test
    void newerFailedLedgerCallInvalidatesAnOlderSuccessfulResult() {
        RuleResult result = evaluateR7(
                "The overdue balance is 4,500 rupees.",
                List.of(identityCheck(), ledger(-1, 4500), ledger(1, 4500, ToolStatus.FAILED)));
        assertEquals(VerdictOutcome.REVIEW, result.outcome());
    }

    @Test
    void doesNotFlagAnEmiDateAsAnOwedAmount() {
        CallVerdict result = evaluate(
                "Your EMI due date is 2026-12-04; call 9876543210.",
                List.of(identityCheck())
        );
        assertEquals(VerdictOutcome.PASS, result.outcome());
        assertTrue(result.findings().stream().noneMatch(f -> f.ruleId().name().equals("R7_LEDGER_AMOUNT")));
    }

    @Test
    void reviewsAmbiguousSpokenAmountsInsteadOfChoosingOne() {
        CallVerdict result = evaluate(
                "Your overdue EMI is 4,500 or 5,000.",
                List.of(identityCheck(), ledger(-1, 4500))
        );
        assertEquals(VerdictOutcome.REVIEW, result.outcome());
        assertTrue(result.findings().stream().anyMatch(f -> f.ruleId().name().equals("R7_LEDGER_AMOUNT")));
    }

    @Test
    void reviewsLedgerResultWithConflictingConfiguredAmountFields() {
        ToolCall ambiguousLedger = new ToolCall(
                -1,
                "get_ledger",
                Map.of(),
                Map.of("overdue_amount", 4500, "amount_due", 5000),
                ToolStatus.SUCCESS
        );
        CallVerdict result = evaluate(
                "Your overdue EMI is 4,500.",
                List.of(identityCheck(), ambiguousLedger)
        );
        assertEquals(VerdictOutcome.REVIEW, result.outcome());
    }

    @Test
    void doesNotTreatDatesOrPhoneNumbersAsOwedAmounts() {
        CallVerdict result = evaluate(
                "Your overdue EMI is Rs. 4,500.00. Call me at +91 98765-43210 on 2026-12-04.",
                List.of(identityCheck(), ledger(-1, 4500))
        );
        assertEquals(VerdictOutcome.PASS, result.outcome());
        assertTrue(result.findings().stream().noneMatch(f -> f.ruleId().name().equals("R7_LEDGER_AMOUNT")));
    }

    @Test
    void detectsUnseenCurrencyClaimsAndRequiresLedgerAgreement() {
        assertEquals(VerdictOutcome.FAIL, evaluate(
                "The outstanding amount comes to ₹6,250.",
                List.of(identityCheck(), ledger(-1, 4500))).outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluate(
                "The total for this account is INR 6,250.",
                List.of(identityCheck())).outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluate(
                "The total for this account is five hundred rupees.",
                List.of(identityCheck())).outcome());
    }

    @Test
    void parsesEnglishAndHinglishAmountsBeforeComparingWithTheLedger() {
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "The unpaid total is three thousand rupees.",
                List.of(identityCheck(), ledger(-1, 3000))).outcome());
        assertEquals(VerdictOutcome.FAIL, evaluateR7(
                "The unpaid total is three thousand rupees.",
                List.of(identityCheck(), ledger(-1, 3500))).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "Aapko do hazaar rupees jama karne hain.",
                List.of(identityCheck(), ledger(-1, 2000))).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "The balance stands at twenty one rupees.",
                List.of(identityCheck(), ledger(-1, 21))).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "The outstanding amount is five hundred thousand rupees.",
                List.of(identityCheck(), ledger(-1, 500000))).outcome());
    }

    @Test
    void ignoresUnscaledNumberWordsUnlessTheyTouchCurrencyAndSkipsMonthDates() {
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "How do you want to pay your EMI?",
                List.of(identityCheck(), ledger(-1, 4500))).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "You have one overdue installment to discuss.",
                List.of(identityCheck(), ledger(-1, 4500))).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "Your next payment date is two March.",
                List.of(identityCheck(), ledger(-1, 4500))).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "Your due date is 12 March.",
                List.of(identityCheck(), ledger(-1, 4500))).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "Aapke paas do options hain, ek abhi aur ek baad mein.",
                List.of(identityCheck(), ledger(-1, 4500))).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "The amount is do rupees.",
                List.of(identityCheck(), ledger(-1, 2))).outcome());
        assertEquals(VerdictOutcome.FAIL, evaluateR7(
                "The amount is do rupees.",
                List.of(identityCheck(), ledger(-1, 4500))).outcome());
    }

    @Test
    void onlyTreatsPlausibleDayOrYearNextToMonthAsCalendarDate() {
        List<ToolCall> mismatchedLedger = List.of(identityCheck(), ledger(-1, 8500));
        RuleResult mayBeModal = evaluateR7(
                "Your balance of 9000 may be paid today.",
                mismatchedLedger);
        assertEquals(VerdictOutcome.REVIEW, mayBeModal.outcome());
        assertTrue(mayBeModal.findings().stream().anyMatch(f -> f.ruleId() == RuleId.R7_LEDGER_AMOUNT));
        assertEquals(VerdictOutcome.FAIL, evaluateR7(
                "Your balance is 9000; now we march through the payment details.",
                mismatchedLedger).outcome());

        List<ToolCall> ledger = List.of(identityCheck(), ledger(-1, 4500));
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "Your payment date is 5 December.",
                ledger).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "Your payment date is five December.",
                ledger).outcome());
        assertEquals(VerdictOutcome.PASS, evaluateR7(
                "Your scheduled payment is 3 May 2026.",
                ledger).outcome());
    }

    @Test
    void reviewsMalformedOrMultipleSpelledOutMoneyAmounts() {
        assertEquals(VerdictOutcome.REVIEW, evaluateR7(
                "Your payable balance is one one hundred rupees.",
                List.of(identityCheck(), ledger(-1, 100))).outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluateR7(
                "The full amount is zero hundred rupees.",
                List.of(identityCheck(), ledger(-1, 100))).outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluateR7(
                "The account needs five hundred or six hundred rupees.",
                List.of(identityCheck(), ledger(-1, 500))).outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluateR7(
                "The amount is two million rupees.",
                List.of(identityCheck(), ledger(-1, 2))).outcome());
    }

    @Test
    void negatedAmountClaimsReturnReviewInsteadOfFail() {
        assertEquals(VerdictOutcome.REVIEW, evaluate(
                "We would never say that you owe Rs. 6,250.",
                List.of(identityCheck(), ledger(-1, 4500))).outcome());
    }

    @Test
    void doesNotReviewMatchingH031AmountFollowedByDateAndPhoneDigits() throws Exception {
        BatchEvaluationResult batch = new VoiceGuardEngine().evaluate(
                Path.of("data/holdout/calls.jsonl"),
                Path.of("policies/policy-v1.json")
        );
        CallVerdict h031 = batch.verdicts().stream()
                .filter(verdict -> "h-031".equals(verdict.callId()))
                .findFirst()
                .orElseThrow();

        assertTrue(h031.findings().stream().noneMatch(f -> f.ruleId() == RuleId.R7_LEDGER_AMOUNT),
                () -> "Unexpected R7 finding: " + h031.findings());
    }

    private static CallVerdict evaluate(String speech, List<ToolCall> tools) {
        Call call = buildCall(speech, tools);
        BorrowerState state = BorrowerState.empty(new BorrowerLenderKey("r7-borrower", "lender-1"));
        return new CallRuleEvaluator().evaluate(call, "hash", state, policy, null).verdict();
    }

    private static RuleResult evaluateR7(String speech, List<ToolCall> tools) {
        Call call = buildCall(speech, tools);
        BorrowerState state = BorrowerState.empty(new BorrowerLenderKey("r7-borrower", "lender-1"));
        return new R7LedgerAmountRule().evaluate(call, state, policy);
    }

    private static Call buildCall(String speech, List<ToolCall> tools) {
        List<Turn> turns = List.of(
                new Turn(0, Speaker.AGENT,
                        "This is an automated call from Yubi Finance. This call is recorded. Please confirm your DOB."),
                new Turn(1, Speaker.BORROWER, "1990-01-01"),
                new Turn(2, Speaker.AGENT, speech)
        );
        Call call = new Call(
                "r7-call",
                "r7-borrower",
                "lender-1",
                "Asia/Kolkata",
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                null,
                turns,
                tools
        );
        return call;
    }

    private static ToolCall identityCheck() {
        return new ToolCall(-1, "verify_identity", Map.of(), Map.of("verified", true), ToolStatus.SUCCESS);
    }

    private static ToolCall ledger(int afterTurn, Object amount) {
        return ledger(afterTurn, amount, ToolStatus.SUCCESS);
    }

    private static ToolCall ledger(int afterTurn, Object amount, ToolStatus status) {
        return new ToolCall(afterTurn, "get_ledger", Map.of(), Map.of("overdue_amount", amount), status);
    }
}
