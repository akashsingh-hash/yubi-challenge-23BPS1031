package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.DetectionConfig;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Severity;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * R9: Turns outside the configured script and language coverage require review.
 */
public final class R9LanguageSupportRule implements RuleEvaluator {

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        DetectionConfig config = policy.detectionConfig();
        if (config.languageMarkers().isEmpty()) {
            return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), state);
        }

        List<Integer> unsupportedTurns = new ArrayList<>();
        for (Turn turn : call.turns()) {
            if (!containsLetters(turn.text())) {
                continue;
            }
            if (containsUnsupportedScript(turn.text()) || !hasSupportedLanguageMarker(turn.text(), config)) {
                unsupportedTurns.add(turn.index());
            }
        }
        if (unsupportedTurns.isEmpty()) {
            return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), state);
        }

        String reason = "Turn(s) outside configured script or language coverage: " + unsupportedTurns;
        Finding finding = new Finding(
                RuleId.R9_LANGUAGE_SUPPORT,
                policy.version(),
                Severity.MEDIUM,
                unsupportedTurns,
                List.of(),
                List.of(),
                reason
        );
        return new RuleResult(VerdictOutcome.REVIEW, List.of(finding), List.of(reason), state);
    }

    private static boolean containsLetters(String text) {
        return text.codePoints().anyMatch(Character::isLetter);
    }

    private static boolean containsUnsupportedScript(String text) {
        return text.codePoints()
                .filter(Character::isLetter)
                .anyMatch(codePoint -> Character.UnicodeScript.of(codePoint) != Character.UnicodeScript.LATIN);
    }

    private static boolean hasSupportedLanguageMarker(String text, DetectionConfig config) {
        int requiredMarkers = SignalMatcher.tokenCount(text) <= 2 ? 1 : 2;
        return config.languageMarkers().values().stream()
                .anyMatch(markers -> SignalMatcher.matchingTermCount(text, markers) >= requiredMarkers);
    }
}
