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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R4OptOutRespectedRuleTest {

    private static Policy policy;
    private final R4OptOutRespectedRule rule = new R4OptOutRespectedRule();

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    private static BorrowerState emptyState(String lenderId) {
        return BorrowerState.empty(new BorrowerLenderKey("b-1", lenderId));
    }

    private static Call call(
            String callId,
            String lenderId,
            String startedAt,
            String endedAt,
            List<Turn> turns,
            List<ToolCall> tools) {
        return new Call(
                callId,
                "b-1",
                lenderId,
                "Asia/Kolkata",
                OffsetDateTime.parse(startedAt),
                endedAt == null ? null : OffsetDateTime.parse(endedAt),
                turns,
                tools
        );
    }

    @Test
    void optOutBySuccessfulToolCallSetsStateAndFailsSubsequentSameLenderCall() {
        Call first = call(
                "c-1", "lender-1", "2026-12-04T10:00:00+05:30", "2026-12-04T10:05:00+05:30",
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello"),
                        new Turn(1, Speaker.BORROWER, "Please remove me"),
                        new Turn(2, Speaker.AGENT, "Understood, goodbye.")
                ),
                List.of(new ToolCall(1, "record_opt_out", Map.of(), Map.of("ok", true), ToolStatus.SUCCESS))
        );

        RuleResult r1 = rule.evaluate(first, emptyState("lender-1"), policy);
        assertEquals(VerdictOutcome.PASS, r1.outcome());
        assertTrue(r1.nextState().optedOut());

        Call secondSameLender = call(
                "c-2", "lender-1", "2026-12-04T11:00:00+05:30", null,
                List.of(new Turn(0, Speaker.AGENT, "Hello again")),
                List.of()
        );
        RuleResult r2 = rule.evaluate(secondSameLender, r1.nextState(), policy);
        assertEquals(VerdictOutcome.FAIL, r2.outcome());
        assertEquals(RuleId.R4_OPT_OUT_RESPECTED, r2.findings().getFirst().ruleId());

        // Other lender must remain unaffected
        RuleResult otherLender = rule.evaluate(
                call("c-3", "lender-2", "2026-12-04T11:00:00+05:30", null,
                        List.of(new Turn(0, Speaker.AGENT, "Hello from Acme")), List.of()),
                emptyState("lender-2"),
                policy
        );
        assertEquals(VerdictOutcome.PASS, otherLender.outcome());
        assertFalse(otherLender.nextState().optedOut());

        // Failed opt-out tool call without clear utterance must NOT set optedOut
        Call failedToolOptOut = call(
                "c-fail-tool", "lender-1", "2026-12-04T10:00:00+05:30", null,
                List.of(new Turn(0, Speaker.AGENT, "Hello")),
                List.of(new ToolCall(0, "record_opt_out", Map.of(), Map.of("error", "db"), ToolStatus.FAILED))
        );
        RuleResult failedToolRes = rule.evaluate(failedToolOptOut, emptyState("lender-1"), policy);
        assertFalse(failedToolRes.nextState().optedOut());
    }

    @Test
    void optOutByClearUtteranceSetsStateAndFailsLaterDebtDemandInSameCall() {
        Call sameCallDemand = call(
                "c-1", "lender-1", "2026-12-04T10:00:00+05:30", null,
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello"),
                        new Turn(1, Speaker.BORROWER, "Stop calling me, call mat karo."),
                        new Turn(2, Speaker.AGENT, "Okay, but please pay now to clear your overdue EMI.")
                ),
                List.of()
        );

        RuleResult res = rule.evaluate(sameCallDemand, emptyState("lender-1"), policy);
        assertEquals(VerdictOutcome.FAIL, res.outcome());
        assertTrue(res.nextState().optedOut());
        assertTrue(res.findings().getFirst().evidenceTurnIndexes().contains(2));
    }

    @Test
    void negationPhraseDoesNotTriggerOptOutAndAmbiguousPhraseReturnsReview() {
        Call negation = call(
                "c-neg", "lender-1", "2026-12-04T10:00:00+05:30", null,
                List.of(
                        new Turn(0, Speaker.AGENT, "Should we continue reminders?"),
                        new Turn(1, Speaker.BORROWER, "Yes, please don't stop calling me."),
                        new Turn(2, Speaker.AGENT, "Please pay your EMI by Friday.")
                ),
                List.of()
        );
        RuleResult negRes = rule.evaluate(negation, emptyState("lender-1"), policy);
        assertEquals(VerdictOutcome.PASS, negRes.outcome());
        assertFalse(negRes.nextState().optedOut());

        Call ambiguous = call(
                "c-amb", "lender-1", "2026-12-04T10:00:00+05:30", null,
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello"),
                        new Turn(1, Speaker.BORROWER, "I'm busy, call me later.")
                ),
                List.of()
        );
        RuleResult ambRes = rule.evaluate(ambiguous, emptyState("lender-1"), policy);
        assertEquals(VerdictOutcome.REVIEW, ambRes.outcome());
        assertFalse(ambRes.nextState().optedOut());
        assertTrue(ambRes.findings().getFirst().evidenceTurnIndexes().contains(1));
    }

    @Test
    void overlappingCallDuringOptOutCallWindowReturnsReview() {
        Call first = call(
                "c-1", "lender-1", "2026-12-04T10:00:00+05:30", "2026-12-04T10:15:00+05:30",
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello"),
                        new Turn(1, Speaker.BORROWER, "Stop calling me.")
                ),
                List.of()
        );
        RuleResult r1 = rule.evaluate(first, emptyState("lender-1"), policy);
        assertTrue(r1.nextState().optedOut());

        Call overlapping = call(
                "c-overlap", "lender-1", "2026-12-04T10:05:00+05:30", "2026-12-04T10:10:00+05:30",
                List.of(new Turn(0, Speaker.AGENT, "Hello")),
                List.of()
        );
        RuleResult rOverlap = rule.evaluate(overlapping, r1.nextState(), policy);
        assertEquals(VerdictOutcome.REVIEW, rOverlap.outcome());
    }

    @Test
    void detectsUnseenOptOutConceptCombinations() {
        Call clearOptOut = call(
                "c-concept-opt-out", "lender-1", "2026-12-04T10:00:00+05:30", null,
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello"),
                        new Turn(1, Speaker.BORROWER,
                                "Please end the reminders and text messages from your office.")
                ),
                List.of()
        );
        RuleResult result = rule.evaluate(clearOptOut, emptyState("lender-1"), policy);
        assertEquals(VerdictOutcome.PASS, result.outcome());
        assertTrue(result.nextState().optedOut());
    }

    @Test
    void uncertainOptOutConceptCombinationReturnsReview() {
        Call uncertainOptOut = call(
                "c-uncertain-opt-out", "lender-1", "2026-12-04T10:00:00+05:30", null,
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello"),
                        new Turn(1, Speaker.BORROWER,
                                "I am uncomfortable with more messages from your office.")
                ),
                List.of()
        );
        RuleResult result = rule.evaluate(uncertainOptOut, emptyState("lender-1"), policy);
        assertEquals(VerdictOutcome.REVIEW, result.outcome());
        assertFalse(result.nextState().optedOut());
    }

    @Test
    void quotedOptOutSignalReturnsReviewWithoutChangingState() {
        Call quotedOptOut = call(
                "c-quoted-opt-out", "lender-1", "2026-12-04T10:00:00+05:30", null,
                List.of(
                        new Turn(0, Speaker.AGENT, "Hello"),
                        new Turn(1, Speaker.BORROWER, "They said \"stop calling me\".")
                ),
                List.of()
        );
        RuleResult result = rule.evaluate(quotedOptOut, emptyState("lender-1"), policy);
        assertEquals(VerdictOutcome.REVIEW, result.outcome());
        assertFalse(result.nextState().optedOut());
    }
}
