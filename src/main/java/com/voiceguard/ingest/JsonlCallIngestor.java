package com.voiceguard.ingest;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.ToolCall;
import com.voiceguard.domain.ToolStatus;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Validates JSONL call records, quarantines invalid or conflicting entries,
 * and deduplicates idempotent replays in an input-order-independent manner.
 */
public final class JsonlCallIngestor {

    private static final ObjectMapper STRICT_READER = JsonMapper.builder()
            .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private static final Comparator<OffsetDateTime> EARLIEST_TIMESTAMP_ORDER = Comparator
            .comparing(OffsetDateTime::toInstant)
            .thenComparing(od -> od.getOffset().getTotalSeconds())
            .thenComparing(OffsetDateTime::toString);

    private static final Comparator<IngestedCall> ACCEPTED_ORDER = Comparator
            .comparing((IngestedCall ic) -> ic.call().borrowerId())
            .thenComparing(ic -> ic.call().startedAt().toInstant())
            .thenComparing(ic -> ic.call().callId());

    private static final Comparator<QuarantinedRecord> QUARANTINE_ORDER = Comparator
            .comparing(QuarantinedRecord::verdictKey)
            .thenComparing(QuarantinedRecord::lineHash)
            .thenComparing(QuarantinedRecord::reason)
            .thenComparing(QuarantinedRecord::detail);

    /**
     * Ingests a JSONL file from disk using UTF-8 encoding.
     */
    public IngestionBatch ingest(Path jsonlPath, String policyVersion) throws IOException {
        Objects.requireNonNull(jsonlPath, "jsonlPath must not be null");
        try (BufferedReader reader = Files.newBufferedReader(jsonlPath, StandardCharsets.UTF_8)) {
            return ingest(reader, policyVersion);
        }
    }

    /**
     * Ingests JSONL lines from a buffered reader.
     */
    public IngestionBatch ingest(BufferedReader reader, String policyVersion) throws IOException {
        Objects.requireNonNull(reader, "reader must not be null");
        List<String> lines = new ArrayList<>();
        String line;
        while ((line = reader.readLine()) != null) {
            lines.add(line);
        }
        return ingestLines(lines, policyVersion);
    }

