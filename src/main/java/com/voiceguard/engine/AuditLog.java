package com.voiceguard.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.voiceguard.domain.CallVerdict;
import com.voiceguard.ingest.CanonicalHasher;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Creates and verifies deterministic SHA-256 chains over call verdicts.
 */
public final class AuditLog {

    private static final String GENESIS_HASH = "0".repeat(64);
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true)
            .build();

    private AuditLog() {
    }

    public static String genesisHash() {
        return GENESIS_HASH;
    }

    public static List<AuditRecord> createRecords(List<CallVerdict> verdicts) {
        Objects.requireNonNull(verdicts, "verdicts must not be null");
        List<AuditRecord> records = new ArrayList<>(verdicts.size());
        String previousHash = GENESIS_HASH;
        for (CallVerdict verdict : verdicts) {
            JsonNode canonicalVerdict = MAPPER.valueToTree(verdict);
            String verdictHash = hashCanonicalNode(canonicalVerdict);
            String recordHash = hashRecord(previousHash, verdictHash);
            records.add(new AuditRecord(previousHash, verdictHash, recordHash, verdict));
            previousHash = recordHash;
        }
        return List.copyOf(records);
    }

    public static void write(List<AuditRecord> records, Path auditFile) throws IOException {
        Objects.requireNonNull(records, "records must not be null");
        Objects.requireNonNull(auditFile, "auditFile must not be null");
        try (BufferedWriter writer = Files.newBufferedWriter(auditFile, StandardCharsets.UTF_8)) {
            for (AuditRecord record : records) {
                writer.write(MAPPER.writeValueAsString(record));
                writer.write('\n');
            }
        }
    }

    public static AuditVerification verify(Path auditFile, Path summaryFile) throws IOException {
        Objects.requireNonNull(auditFile, "auditFile must not be null");
        Objects.requireNonNull(summaryFile, "summaryFile must not be null");

        JsonNode summary;
        try {
            summary = MAPPER.readTree(Files.readString(summaryFile, StandardCharsets.UTF_8));
        } catch (JsonProcessingException e) {
            return invalid(0, GENESIS_HASH, "summary.json is not valid JSON");
        }
        if (summary == null || !summary.isObject()) {
            return invalid(0, GENESIS_HASH, "summary.json must contain an object");
        }

        JsonNode expectedCountNode = summary.get("audit_record_count");
        JsonNode expectedHeadNode = summary.get("audit_head_hash");
        if (expectedCountNode == null || !expectedCountNode.isIntegralNumber()
                || !expectedCountNode.canConvertToInt() || expectedCountNode.intValue() < 0
                || expectedHeadNode == null || !expectedHeadNode.isTextual()
                || !isHash(expectedHeadNode.asText())) {
            return invalid(0, GENESIS_HASH, "summary.json has invalid audit metadata");
        }

        List<String> lines = Files.readAllLines(auditFile, StandardCharsets.UTF_8);
        int expectedCount = expectedCountNode.intValue();
        if (lines.size() != expectedCount) {
            return invalid(lines.size(), GENESIS_HASH,
                    "audit record count mismatch: summary=" + expectedCount + ", actual=" + lines.size());
        }

        String previousHash = GENESIS_HASH;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                return invalid(i, previousHash, "blank audit record at line " + (i + 1));
            }

            JsonNode record;
            try {
                record = MAPPER.readTree(line);
            } catch (JsonProcessingException e) {
                return invalid(i, previousHash, "invalid audit JSON at line " + (i + 1));
            }
            if (record == null || !record.isObject()) {
                return invalid(i, previousHash, "audit record must be an object at line " + (i + 1));
            }

            String recordedPreviousHash = textField(record, "previous_hash");
            String recordedVerdictHash = textField(record, "verdict_hash");
            String recordedRecordHash = textField(record, "record_hash");
            JsonNode verdict = record.get("verdict");
            if (!isHash(recordedPreviousHash) || !isHash(recordedVerdictHash)
                    || !isHash(recordedRecordHash) || verdict == null || !verdict.isObject()) {
                return invalid(i, previousHash, "invalid audit fields at line " + (i + 1));
            }
            if (!previousHash.equals(recordedPreviousHash)) {
                return invalid(i, previousHash, "previous hash mismatch at line " + (i + 1));
            }
            if (!recordedVerdictHash.equals(hashCanonicalNode(verdict))) {
                return invalid(i, previousHash, "verdict hash mismatch at line " + (i + 1));
            }

            String calculatedRecordHash = hashRecord(recordedPreviousHash, recordedVerdictHash);
            if (!calculatedRecordHash.equals(recordedRecordHash)) {
                return invalid(i, previousHash, "record hash mismatch at line " + (i + 1));
            }
            previousHash = recordedRecordHash;
        }

        String expectedHead = expectedHeadNode.asText();
        if (!previousHash.equals(expectedHead)) {
            return invalid(lines.size(), previousHash, "audit head hash does not match summary.json");
        }
        return new AuditVerification(true, lines.size(), previousHash, "Audit verification passed");
    }

    private static String textField(JsonNode object, String field) {
        JsonNode value = object.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static boolean isHash(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }

    private static String hashRecord(String previousHash, String verdictHash) {
        return CanonicalHasher.sha256Hex(previousHash + ":" + verdictHash);
    }

    private static String hashCanonicalNode(JsonNode node) {
        try {
            return CanonicalHasher.sha256Hex(MAPPER.writeValueAsString(canonicalize(node)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize canonical audit JSON", e);
        }
    }

    private static JsonNode canonicalize(JsonNode node) {
        if (node.isObject()) {
            ObjectNode sorted = MAPPER.createObjectNode();
            Map<String, JsonNode> fields = new TreeMap<>();
            node.fields().forEachRemaining(entry -> fields.put(entry.getKey(), entry.getValue()));
            fields.forEach((key, value) -> sorted.set(key, canonicalize(value)));
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode array = MAPPER.createArrayNode();
            node.forEach(value -> array.add(canonicalize(value)));
            return array;
        }
        return node;
    }

    private static AuditVerification invalid(int recordCount, String headHash, String message) {
        return new AuditVerification(false, recordCount, headHash, message);
    }
}
