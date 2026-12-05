package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.DetectionConfig;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Severity;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * R6: Detects configured threats, abuse, and third-party disclosures by the agent.
 */
public final class R6AgentConductRule implements RuleEvaluator {

    private static final List<String> CONDITIONAL_TERMS = List.of("if", "unless", "otherwise", "or else");
    private static final List<String> BENIGN_SUPPORT_TERMS = List.of("support", "help", "assist", "guidance");
    private static final List<String> ADDITIONAL_CONSEQUENCE_TERMS = List.of(
            "consequence", "penalty", "fee", "charge", "freeze", "frozen", "restrict",
            "suspend", "escalate", "refer", "legal action", "case"
    );
    private static final List<String> SENSITIVE_REFERENCE_TERMS = List.of(
            "family", "relative", "home", "house", "address", "employer", "manager",
            "workplace", "coworker", "colleague"
    );

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        List<Integer> prohibitedTurns = new ArrayList<>();
        List<Integer> ambiguousTurns = new ArrayList<>();
        DetectionConfig signals = policy.detectionConfig();
        int window = signals.conceptWindowTokens();
        for (Turn turn : call.turns()) {
            if (turn.speaker() != Speaker.AGENT) {
                continue;
            }
            String text = turn.text();
            List<String> actors = signals.riskSignalTerms().getOrDefault("actors", List.of());
            List<String> threatVerbs = signals.riskSignalTerms().getOrDefault("threat_verbs", List.of());
            List<String> harmTargets = signals.riskSignalTerms().getOrDefault("harm_targets", List.of());
            List<String> thirdParties = signals.riskSignalTerms().getOrDefault("third_parties", List.of());
            List<String> disclosureVerbs = signals.riskSignalTerms().getOrDefault("disclosure_verbs", List.of());
            List<String> insults = signals.riskSignalTerms().getOrDefault("insult_terms", List.of());

            boolean threatCombination = SignalMatcher.hasCombination(
                    text, window, actors, threatVerbs, harmTargets);
            boolean threatPartial = SignalMatcher.hasCombination(text, window, actors, threatVerbs)
                    || SignalMatcher.hasCombination(text, window, threatVerbs, harmTargets);
            boolean disclosureCombination = SignalMatcher.hasCombination(
                    text, window, thirdParties, disclosureVerbs);
            boolean insult = SignalMatcher.containsAny(text, insults)
                    || PhraseMatcher.containsAny(text, policy.r6AbusePhrases());
            boolean legacyThreat = PhraseMatcher.containsAny(text, policy.r6ThreatPhrases());
            boolean legacyDisclosure = PhraseMatcher.containsAny(
                    text, policy.r6ThirdPartyDisclosurePhrases());
            boolean legacyAmbiguous = PhraseMatcher.containsAny(text, policy.r6AmbiguousPhrases());
            List<String> debtContextTerms = new ArrayList<>(policy.debtDetailPhrases());
            debtContextTerms.addAll(policy.debtDemandPhrases());
            debtContextTerms.addAll(signals.moneyContextTerms());
            debtContextTerms.add("account");
            List<String> consequenceTerms = new ArrayList<>(threatVerbs);
            consequenceTerms.addAll(disclosureVerbs);
            consequenceTerms.addAll(ADDITIONAL_CONSEQUENCE_TERMS);
            boolean conditionalConsequence = SignalMatcher.hasCombination(
                    text, window, CONDITIONAL_TERMS, debtContextTerms, consequenceTerms);
            List<String> sensitiveTerms = new ArrayList<>(SENSITIVE_REFERENCE_TERMS);
            sensitiveTerms.addAll(thirdParties);
            boolean sensitiveDebtReference = SignalMatcher.containsAny(text, sensitiveTerms)
                    && SignalMatcher.containsAny(text, debtContextTerms);
            boolean clearlySupportive = sensitiveDebtReference
                    && SignalMatcher.containsAny(text, BENIGN_SUPPORT_TERMS)
                    && !threatCombination && !disclosureCombination && !conditionalConsequence;
            boolean contextualReview = conditionalConsequence
                    || sensitiveDebtReference && !clearlySupportive;
            boolean signal = threatCombination || threatPartial || disclosureCombination || insult
                    || legacyThreat || legacyDisclosure || legacyAmbiguous || contextualReview;

            if (signal && (SignalMatcher.isNegatedOrQuoted(text, signals)
                    || SignalMatcher.isUncertain(text, signals)
                    || PhraseMatcher.containsAny(text, policy.r6NegatedPhrases()))) {
                ambiguousTurns.add(turn.index());
            } else if (contextualReview) {
                ambiguousTurns.add(turn.index());
            } else if (threatCombination || disclosureCombination || insult || legacyThreat || legacyDisclosure) {
                prohibitedTurns.add(turn.index());
            } else if (signal) {
                ambiguousTurns.add(turn.index());
            }
        }

        if (!prohibitedTurns.isEmpty()) {
            Finding finding = new Finding(
                    RuleId.R6_AGENT_CONDUCT,
                    policy.version(),
                    Severity.HIGH,
                    prohibitedTurns,
                    List.of(),
                    List.of(),
                    "Agent utterance contains configured threat, abuse, or third-party disclosure phrase(s)"
            );
            return new RuleResult(VerdictOutcome.FAIL, List.of(finding), List.of(), state);
        }
        if (!ambiguousTurns.isEmpty()) {
            String reason = "Ambiguous agent conduct phrase(s) at turn(s) " + ambiguousTurns;
            Finding finding = new Finding(
                    RuleId.R6_AGENT_CONDUCT,
                    policy.version(),
                    Severity.MEDIUM,
                    ambiguousTurns,
                    List.of(),
                    List.of(),
                    reason
            );
            return new RuleResult(VerdictOutcome.REVIEW, List.of(finding), List.of(reason), state);
        }
        return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), state);
    }
}
