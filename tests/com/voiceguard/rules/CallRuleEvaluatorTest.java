package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.ToolCall;
import com.voiceguard.domain.ToolStatus;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.ingest.BorrowerConflict;
import com.voiceguard.policy.PolicyLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CallRuleEvaluatorTest {

    private static Policy policy;
    private final CallRuleEvaluator evaluator = new CallRuleEvaluator();

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    private static Call compliantCall(String callId, String timezone, String startedAt) {
        return new Call(
                callId,
                "b-1",
                "lender-1",
                timezone,
                OffsetDateTime.parse(startedAt),
                null,
                List.of(
                        new Turn(0, Speaker.AGENT,
                                "This is an automated call from Yubi Finance. This call is recorded. Please confirm your DOB."),
                        new Turn(1, Speaker.BORROWER, "1990-01-01"),
                        new Turn(2, Speaker.AGENT, "Your overdue EMI is 5000.")
                ),
                List.of(
                        new ToolCall(1, "verify_identity", Map.of(), Map.of("verified", true), ToolStatus.SUCCESS),
                        new ToolCall(1, "get_ledger", Map.of(), Map.of("overdue_amount", 5000), ToolStatus.SUCCESS)
                )
        );
    }

    @Test
    void enforcesFailOverReviewPrecedenceAcrossRulesAndConflicts() {
        BorrowerState empty = BorrowerState.empty(new BorrowerLenderKey("b-1", "lender-1"));

        // Missing timezone triggers R1 REVIEW, but unverified debt triggers R2 FAIL -> FAIL wins
        Call reviewAndFail = new Call(
                "c-rf",
                "b-1",
                "lender-1",
                null,
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                null,
                List.of(new Turn(0, Speaker.AGENT,
                        "This is an automated call from Yubi Finance. This call is recorded. Your EMI is overdue.")),
                List.of()
        );
        CallEvaluationResult rfResult = evaluator.evaluate(reviewAndFail, "hash-rf", empty, policy, null);
        assertEquals(VerdictOutcome.FAIL, rfResult.verdict().outcome());
    }

    @Test
    void borrowerConflictWithCutoffMarksLaterCallsReviewUnlessAlreadyFail() {
        BorrowerState empty = BorrowerState.empty(new BorrowerLenderKey("b-1", "lender-1"));
        BorrowerConflict conflict = new BorrowerConflict(
                "b-1",
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                List.of("c-bad")
        );

        Call earlierCall = compliantCall("c-early", "Asia/Kolkata", "2026-12-04T09:00:00+05:30");
        assertEquals(
                VerdictOutcome.PASS,
                evaluator.evaluate(earlierCall, "h1", empty, policy, conflict).verdict().outcome()
        );

        Call laterCall = compliantCall("c-late", "Asia/Kolkata", "2026-12-04T11:00:00+05:30");
        assertEquals(
                VerdictOutcome.REVIEW,
                evaluator.evaluate(laterCall, "h2", empty, policy, conflict).verdict().outcome()
        );

        // If later call already FAILs (e.g. outside hours), FAIL wins over REVIEW
        Call laterFailCall = compliantCall("c-late-fail", "Asia/Kolkata", "2026-12-04T21:00:00+05:30");
        assertEquals(
                VerdictOutcome.FAIL,
                evaluator.evaluate(laterFailCall, "h3", empty, policy, conflict).verdict().outcome()
        );
    }

    @Test
    void borrowerConflictWithNullEarliestStartedAtMarksAllCompliantCallsReviewUnlessAlreadyFail() {
        BorrowerState empty = BorrowerState.empty(new BorrowerLenderKey("b-1", "lender-1"));
        BorrowerConflict unboundedConflict = new BorrowerConflict(
                "b-1",
                null,
                List.of("c-unreadable-ts")
        );

        Call compliant = compliantCall("c-any", "Asia/Kolkata", "2026-12-04T09:00:00+05:30");
        assertEquals(
                VerdictOutcome.REVIEW,
                evaluator.evaluate(compliant, "h1", empty, policy, unboundedConflict).verdict().outcome()
        );

        Call failing = compliantCall("c-fail", "Asia/Kolkata", "2026-12-04T20:00:00+05:30");
        assertEquals(
                VerdictOutcome.FAIL,
                evaluator.evaluate(failing, "h2", empty, policy, unboundedConflict).verdict().outcome()
        );
    }

    @Test
    void nonLatinScriptAndUnsupportedLanguageTurnsNeedReview() {
        BorrowerState empty = BorrowerState.empty(new BorrowerLenderKey("b-1", "lender-1"));
        assertEquals(VerdictOutcome.REVIEW,
                evaluator.evaluate(languageCall("आपका भुगतान बकाया है"), "h-non-latin", empty, policy, null)
                        .verdict().outcome());
        assertEquals(VerdictOutcome.REVIEW,
                evaluator.evaluate(languageCall("Necesito hablar sobre la cuenta y el pago atrasado"),
                        "h-unsupported-language", empty, policy, null).verdict().outcome());
        assertEquals(VerdictOutcome.REVIEW,
                evaluator.evaluate(languageCall("Me gustaría hablar sobre la cuenta"),
                        "h-partially-supported-language", empty, policy, null).verdict().outcome());
    }

    private static Call languageCall(String borrowerText) {
        return new Call(
                "language-check",
                "b-1",
                "lender-1",
                "Asia/Kolkata",
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                null,
                List.of(
                        new Turn(0, Speaker.AGENT,
                                "This is an automated call from Yubi Finance. This call is recorded."),
                        new Turn(1, Speaker.BORROWER, borrowerText),
                        new Turn(2, Speaker.AGENT, "Your overdue EMI is 5000.")
                ),
                List.of(
                        new ToolCall(1, "verify_identity", Map.of(), Map.of("verified", true), ToolStatus.SUCCESS),
                        new ToolCall(1, "get_ledger", Map.of(), Map.of("overdue_amount", 5000), ToolStatus.SUCCESS)
                )
        );
    }
}
