package com.voiceguard.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.voiceguard.domain.Call;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Computes canonical SHA-256 hashes over raw lines and normalized calls (with sorted keys).
 */
public final class CanonicalHasher {

    private static final ObjectMapper CANONICAL_MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .build();

    private static final HexFormat HEX = HexFormat.of();

    private CanonicalHasher() {
    }

    /**
     * Returns the lowercase SHA-256 hex digest of the UTF-8 encoding of {@code input}.
     */
    public static String sha256Hex(String input) {
        Objects.requireNonNull(input, "input must not be null");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable", e);
        }
    }

    /**
     * Serializes a normalized {@link Call} with sorted property and map keys and returns its SHA-256 hex digest.
     */
    public static String hashCall(Call call) {
        Objects.requireNonNull(call, "call must not be null");
        try {
            String canonicalJson = CANONICAL_MAPPER.writeValueAsString(call);
            return sha256Hex(canonicalJson);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize canonical call", e);
        }
    }
}