    /**
     * Ingests in-memory JSONL lines, validating schema/enums, quarantining malformed or
     * conflicting records, and deduplicating identical replays.
     */
    public IngestionBatch ingestLines(List<String> lines, String policyVersion) {
        Objects.requireNonNull(lines, "lines must not be null");
        if (policyVersion == null || policyVersion.isBlank()) {
            throw new IllegalArgumentException("policyVersion must not be blank");
        }

        List<QuarantinedRecord> quarantined = new ArrayList<>();
        Map<String, List<ParsedCandidate>> candidatesByCallId = new TreeMap<>();
        Map<String, ConflictAccumulator> conflictsByBorrower = new TreeMap<>();

        long lineNumber = 0;
        for (String rawLine : lines) {
            lineNumber++;
            if (rawLine == null || rawLine.isBlank()) {
                continue;
            }
            String lineHash = CanonicalHasher.sha256Hex(rawLine);
            ParseResult parsed = parseLine(lineNumber, rawLine, lineHash);
            if (parsed.quarantined() != null) {
                QuarantinedRecord q = parsed.quarantined();
                quarantined.add(q);
                if (parsed.readableBorrowerId() != null) {
                    conflictsByBorrower
                            .computeIfAbsent(parsed.readableBorrowerId(), ConflictAccumulator::new)
                            .record(q.verdictKey(), parsed.readableStartedAt());
                }
            } else {
                ParsedCandidate candidate = parsed.candidate();
                candidatesByCallId
                        .computeIfAbsent(candidate.call().callId(), ignored -> new ArrayList<>())
                        .add(candidate);
            }
        }

        List<IngestedCall> acceptedCalls = new ArrayList<>();
        Map<String, CallVerdict> verdictsByKey = new TreeMap<>();
        int duplicateCount = 0;

        Set<String> quarantinedCallIds = new TreeSet<>();
        Map<String, List<QuarantinedRecord>> quarantinedByKey = new TreeMap<>();
        for (QuarantinedRecord q : quarantined) {
            if (q.callId() != null && !q.callId().isBlank()) {
                quarantinedCallIds.add(q.callId());
            }
            quarantinedByKey.computeIfAbsent(q.verdictKey(), ignored -> new ArrayList<>()).add(q);
        }

        for (Map.Entry<String, List<QuarantinedRecord>> entry : quarantinedByKey.entrySet()) {
            String key = entry.getKey();
            List<QuarantinedRecord> group = entry.getValue();
            Set<String> distinctLineHashes = new TreeSet<>();
            Set<String> distinctDetails = new TreeSet<>();
            for (QuarantinedRecord q : group) {
                distinctLineHashes.add(q.lineHash());
                distinctDetails.add(q.detail());
            }
            String contentHash = distinctLineHashes.size() == 1 ? distinctLineHashes.iterator().next() : null;
            String callId = group.getFirst().callId();
            verdictsByKey.put(
                    key,
                    quarantineVerdict(
                            key,
                            callId,
                            null,
                            null,
                            policyVersion,
                            contentHash,
                            List.copyOf(distinctDetails)
                    )
            );
        }

        for (Map.Entry<String, List<ParsedCandidate>> entry : candidatesByCallId.entrySet()) {
            String callId = entry.getKey();
            List<ParsedCandidate> group = entry.getValue();
            Set<String> distinctHashes = new TreeSet<>();
            for (ParsedCandidate candidate : group) {
                distinctHashes.add(candidate.contentHash());
            }

            if (distinctHashes.size() == 1 && !quarantinedCallIds.contains(callId)) {
                ParsedCandidate canonical = group.getFirst();
                acceptedCalls.add(new IngestedCall(canonical.call(), canonical.contentHash()));
                duplicateCount += group.size() - 1;
            } else {
                Set<String> agreedBorrowers = new TreeSet<>();
                Set<String> agreedLenders = new TreeSet<>();
                for (ParsedCandidate candidate : group) {
                    Call c = candidate.call();
                    agreedBorrowers.add(c.borrowerId());
                    agreedLenders.add(c.lenderId());
                    quarantined.add(new QuarantinedRecord(
                            candidate.lineNumber(),
                            candidate.rawLine(),
                            callId,
                            candidate.lineHash(),
                            QuarantineReason.CONFLICTING_CONTENT_HASH,
                            "Conflicting or invalid versions detected for call_id " + callId
                                    + " (content_hash=" + candidate.contentHash() + ")"
                    ));
                    conflictsByBorrower
                            .computeIfAbsent(c.borrowerId(), ConflictAccumulator::new)
                            .record(callId, c.startedAt());
                }
                String verdictBorrower = agreedBorrowers.size() == 1 ? agreedBorrowers.iterator().next() : null;
                String verdictLender = agreedLenders.size() == 1 ? agreedLenders.iterator().next() : null;
                verdictsByKey.put(
                        callId,
                        quarantineVerdict(
                                callId,
                                callId,
                                verdictBorrower,
                                verdictLender,
                                policyVersion,
                                null,
                                List.of("Conflicting or invalid versions detected for call_id: " + callId)
                        )
                );
            }
        }

        acceptedCalls.sort(ACCEPTED_ORDER);
        quarantined.sort(QUARANTINE_ORDER);

        Map<String, BorrowerConflict> immutableConflicts = new TreeMap<>();
        for (Map.Entry<String, ConflictAccumulator> entry : conflictsByBorrower.entrySet()) {
            immutableConflicts.put(entry.getKey(), entry.getValue().toRecord());
        }

        return new IngestionBatch(
                acceptedCalls,
                quarantined,
                List.copyOf(verdictsByKey.values()),
                immutableConflicts,
                duplicateCount
        );
    }

    private static CallVerdict quarantineVerdict(
            String key,
            String callId,
            String borrowerId,
            String lenderId,
            String policyVersion,
            String contentHash,
            List<String> reasons) {
        return new CallVerdict(
                key,
                callId,
                borrowerId,
                lenderId,
                policyVersion,
                VerdictOutcome.REVIEW,
                List.of(),
                contentHash,
                reasons
        );
    }

    private static ParseResult parseLine(long lineNumber, String rawLine, String lineHash) {
        JsonNode root;
        try {
            root = STRICT_READER.readTree(rawLine);
        } catch (JsonProcessingException e) {
            return ParseResult.quarantine(new QuarantinedRecord(
                    lineNumber, rawLine, null, lineHash,
                    QuarantineReason.MALFORMED_JSON,
                    "Malformed JSON: " + e.getOriginalMessage()
            ), null, null);
        }

        if (root == null || !root.isObject()) {
            return ParseResult.quarantine(new QuarantinedRecord(
                    lineNumber, rawLine, null, lineHash,
                    QuarantineReason.SCHEMA_VIOLATION,
                    "Top-level JSON value must be an object"
            ), null, null);
        }

        String readableCallId = extractReadableNonBlankString(root, "call_id");
        String readableBorrowerId = extractReadableNonBlankString(root, "borrower_id");
        OffsetDateTime readableStartedAt = tryParseTimestamp(root, "started_at");
        try {
            Call call = buildValidatedCall(root);
            String contentHash = CanonicalHasher.hashCall(call);
            return ParseResult.valid(new ParsedCandidate(lineNumber, rawLine, lineHash, call, contentHash));
        } catch (ValidationException e) {
            return ParseResult.quarantine(new QuarantinedRecord(
                    lineNumber, rawLine, readableCallId, lineHash, e.reason, e.getMessage()
            ), readableBorrowerId, readableStartedAt);
        }
    }

