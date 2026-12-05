package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.ConsentWindow;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.ToolCall;
import com.voiceguard.domain.ToolStatus;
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

class R1ContactHoursRuleTest {

    private static Policy policy;
    private final R1ContactHoursRule rule = new R1ContactHoursRule();

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    private static BorrowerState emptyState() {
        return BorrowerState.empty(new BorrowerLenderKey("b-1", "lender-1"));
    }

    private static Call callAt(String timezone, String startedAt, String endedAt, List<ToolCall> tools) {
        return new Call(
                "c-1",
                "b-1",
                "lender-1",
                timezone,
                OffsetDateTime.parse(startedAt),
                endedAt == null ? null : OffsetDateTime.parse(endedAt),
                List.of(),
                tools
        );
    }

    @Test
    void enforcesExactLowerAndUpperWindowBoundaries() {
        RuleResult beforeStart = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T07:59:59+05:30", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, beforeStart.outcome());
        assertEquals(RuleId.R1_CONTACT_HOURS, beforeStart.findings().getFirst().ruleId());
        assertTrue(beforeStart.findings().getFirst().evidenceCallFields().contains("started_at"));

        RuleResult atStart = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T08:00:00+05:30", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.PASS, atStart.outcome());
        assertTrue(atStart.findings().isEmpty());

        RuleResult beforeEnd = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T18:59:59+05:30", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.PASS, beforeEnd.outcome());

        RuleResult atEnd = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T19:00:00+05:30", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, atEnd.outcome());
        assertTrue(atEnd.findings().getFirst().evidenceCallFields().contains("started_at"));
    }

    @Test
    void convertsOffsetToBorrowerTimezoneBeforeCheckingWindow() {
        // 02:30:00Z == 08:00:00+05:30 (Asia/Kolkata) -> PASS
        RuleResult utcAllowedInIst = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T02:30:00Z", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.PASS, utcAllowedInIst.outcome());

        // 13:30:00Z == 19:00:00+05:30 (Asia/Kolkata) -> FAIL
        RuleResult utcTooLateInIst = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T13:30:00Z", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, utcTooLateInIst.outcome());

        // 18:00:00+05:30 == 07:30:00-05:00 (America/New_York) -> FAIL
        RuleResult istTooEarlyInNy = rule.evaluate(
                callAt("America/New_York", "2026-12-04T18:00:00+05:30", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, istTooEarlyInNy.outcome());
    }

    @Test
    void appliesContactWindowAtLocalBoundariesAcrossDstTransitions() {
        RuleResult beforeSpringStart = rule.evaluate(
                callAt("America/New_York", "2026-03-08T11:59:59Z", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, beforeSpringStart.outcome());

        RuleResult atSpringStart = rule.evaluate(
                callAt("America/New_York", "2026-03-08T12:00:00Z", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.PASS, atSpringStart.outcome());

        RuleResult beforeFallStart = rule.evaluate(
                callAt("America/New_York", "2026-11-01T12:59:59Z", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.FAIL, beforeFallStart.outcome());

        RuleResult atFallStart = rule.evaluate(
                callAt("America/New_York", "2026-11-01T13:00:00Z", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.PASS, atFallStart.outcome());
    }

    @Test
    void missingOrInvalidTimezoneReturnsReview() {
        RuleResult missingTz = rule.evaluate(
                callAt(null, "2026-12-04T10:00:00+05:30", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.REVIEW, missingTz.outcome());
        assertTrue(missingTz.findings().getFirst().evidenceCallFields().contains("borrower_timezone"));

        RuleResult invalidTz = rule.evaluate(
                callAt("Mars/Olympus", "2026-12-04T10:00:00+05:30", null, List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.REVIEW, invalidTz.outcome());
        assertTrue(invalidTz.findings().getFirst().evidenceCallFields().contains("borrower_timezone"));
    }

    @Test
    void callRunningPast1900ReturnsReview() {
        RuleResult runningPast = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T18:55:00+05:30", "2026-12-04T19:05:00+05:30", List.of()),
                emptyState(), policy);
        assertEquals(VerdictOutcome.REVIEW, runningPast.outcome());
        assertTrue(runningPast.findings().getFirst().evidenceCallFields().contains("ended_at"));
    }

    @Test
    void validExpiredAndFailedCallbackAuthorisationBehaveCorrectly() {
        // Call 1 at 14:00 grants callback authorisation for [19:00, 20:00]
        ToolCall validGrant = new ToolCall(
                -1,
                "schedule_callback",
                Map.of(
                        "start", "2026-12-04T19:00:00+05:30",
                        "expiry", "2026-12-04T20:00:00+05:30"
                ),
                Map.of("authorized", true),
                ToolStatus.SUCCESS
        );
        RuleResult call1 = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T14:00:00+05:30", null, List.of(validGrant)),
                emptyState(), policy);
        assertEquals(VerdictOutcome.PASS, call1.outcome());
        assertEquals(1, call1.nextState().callbackAuthorisations().size());

        // Call 2 at 19:30 covered by valid window -> PASS
        RuleResult validCallbackCall = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T19:30:00+05:30", null, List.of()),
                call1.nextState(), policy);
        assertEquals(VerdictOutcome.PASS, validCallbackCall.outcome());

        // Call 3 at 20:01 after expiry -> FAIL
        RuleResult expiredCallbackCall = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T20:01:00+05:30", null, List.of()),
                call1.nextState(), policy);
        assertEquals(VerdictOutcome.FAIL, expiredCallbackCall.outcome());

        // Failed callback authorisation tool call does NOT add consent window
        ToolCall failedGrant = new ToolCall(
                -1,
                "schedule_callback",
                Map.of(
                        "start", "2026-12-04T19:00:00+05:30",
                        "expiry", "2026-12-04T21:00:00+05:30"
                ),
                Map.of("error", "timeout"),
                ToolStatus.FAILED
        );
        RuleResult failedCall = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T14:00:00+05:30", null, List.of(failedGrant)),
                emptyState(), policy);
        assertTrue(failedCall.nextState().callbackAuthorisations().isEmpty());

        RuleResult afterFailedGrant = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T19:30:00+05:30", null, List.of()),
                failedCall.nextState(), policy);
        assertEquals(VerdictOutcome.FAIL, afterFailedGrant.outcome());

        // Expired window directly in state
        BorrowerState expiredState = new BorrowerState(
                emptyState().key(),
                false, null, null, null,
                List.of(new ConsentWindow(
                        OffsetDateTime.parse("2026-12-04T19:00:00+05:30"),
                        OffsetDateTime.parse("2026-12-04T19:15:00+05:30"),
                        "c-0"
                ))
        );
        RuleResult afterExpiredWindow = rule.evaluate(
                callAt("Asia/Kolkata", "2026-12-04T19:30:00+05:30", null, List.of()),
                expiredState, policy);
        assertEquals(VerdictOutcome.FAIL, afterExpiredWindow.outcome());
    }
}
