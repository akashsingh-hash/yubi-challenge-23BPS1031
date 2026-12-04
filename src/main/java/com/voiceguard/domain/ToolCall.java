package com.voiceguard.domain;

import java.util.Map;
import java.util.Objects;

/**
 * Tool invocation performed during or immediately prior to a call.
 */
public record ToolCall(
        int afterTurn,
        String name,
        Map<String, Object> arguments,
        Map<String, Object> result,
        ToolStatus status) {

    public ToolCall {
        if (afterTurn < -1) {
            throw new IllegalArgumentException("afterTurn must be >= -1");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("tool name must not be blank");
        }
        arguments = DefensiveCopies.deepCopyMap(arguments, "arguments");
        result = DefensiveCopies.deepCopyMap(result, "result");
        Objects.requireNonNull(status, "status must not be null");
    }
}