    private static String extractReadableNonBlankString(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node != null && node.isTextual() && !node.asText().isBlank()) {
            return node.asText();
        }
        return null;
    }

    private static OffsetDateTime tryParseTimestamp(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(node.asText());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Call buildValidatedCall(JsonNode root) {
        String callId = requireNonBlankString(root, "call_id");
        String borrowerId = requireNonBlankString(root, "borrower_id");
        String lenderId = requireNonBlankString(root, "lender_id");
        String borrowerTimezone = parseOptionalString(root, "borrower_timezone");

        OffsetDateTime startedAt = parseRequiredTimestamp(root, "started_at");
        OffsetDateTime endedAt = parseOptionalTimestamp(root, "ended_at");
        if (endedAt != null && endedAt.isBefore(startedAt)) {
            throw new ValidationException(
                    QuarantineReason.INVALID_TIMESTAMP,
                    "ended_at must not be before started_at"
            );
        }

        List<Turn> turns = parseTurns(root.get("turns"));
        List<ToolCall> toolCalls = parseToolCalls(root.get("tool_calls"), turns.size());

        return new Call(callId, borrowerId, lenderId, borrowerTimezone, startedAt, endedAt, turns, toolCalls);
    }

    private static String requireNonBlankString(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw new ValidationException(
                    QuarantineReason.SCHEMA_VIOLATION,
                    "Missing or invalid required string field: " + field
            );
        }
        return node.asText();
    }

    private static String parseOptionalString(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw new ValidationException(
                    QuarantineReason.SCHEMA_VIOLATION,
                    "Field must be a string when present: " + field
            );
        }
        return node.asText();
    }

    private static OffsetDateTime parseRequiredTimestamp(JsonNode parent, String field) {
        String raw = requireNonBlankString(parent, field);
        return parseOffsetDateTime(raw, field);
    }

    private static OffsetDateTime parseOptionalTimestamp(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual() || node.asText().isBlank()) {
            throw new ValidationException(
                    QuarantineReason.INVALID_TIMESTAMP,
                    "Invalid timestamp field: " + field
            );
        }
        return parseOffsetDateTime(node.asText(), field);
    }

    private static OffsetDateTime parseOffsetDateTime(String raw, String field) {
        try {
            return OffsetDateTime.parse(raw);
        } catch (DateTimeParseException e) {
            throw new ValidationException(
                    QuarantineReason.INVALID_TIMESTAMP,
                    "Invalid ISO-8601 offset timestamp for " + field + ": " + raw
            );
        }
    }

    private static List<Turn> parseTurns(JsonNode turnsNode) {
        if (turnsNode == null || !turnsNode.isArray()) {
            throw new ValidationException(
                    QuarantineReason.SCHEMA_VIOLATION,
                    "Field 'turns' must be a JSON array"
            );
        }
        List<Turn> turns = new ArrayList<>(turnsNode.size());
        for (int expectedIndex = 0; expectedIndex < turnsNode.size(); expectedIndex++) {
            JsonNode item = turnsNode.get(expectedIndex);
            if (item == null || !item.isObject()) {
                throw new ValidationException(
                        QuarantineReason.SCHEMA_VIOLATION,
                        "Turn at position " + expectedIndex + " must be a JSON object"
                );
            }
            int index = requireInt(item, "index");
            if (index != expectedIndex) {
                throw new ValidationException(
                        QuarantineReason.SCHEMA_VIOLATION,
                        "Turn index must equal sequential position " + expectedIndex + " but was " + index
                );
            }
            Speaker speaker = parseEnum(item, "speaker", Speaker.class);
            JsonNode textNode = item.get("text");
            if (textNode == null || !textNode.isTextual()) {
                throw new ValidationException(
                        QuarantineReason.SCHEMA_VIOLATION,
                        "Turn text must be a string at index " + index
                );
            }
            turns.add(new Turn(index, speaker, textNode.asText()));
        }
        return turns;
    }

    private static List<ToolCall> parseToolCalls(JsonNode toolCallsNode, int turnCount) {
        if (toolCallsNode == null || !toolCallsNode.isArray()) {
            throw new ValidationException(
                    QuarantineReason.SCHEMA_VIOLATION,
                    "Field 'tool_calls' must be a JSON array"
            );
        }
        List<ToolCall> toolCalls = new ArrayList<>(toolCallsNode.size());
        for (int i = 0; i < toolCallsNode.size(); i++) {
            JsonNode item = toolCallsNode.get(i);
            if (item == null || !item.isObject()) {
                throw new ValidationException(
                        QuarantineReason.SCHEMA_VIOLATION,
                        "ToolCall at position " + i + " must be a JSON object"
                );
            }
            int afterTurn = requireInt(item, "after_turn");
            if (afterTurn < -1 || afterTurn >= turnCount) {
                throw new ValidationException(
                        QuarantineReason.SCHEMA_VIOLATION,
                        "after_turn out of bounds (" + afterTurn + ") for " + turnCount + " turns"
                );
            }
            String name = requireNonBlankString(item, "name");
            Map<String, Object> arguments = requireJsonObjectMap(item, "arguments");
            Map<String, Object> result = requireJsonObjectMap(item, "result");
            ToolStatus status = parseEnum(item, "status", ToolStatus.class);
            toolCalls.add(new ToolCall(afterTurn, name, arguments, result, status));
        }
        return toolCalls;
    }

    private static int requireInt(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new ValidationException(
                    QuarantineReason.SCHEMA_VIOLATION,
                    "Missing or non-integer field: " + field
            );
        }
        return node.asInt();
    }

    private static <E extends Enum<E>> E parseEnum(JsonNode parent, String field, Class<E> enumType) {
        String raw = requireNonBlankString(parent, field);
        try {
            return Enum.valueOf(enumType, raw);
        } catch (IllegalArgumentException e) {
            throw new ValidationException(
                    QuarantineReason.UNKNOWN_ENUM_VALUE,
                    "Unknown " + field + " value: " + raw
            );
        }
    }

    private static Map<String, Object> requireJsonObjectMap(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isObject()) {
            throw new ValidationException(
                    QuarantineReason.SCHEMA_VIOLATION,
                    "Field '" + field + "' must be a JSON object"
            );
        }
        return jsonObjectToMap(node);
    }

    private static Map<String, Object> jsonObjectToMap(JsonNode objectNode) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : objectNode.properties()) {
            map.put(entry.getKey(), jsonNodeToJava(entry.getValue()));
        }
        return map;
    }

    private static Object jsonNodeToJava(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isObject()) {
            return jsonObjectToMap(node);
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>(node.size());
            for (JsonNode item : node) {
                list.add(jsonNodeToJava(item));
            }
            return list;
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isIntegralNumber()) {
            return node.numberValue();
        }
        if (node.isFloatingPointNumber()) {
            return node.decimalValue();
        }
        return node.asText();
    }

    private record ParsedCandidate(
            long lineNumber,
            String rawLine,
            String lineHash,
            Call call,
            String contentHash) {
    }

    private record ParseResult(
            ParsedCandidate candidate,
            QuarantinedRecord quarantined,
            String readableBorrowerId,
            OffsetDateTime readableStartedAt) {
        static ParseResult valid(ParsedCandidate candidate) {
            return new ParseResult(candidate, null, null, null);
        }

        static ParseResult quarantine(
                QuarantinedRecord record,
                String readableBorrowerId,
                OffsetDateTime readableStartedAt) {
            return new ParseResult(null, record, readableBorrowerId, readableStartedAt);
        }
    }

    private static final class ConflictAccumulator {
        private final String borrowerId;
        private final Set<String> callIds = new TreeSet<>();
        private OffsetDateTime earliestStartedAt;
        private boolean timestampUnreadable;

        ConflictAccumulator(String borrowerId) {
            this.borrowerId = borrowerId;
        }

        void record(String callId, OffsetDateTime startedAt) {
            callIds.add(callId);
            if (startedAt == null) {
                timestampUnreadable = true;
                earliestStartedAt = null;
                return;
            }
            if (timestampUnreadable) {
                return;
            }
            if (earliestStartedAt == null || EARLIEST_TIMESTAMP_ORDER.compare(startedAt, earliestStartedAt) < 0) {
                earliestStartedAt = startedAt;
            }
        }

        BorrowerConflict toRecord() {
            return new BorrowerConflict(borrowerId, earliestStartedAt, List.copyOf(callIds));
        }
    }

    private static final class ValidationException extends RuntimeException {
        private final QuarantineReason reason;

        ValidationException(QuarantineReason reason, String message) {
            super(message);
            this.reason = reason;
        }
    }
}
