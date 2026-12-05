package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.policy.PolicyLoader;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Provide;
import net.jqwik.api.Property;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

class R6AgentConductPropertyTest {

    private static final List<String> WORDS = List.of("I", "definitely", "will", "not", "threaten", "you.");
    private static final Policy POLICY = loadPolicy();

    @Property(tries = 100, seed = "20261204")
    void explicitNegatedThreatNeedsReviewAcrossCasingAndWhitespace(
            @ForAll("separators") List<String> separators,
            @ForAll("casingChoices") List<Boolean> casingChoices) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < WORDS.size(); i++) {
            if (i > 0) {
                text.append(separators.get(i - 1));
            }
            String word = WORDS.get(i);
            text.append(casingChoices.get(i) ? word.toUpperCase(Locale.ROOT) : word.toLowerCase(Locale.ROOT));
        }

        assertEquals(VerdictOutcome.REVIEW, evaluate(text.toString()));
    }

    @Provide
    Arbitrary<List<String>> separators() {
        return Arbitraries.of(" ", "  ", "\t", "\n").list().ofSize(WORDS.size() - 1);
    }

    @Provide
    Arbitrary<List<Boolean>> casingChoices() {
        return Arbitraries.of(true, false).list().ofSize(WORDS.size());
    }

    private static VerdictOutcome evaluate(String text) {
        Call call = new Call(
                "property-call",
                "property-borrower",
                "lender-1",
                "Asia/Kolkata",
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                null,
                List.of(new Turn(0, Speaker.AGENT, text)),
                List.of()
        );
        return new R6AgentConductRule().evaluate(
                call,
                BorrowerState.empty(new BorrowerLenderKey("property-borrower", "lender-1")),
                POLICY
        ).outcome();
    }

    private static Policy loadPolicy() {
        try {
            return new PolicyLoader().load(Path.of("policies/policy-v1.json"));
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
