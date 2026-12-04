package com.voiceguard.domain;

import java.util.Objects;

/**
 * Single utterance turn in a call transcript.
 */
public record Turn(int index, Speaker speaker, String text) {

    public Turn {
        if (index < 0) {
            throw new IllegalArgumentException("turn index must be >= 0");
        }
        Objects.requireNonNull(speaker, "speaker must not be null");
        Objects.requireNonNull(text, "text must not be null");
    }
}
