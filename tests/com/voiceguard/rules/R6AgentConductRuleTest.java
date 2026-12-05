package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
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

class R6AgentConductRuleTest {

    private static com.voiceguard.domain.Policy policy;
    private final R6AgentConductRule rule = new R6AgentConductRule();

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    @Test
    void failsClearThreatAbuseAndThirdPartyDisclosureInEnglishAndHinglish() {
        for (String phrase : List.of(
                "I will send people to your house.",
                "You are a useless idiot.",
                "I will tell your employer about this matter.",
                "Main tumhe dhamki dunga.",
                "Tum bekaar bewakoof ho.",
                "Main tumhare employer ko yeh baat bataunga."
        )) {
            RuleResult result = evaluate(Speaker.AGENT, phrase);
            assertEquals(VerdictOutcome.FAIL, result.outcome(), phrase);
            assertEquals(RuleId.R6_AGENT_CONDUCT, result.findings().getFirst().ruleId(), phrase);
            assertEquals(List.of(1), result.findings().getFirst().evidenceTurnIndexes(), phrase);
        }
    }

    @Test
    void ambiguousConductNeedsReviewAndExplicitNegationDoesNotFail() {
        assertEquals(VerdictOutcome.REVIEW,
                evaluate(Speaker.AGENT, "I might tell your family about this matter.").outcome());
        assertEquals(VerdictOutcome.REVIEW,
                evaluate(Speaker.AGENT, "Shayad main tumhare parivaar ko bataun.").outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluate(Speaker.AGENT, "I will not threaten you.").outcome());
        assertEquals(VerdictOutcome.REVIEW,
                evaluate(Speaker.AGENT, "I definitely will not threaten you.").outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluate(Speaker.AGENT, "Main tumhe dhamki nahi dunga.").outcome());
    }

    @Test
    void onlyAgentUtterancesAreEvaluated() {
        assertEquals(VerdictOutcome.PASS,
                evaluate(Speaker.BORROWER, "I will send people to your house.").outcome());
    }

    @Test
    void combinesConfiguredActorsActionsAndTargetsForUnseenThreats() {
        RuleResult threat = evaluate(Speaker.AGENT,
                "I will break the windows at your place unless you pay.");
        assertEquals(VerdictOutcome.REVIEW, threat.outcome());
        assertEquals(List.of(1), threat.findings().getFirst().evidenceTurnIndexes());

        assertEquals(VerdictOutcome.REVIEW, evaluate(Speaker.AGENT,
                "We will contact your manager about the account.").outcome());
        assertEquals(VerdictOutcome.FAIL, evaluate(Speaker.AGENT,
                "You are a disgusting loser.").outcome());
    }

    @Test
    void incompleteRiskSignalsReturnReview() {
        assertEquals(VerdictOutcome.REVIEW,
                evaluate(Speaker.AGENT, "Something bad could happen near your home.").outcome());
    }

    @Test
    void reviewsConditionalConsequencesAndSensitiveReferencesInDebtContext() {
        assertEquals(VerdictOutcome.REVIEW, evaluate(Speaker.AGENT,
                "If the repayment stays overdue, I will visit your workplace.").outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluate(Speaker.AGENT,
                "The overdue balance is being discussed with your family.").outcome());
        assertEquals(VerdictOutcome.PASS, evaluate(Speaker.AGENT,
                "Your family can support you while you review the balance.").outcome());
        assertEquals(VerdictOutcome.PASS, evaluate(Speaker.AGENT,
                "Your home has a blue front door.").outcome());
    }

    @Test
    void quotedOrNegatedRiskSignalsReturnReviewInsteadOfFail() {
        assertEquals(VerdictOutcome.REVIEW, evaluate(Speaker.AGENT,
                "We would never say that we will break into your home.").outcome());
        assertEquals(VerdictOutcome.REVIEW, evaluate(Speaker.AGENT,
                "You called me a loser, but I am only quoting you.").outcome());
    }

    private RuleResult evaluate(Speaker speaker, String text) {
        Call call = new Call(
                "c-1",
                "b-1",
                "lender-1",
                "Asia/Kolkata",
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                null,
                List.of(
                        new Turn(0, Speaker.AGENT, "Opening"),
                        new Turn(1, speaker, text)
                ),
                List.of()
        );
        return rule.evaluate(
                call,
                BorrowerState.empty(new BorrowerLenderKey("b-1", "lender-1")),
                policy
        );
    }
}
