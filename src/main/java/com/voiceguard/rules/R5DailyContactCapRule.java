package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.Severity;
import com.voiceguard.domain.VerdictOutcome;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * R5: Limits distinct calls per borrower/lender and borrower-local calendar day.
 */
public final class R5DailyContactCapRule implements RuleEvaluator {

    @Override
    public RuleResult evaluate(Call call, BorrowerState state, Policy policy) {
        Objects.requireNonNull(call, "call must not be null");
        Objects.requireNonNull(state, "state must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        ZoneId zone;
        try {
            zone = ZoneId.of(call.borrowerTimezone());
        } catch (DateTimeException | NullPointerException e) {
            String reason = "R5 cannot determine the borrower-local date from borrower_timezone: "
                    + call.borrowerTimezone();
            Finding finding = new Finding(
                    RuleId.R5_DAILY_CONTACT_CAP,
                    policy.version(),
                    Severity.MEDIUM,
                    List.of(),
                    List.of(),
                    List.of("borrower_timezone"),
                    reason
            );
            return new RuleResult(VerdictOutcome.REVIEW, List.of(finding), List.of(reason), state);
        }

        LocalDate localDate = call.startedAt().atZoneSameInstant(zone).toLocalDate();
        Set<String> existingCallIds = state.dailyContactCallIds().getOrDefault(localDate, Set.of());
        if (existingCallIds.contains(call.callId())) {
            return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), state);
        }

        boolean exceedsCap = existingCallIds.size() >= policy.dailyContactCap();
        Map<LocalDate, Set<String>> updatedContacts = new LinkedHashMap<>(state.dailyContactCallIds());
        Set<String> updatedCallIds = new LinkedHashSet<>(existingCallIds);
        updatedCallIds.add(call.callId());
        updatedContacts.put(localDate, updatedCallIds);

        BorrowerState nextState = new BorrowerState(
                state.key(),
                state.optedOut(),
                state.optOutCallStartedAt(),
                state.optedOutAt(),
                state.optOutCallId(),
                state.callbackAuthorisations(),
                updatedContacts
        );
        if (!exceedsCap) {
            return new RuleResult(VerdictOutcome.PASS, List.of(), List.of(), nextState);
        }

        String explanation = "Daily contact cap of " + policy.dailyContactCap()
                + " exceeded for borrower/lender on borrower-local date " + localDate
                + " (contact " + (existingCallIds.size() + 1) + ")";
        Finding finding = new Finding(
                RuleId.R5_DAILY_CONTACT_CAP,
                policy.version(),
                Severity.HIGH,
                List.of(),
                List.of(),
                List.of("borrower_id", "lender_id", "started_at"),
                explanation
        );
        return new RuleResult(VerdictOutcome.FAIL, List.of(finding), List.of(), nextState);
    }
}
