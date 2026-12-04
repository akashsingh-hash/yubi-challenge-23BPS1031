package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.Policy;

/**
 * Pure function evaluating one compliance invariant over {@code (call, borrowerState, policy)}.
 */
@FunctionalInterface
public interface RuleEvaluator {

    RuleResult evaluate(Call call, BorrowerState state, Policy policy);
}
