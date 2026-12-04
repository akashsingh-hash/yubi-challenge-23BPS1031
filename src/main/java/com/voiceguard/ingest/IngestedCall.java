package com.voiceguard.ingest;

import com.voiceguard.domain.Call;

import java.util.Objects;

/**
 * Validated, deduplicated call paired with its canonical SHA-256 content hash.
 */
public record IngestedCall(Call call, String contentHash) {

    public IngestedCall {
        Objects.requireNonNull(call, "call must not be null");
        if (contentHash == null || contentHash.isBlank()) {
            throw new IllegalArgumentException("contentHash must not be blank");
        }
    }
}
