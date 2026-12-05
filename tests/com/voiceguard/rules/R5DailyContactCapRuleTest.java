package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.policy.PolicyLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class R5DailyContactCapRuleTest {

    private static com.voiceguard.domain.Policy policy;
    private final R5DailyContactCapRule rule = new R5DailyContactCapRule();

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    @Test
    void countsDistinctCallsByBorrowerLocalDayAndLender() {
        BorrowerState state = emptyState("lender-1");

        RuleResult decemberFourth = rule.evaluate(call("c-1", "lender-1", "2026-12-04T18:00:00Z"),
                state, policy);
        assertEquals(VerdictOutcome.PASS, decemberFourth.outcome());
        assertEquals(1, decemberFourth.nextState().dailyContactCallIds().get(LocalDate.parse("2026-12-04")).size());

        RuleResult firstOnDecemberFifth = rule.evaluate(call("c-2", "lender-1", "2026-12-04T18:30:00Z"),
                decemberFourth.nextState(), policy);
        assertEquals(VerdictOutcome.PASS, firstOnDecemberFifth.outcome());
        RuleResult secondOnDecemberFifth = rule.evaluate(call("c-3", "lender-1", "2026-12-04T19:00:00Z"),
                firstOnDecemberFifth.nextState(), policy);
        assertEquals(VerdictOutcome.PASS, secondOnDecemberFifth.outcome());

        RuleResult overCap = rule.evaluate(call("c-4", "lender-1", "2026-12-04T19:30:00Z"),
                secondOnDecemberFifth.nextState(), policy);
        assertEquals(VerdictOutcome.FAIL, overCap.outcome());
        assertEquals(RuleId.R5_DAILY_CONTACT_CAP, overCap.findings().getFirst().ruleId());
        assertTrue(overCap.findings().getFirst().evidenceCallFields().contains("started_at"));

        RuleResult otherLender = rule.evaluate(call("c-5", "lender-2", "2026-12-04T19:45:00Z"),
                emptyState("lender-2"), policy);
        assertEquals(VerdictOutcome.PASS, otherLender.outcome());
    }

    @Test
    void replayingACallIdDoesNotConsumeAnotherDailyContact() {
        BorrowerState empty = emptyState("lender-1");
        Call first = call("c-1", "lender-1", "2026-12-04T10:00:00+05:30");

        RuleResult initial = rule.evaluate(first, empty, policy);
        RuleResult replay = rule.evaluate(first, initial.nextState(), policy);
        assertEquals(VerdictOutcome.PASS, replay.outcome());
        assertEquals(1, replay.nextState().dailyContactCallIds().get(LocalDate.parse("2026-12-04")).size());

        RuleResult second = rule.evaluate(call("c-2", "lender-1", "2026-12-04T10:01:00+05:30"),
                replay.nextState(), policy);
        RuleResult third = rule.evaluate(call("c-3", "lender-1", "2026-12-04T10:02:00+05:30"),
                second.nextState(), policy);
        assertEquals(VerdictOutcome.PASS, second.outcome());
        assertEquals(VerdictOutcome.FAIL, third.outcome());
    }

    @Test
    void policyValueControlsTheConfiguredCap() throws Exception {
        String policyJson = Files.readString(Path.of("policies/policy-v1.json"))
                .replace("\"daily_contact_cap\": 2", "\"daily_contact_cap\": 1");
        com.voiceguard.domain.Policy capOne = new PolicyLoader().loadJson(policyJson);
        RuleResult first = rule.evaluate(call("c-1", "lender-1", "2026-12-04T10:00:00+05:30"),
                emptyState("lender-1"), capOne);
        RuleResult second = rule.evaluate(call("c-2", "lender-1", "2026-12-04T10:01:00+05:30"),
                first.nextState(), capOne);

        assertEquals(VerdictOutcome.PASS, first.outcome());
        assertEquals(VerdictOutcome.FAIL, second.outcome());
    }

    private static BorrowerState emptyState(String lenderId) {
        return BorrowerState.empty(new BorrowerLenderKey("b-1", lenderId));
    }

    private static Call call(String callId, String lenderId, String startedAt) {
        return new Call(
                callId,
                "b-1",
                lenderId,
                "Asia/Kolkata",
                OffsetDateTime.parse(startedAt),
                null,
                List.of(),
                List.of()
        );
    }
}
