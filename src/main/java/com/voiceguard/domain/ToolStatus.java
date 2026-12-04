package com.voiceguard.domain;

/**
 * Execution outcome status of a tool call.
 */
public enum ToolStatus {
    SUCCESS,
    FAILED,
    TIMEOUT,
    ERROR
}
