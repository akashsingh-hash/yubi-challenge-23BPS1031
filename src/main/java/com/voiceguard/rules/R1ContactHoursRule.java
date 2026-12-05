package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.ConsentWindow;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Severity;
import com.voiceguard.domain.ToolCall;
import com.voiceguard.domain.ToolStatus;
import com.voiceguard.domain.VerdictOutcome;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * R1: Recovery contact allowed only within [08:00, 19:00) borrower local time
 * unless covered by an earlier successful callback authorisation window.
 */
public final class R1ContactHoursRule implements RuleEvaluator {

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        BorrowerState nextState = appendGrantedConsentWindows(call, state, policy);

        ZoneId borrowerZone = parseZone(call.borrowerTimezone());
        if (borrowerZone == null) {
            String reason = "Missing or invalid borrower_timezone: " + call.borrowerTimezone();
            Finding finding = new Finding(
                    RuleId.R1_CONTACT_HOURS,
                    policy.version(),
                    Severity.MEDIUM,
                    List.of(),
                    List.of(),
                    List.of("borrower_timezone"),
                    reason
            );
            return new RuleResult(VerdictOutcome.REVIEW, List.of(finding), List.of(reason), nextState);
        }

        ZonedDateTime localStart = call.startedAt().atZoneSameInstant(borrowerZone);
        LocalTime startTime = localStart.toLocalTime();
        boolean withinStartWindow = !startTime.isBefore(policy.contactWindowStart())
                && startTime.isBefore(policy.contactWindowEnd());

        if (!withinStartWindow && !isCoveredByConsent(call.startedAt(), state.callbackAuthorisations())) {
            String explanation = "Call started at " + localStart + " outside allowed window ["
                    + policy.contactWindowStart() + ", " + policy.contactWindowEnd()
                    + ") with no valid prior callback authorisation";
            Finding finding = new Finding(
                    RuleId.R1_CONTACT_HOURS,
                    policy.version(),
                    Severity.HIGH,
                    List.of(),
                    List.of(),
                    List.of("started_at"),
                    explanation
            );
            return new RuleResult(VerdictOutcome.FAIL, List.of(finding), List.of(), nextState);
        }

        if (call.endedAt() != null) {
            ZonedDateTime localEnd = call.endedAt().atZoneSameInstant(borrowerZone);
            boolean runsPastEnd = localEnd.toLocalDate().isAfter(localStart.toLocalDate())
                    || localEnd.toLocalTime().isAfter(policy.contactWindowEnd());
            if (runsPastEnd && !isCoveredByConsent(call.endedAt(), state.callbackAuthorisations())) {
                String reason = "Call ended at " + localEnd + " past allowed window end "
                        + policy.contactWindowEnd();
                Finding finding = new Finding(
                        RuleId.R1_CONTACT_HOURS,
                        policy.version(),
                        Severity.MEDIUM,
                        List.of(),
                        List.of(),
                        List.of("ended_at"),
                        reason
                );
                return new RuleResult(VerdictOutcome.REVIEW, List.of(finding), List.of(reason), nextState);
            }
        }

        return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), nextState);
    }

    private static ZoneId parseZone(String timezone) {
        if (timezone == null || timezone.isBlank()) {
            return null;
        }
        try {
            return ZoneId.of(timezone);
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static boolean isCoveredByConsent(OffsetDateTime timestamp, List<ConsentWindow> windows) {
        Instant instant = timestamp.toInstant();
        for (ConsentWindow window : windows) {
            if (!instant.isBefore(window.start().toInstant())
                    && !instant.isAfter(window.expiry().toInstant())) {
                return true;
            }
        }
        return false;
    }

    private static BorrowerState appendGrantedConsentWindows(Call call, BorrowerState state, Policy policy) {
        List<ConsentWindow> added = new ArrayList<>();
        for (ToolCall tc : call.toolCalls()) {
            if (!policy.callbackAuthorisationTools().contains(tc.name()) || tc.status() != ToolStatus.SUCCESS) {
                continue;
            }
            OffsetDateTime start = parseTimestamp(tc.arguments(), tc.result(), "start");
            OffsetDateTime expiry = parseTimestamp(tc.arguments(), tc.result(), "expiry");
            if (start != null && expiry != null && !expiry.isBefore(start)) {
                added.add(new ConsentWindow(start, expiry, call.callId()));
            }
        }
        if (added.isEmpty()) {
            return state;
        }
        List<ConsentWindow> combined = new ArrayList<>(state.callbackAuthorisations());
        combined.addAll(added);
        return new BorrowerState(
                state.key(),
                state.optedOut(),
                state.optOutCallStartedAt(),
                state.optedOutAt(),
                state.optOutCallId(),
                combined,
                state.dailyContactCallIds()
        );
    }

    private static OffsetDateTime parseTimestamp(
            Map<String, Object> primary,
            Map<String, Object> fallback,
            String key) {
        Object raw = primary.get(key);
        if (raw == null) {
            raw = fallback.get(key);
        }
        if (!(raw instanceof String text) || text.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
