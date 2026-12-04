package com.voiceguard.ingest;

import com.voiceguard.domain.Call;
import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.ToolStatus;
import com.voiceguard.domain.VerdictOutcome;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonlCallIngestorTest {

    private static final String POLICY_VERSION = "v1";
    private final JsonlCallIngestor ingestor = new JsonlCallIngestor();

    private static String validCallJson(
            String callId,
            String borrowerId,
            String lenderId,
            String timezone,
            String startedAt,
            String endedAt) {
        String tzField = timezone == null ? "" : "\"borrower_timezone\": \"" + timezone + "\", ";
        String endField = endedAt == null ? "" : "\"ended_at\": \"" + endedAt + "\", ";
        return """
                {"call_id": "%s", "borrower_id": "%s", "lender_id": "%s", %s"started_at": "%s", %s"turns": [{"index": 0, "speaker": "AGENT", "text": "Hello, automated call."}, {"index": 1, "speaker": "BORROWER", "text": "Yes"}], "tool_calls": [{"after_turn": 1, "name": "verify_identity", "arguments": {"method": "dob", "meta": {"b": 2, "a": 1}}, "result": {"verified": true}, "status": "SUCCESS"}]}
                """.formatted(callId, borrowerId, lenderId, tzField, startedAt, endField).trim();
    }

    @Test
    void ingestsValidCallWithTimezoneAndOptionalEndedAt() {
        String line = validCallJson(
                "call-1", "bor-1", "len-1", "Asia/Kolkata",
                "2026-12-04T10:15:00+05:30", "2026-12-04T10:20:00+05:30"
        );

        IngestionBatch batch = ingestor.ingestLines(List.of(line), POLICY_VERSION);

        assertEquals(1, batch.acceptedCalls().size());
        assertTrue(batch.quarantined().isEmpty());
        assertTrue(batch.quarantinedVerdicts().isEmpty());
        assertEquals(0, batch.duplicateCount());

        Call call = batch.acceptedCalls().getFirst().call();
        assertEquals("call-1", call.callId());
        assertEquals("bor-1", call.borrowerId());
        assertEquals("len-1", call.lenderId());
        assertEquals("Asia/Kolkata", call.borrowerTimezone());
        assertEquals(2, call.turns().size());
        assertEquals(Speaker.AGENT, call.turns().get(0).speaker());
        assertEquals(ToolStatus.SUCCESS, call.toolCalls().getFirst().status());
    }

    @Test
    void keepsMissingOrInvalidTimezoneAsAcceptedCallForDownstreamReview() {
        String missingTz = validCallJson(
                "call-no-tz", "bor-1", "len-1", null,
                "2026-12-04T10:15:00+05:30", null
        );
        String invalidTz = validCallJson(
                "call-bad-tz", "bor-2", "len-1", "Mars/Olympus",
                "2026-12-04T10:15:00+05:30", null
        );

        IngestionBatch batch = ingestor.ingestLines(List.of(missingTz, invalidTz), POLICY_VERSION);

        assertEquals(2, batch.acceptedCalls().size());
        assertTrue(batch.quarantined().isEmpty());
    }

    @Test
    void quarantinesMalformedJsonAndEmitsReviewKeyedByLineHash() {
        String badJson = "{\"call_id\": \"broken\", \"turns\": [";

        IngestionBatch batch = ingestor.ingestLines(List.of(badJson), POLICY_VERSION);

        assertTrue(batch.acceptedCalls().isEmpty());
        assertEquals(1, batch.quarantined().size());
        QuarantinedRecord q = batch.quarantined().getFirst();
        assertEquals(QuarantineReason.MALFORMED_JSON, q.reason());
        assertNull(q.callId());
        assertEquals(CanonicalHasher.sha256Hex(badJson), q.lineHash());

        assertEquals(1, batch.quarantinedVerdicts().size());
        CallVerdict verdict = batch.quarantinedVerdicts().getFirst();
        assertEquals(VerdictOutcome.REVIEW, verdict.outcome());
        assertEquals(q.lineHash(), verdict.key());
        assertNull(verdict.callId());
    }

    @Test
    void quarantinesUnknownSpeakerOrStatusAndSchemaViolations() {
        String unknownSpeaker = """
                {"call_id": "c-spk", "borrower_id": "b-1", "lender_id": "l-1", "borrower_timezone": "Asia/Kolkata", "started_at": "2026-12-04T10:00:00+05:30", "turns": [{"index": 0, "speaker": "ROBOT", "text": "Hi"}], "tool_calls": []}
                """.trim();
        String unknownStatus = """
                {"call_id": "c-sts", "borrower_id": "b-1", "lender_id": "l-1", "borrower_timezone": "Asia/Kolkata", "started_at": "2026-12-04T10:00:00+05:30", "turns": [], "tool_calls": [{"after_turn": -1, "name": "lookup", "arguments": {}, "result": {}, "status": "PENDING"}]}
                """.trim();
        String nonObjectArgs = """
                {"call_id": "c-arg", "borrower_id": "b-1", "lender_id": "l-1", "borrower_timezone": "Asia/Kolkata", "started_at": "2026-12-04T10:00:00+05:30", "turns": [], "tool_calls": [{"after_turn": -1, "name": "lookup", "arguments": "raw-string", "result": {}, "status": "SUCCESS"}]}
                """.trim();
        String badTimestamp = """
                {"call_id": "c-ts", "borrower_id": "b-1", "lender_id": "l-1", "borrower_timezone": "Asia/Kolkata", "started_at": "2026-12-04T10:00:00", "turns": [], "tool_calls": []}
                """.trim();

        IngestionBatch batch = ingestor.ingestLines(
                List.of(unknownSpeaker, unknownStatus, nonObjectArgs, badTimestamp),
                POLICY_VERSION
        );

        assertTrue(batch.acceptedCalls().isEmpty());
        assertEquals(4, batch.quarantined().size());
        assertEquals(4, batch.quarantinedVerdicts().size());
        assertTrue(batch.quarantinedVerdicts().stream().allMatch(v -> v.outcome() == VerdictOutcome.REVIEW));

        Map<String, QuarantineReason> reasonsByCallId = batch.quarantined().stream()
                .collect(Collectors.toMap(QuarantinedRecord::callId, QuarantinedRecord::reason));
        assertEquals(QuarantineReason.UNKNOWN_ENUM_VALUE, reasonsByCallId.get("c-spk"));
        assertEquals(QuarantineReason.UNKNOWN_ENUM_VALUE, reasonsByCallId.get("c-sts"));
        assertEquals(QuarantineReason.SCHEMA_VIOLATION, reasonsByCallId.get("c-arg"));
        assertEquals(QuarantineReason.INVALID_TIMESTAMP, reasonsByCallId.get("c-ts"));
    }

    @Test
    void deduplicatesIdempotentReplaysUsingCanonicalSortedKeyHash() {
        String lineA = """
                {"call_id": "c-dup", "borrower_id": "b-1", "lender_id": "l-1", "borrower_timezone": "Asia/Kolkata", "started_at": "2026-12-04T10:00:00+05:30", "turns": [{"index": 0, "speaker": "AGENT", "text": "Hi"}], "tool_calls": [{"after_turn": 0, "name": "t1", "arguments": {"z": 1, "a": {"y": 2, "x": 3}}, "result": {"ok": true}, "status": "SUCCESS"}]}
                """.trim();
        // Same semantic payload with reordered keys at top level and nested inside arguments
        String lineB = """
                {"tool_calls": [{"status": "SUCCESS", "result": {"ok": true}, "arguments": {"a": {"x": 3, "y": 2}, "z": 1}, "name": "t1", "after_turn": 0}], "turns": [{"text": "Hi", "speaker": "AGENT", "index": 0}], "started_at": "2026-12-04T10:00:00+05:30", "borrower_timezone": "Asia/Kolkata", "lender_id": "l-1", "borrower_id": "b-1", "call_id": "c-dup"}
                """.trim();

        IngestionBatch batch = ingestor.ingestLines(List.of(lineA, lineB), POLICY_VERSION);

        assertEquals(1, batch.acceptedCalls().size());
        assertEquals(1, batch.duplicateCount());
        assertTrue(batch.quarantined().isEmpty());
        assertTrue(batch.quarantinedVerdicts().isEmpty());
    }

    @Test
    void conflictingHashesQuarantineAllVersionsAndRecordBorrowerConflict() {
        String v1 = validCallJson(
                "c-conflict", "bor-9", "len-1", "Asia/Kolkata",
                "2026-12-04T11:00:00+05:30", null
        );
        String v2 = validCallJson(
                "c-conflict", "bor-9", "len-1", "Asia/Kolkata",
                "2026-12-04T09:30:00+05:30", null
        );
        String laterCall = validCallJson(
                "c-later", "bor-9", "len-1", "Asia/Kolkata",
                "2026-12-04T12:00:00+05:30", null
        );

        IngestionBatch forward = ingestor.ingestLines(List.of(v1, v2, laterCall), POLICY_VERSION);
        IngestionBatch reversed = ingestor.ingestLines(List.of(laterCall, v2, v1), POLICY_VERSION);

        for (IngestionBatch batch : List.of(forward, reversed)) {
            assertEquals(1, batch.acceptedCalls().size());
            assertEquals("c-later", batch.acceptedCalls().getFirst().call().callId());

            assertEquals(2, batch.quarantined().size());
            assertTrue(batch.quarantined().stream()
                    .allMatch(q -> q.reason() == QuarantineReason.CONFLICTING_CONTENT_HASH
                            && "c-conflict".equals(q.callId())));

            assertEquals(1, batch.quarantinedVerdicts().size());
            CallVerdict conflictVerdict = batch.quarantinedVerdicts().getFirst();
            assertEquals("c-conflict", conflictVerdict.key());
            assertEquals(VerdictOutcome.REVIEW, conflictVerdict.outcome());

            BorrowerConflict conflict = batch.conflictsByBorrower().get("bor-9");
            assertEquals(List.of("c-conflict"), conflict.conflictedCallIds());
            assertEquals(OffsetDateTime.parse("2026-12-04T09:30:00+05:30"), conflict.earliestStartedAt());
        }
    }

    @Test
    void mixedValidAndMalformedForSameCallIdQuarantinesBothOrderIndependently() {
        String valid = validCallJson(
                "c-mix", "bor-5", "len-1", "Asia/Kolkata",
                "2026-12-04T10:00:00+05:30", null
        );
        String malformedSameId = """
                {"call_id": "c-mix", "borrower_id": "bor-5", "lender_id": "len-1", "started_at": "2026-12-04T10:00:00+05:30", "turns": [{"index": 0, "speaker": "BOT", "text": "Hi"}], "tool_calls": []}
                """.trim();

        IngestionBatch forward = ingestor.ingestLines(List.of(valid, malformedSameId), POLICY_VERSION);
        IngestionBatch reversed = ingestor.ingestLines(List.of(malformedSameId, valid), POLICY_VERSION);

        for (IngestionBatch batch : List.of(forward, reversed)) {
            assertTrue(batch.acceptedCalls().isEmpty());
            assertEquals(2, batch.quarantined().size());
            assertEquals(1, batch.quarantinedVerdicts().size());
            assertEquals("c-mix", batch.quarantinedVerdicts().getFirst().key());
            assertEquals(VerdictOutcome.REVIEW, batch.quarantinedVerdicts().getFirst().outcome());
            assertTrue(batch.conflictsByBorrower().containsKey("bor-5"));
        }
    }

    @Test
    void shuffledInputOrderProducesIdenticalResults() {
        String c1 = validCallJson("c-1", "b-1", "l-1", "Asia/Kolkata", "2026-12-04T09:00:00+05:30", null);
        String c1Dup = validCallJson("c-1", "b-1", "l-1", "Asia/Kolkata", "2026-12-04T09:00:00+05:30", null);
        String c2 = validCallJson("c-2", "b-2", "l-1", "Asia/Kolkata", "2026-12-04T10:00:00+05:30", null);
        String conflictV1 = validCallJson("c-3", "b-3", "l-1", "Asia/Kolkata", "2026-12-04T10:30:00+05:30", null);
        String conflictV2 = validCallJson("c-3", "b-3", "l-2", "Asia/Kolkata", "2026-12-04T10:35:00+05:30", null);
        String badJson = "{not-json";
        String unknownEnum = """
                {"call_id": "c-bad-enum", "borrower_id": "b-4", "lender_id": "l-1", "borrower_timezone": "Asia/Kolkata", "started_at": "2026-12-04T10:00:00+05:30", "turns": [{"index": 0, "speaker": "UNKNOWN", "text": "Hi"}], "tool_calls": []}
                """.trim();

        List<String> baselineLines = List.of(c1, c1Dup, c2, conflictV1, conflictV2, badJson, unknownEnum);
        IngestionBatch baseline = ingestor.ingestLines(baselineLines, POLICY_VERSION);

        for (long seed : List.of(1L, 42L, 999L, 20261204L)) {
            List<String> shuffled = new ArrayList<>(baselineLines);
            Collections.shuffle(shuffled, new Random(seed));
            IngestionBatch actual = ingestor.ingestLines(shuffled, POLICY_VERSION);

            assertEquals(baseline.acceptedCalls(), actual.acceptedCalls());
            assertEquals(baseline.duplicateCount(), actual.duplicateCount());
            assertEquals(baseline.quarantinedVerdicts(), actual.quarantinedVerdicts());
            assertEquals(baseline.conflictsByBorrower(), actual.conflictsByBorrower());
            assertEquals(
                    stripLineNumbers(baseline.quarantined()),
                    stripLineNumbers(actual.quarantined())
            );
        }
    }

    @Test
    void twoDifferentMalformedLinesWithSameCallIdProduceIdenticalVerdictInEitherOrder() {
        String malA = """
                {"call_id": "c-mal-same", "borrower_id": "b-1", "lender_id": "l-1", "started_at": "2026-12-04T10:00:00+05:30", "turns": [{"index": 0, "speaker": "ROBOT", "text": "Hi"}], "tool_calls": []}
                """.trim();
        String malB = """
                {"call_id": "c-mal-same", "borrower_id": "b-1", "lender_id": "l-1", "started_at": "2026-12-04T10:00:00+05:30", "turns": [], "tool_calls": [{"after_turn": -1, "name": "lookup", "arguments": {}, "result": {}, "status": "PENDING"}]}
                """.trim();

        IngestionBatch forward = ingestor.ingestLines(List.of(malA, malB), POLICY_VERSION);
        IngestionBatch reversed = ingestor.ingestLines(List.of(malB, malA), POLICY_VERSION);

        assertEquals(forward.quarantinedVerdicts(), reversed.quarantinedVerdicts());
        assertEquals(1, forward.quarantinedVerdicts().size());
        assertEquals("c-mal-same", forward.quarantinedVerdicts().getFirst().key());
        assertEquals(VerdictOutcome.REVIEW, forward.quarantinedVerdicts().getFirst().outcome());
    }

    @Test
    void duplicateJsonKeysAreQuarantined() {
        String dupTopLevel = """
                {"call_id": "c-dup-1", "call_id": "c-dup-2", "borrower_id": "b-1", "lender_id": "l-1", "started_at": "2026-12-04T10:00:00+05:30", "turns": [], "tool_calls": []}
                """.trim();
        String dupNested = """
                {"call_id": "c-dup-nested", "borrower_id": "b-1", "lender_id": "l-1", "started_at": "2026-12-04T10:00:00+05:30", "turns": [], "tool_calls": [{"after_turn": -1, "name": "lookup", "arguments": {"x": 1, "x": 2}, "result": {}, "status": "SUCCESS"}]}
                """.trim();

        IngestionBatch batch = ingestor.ingestLines(List.of(dupTopLevel, dupNested), POLICY_VERSION);

        assertTrue(batch.acceptedCalls().isEmpty());
        assertEquals(2, batch.quarantined().size());
        assertEquals(2, batch.quarantinedVerdicts().size());
        assertTrue(batch.quarantinedVerdicts().stream().allMatch(v -> v.outcome() == VerdictOutcome.REVIEW));
    }

    @Test
    void quarantinedLineWithReadableBorrowerIdRecordsBorrowerConflict() {
        String badEnumWithTimestamp = """
                {"call_id": "c-q1", "borrower_id": "bor-q1", "lender_id": "l-1", "started_at": "2026-12-04T10:00:00+05:30", "turns": [{"index": 0, "speaker": "ROBOT", "text": "Hi"}], "tool_calls": []}
                """.trim();
        String badTimestampWithBorrower = """
                {"call_id": "c-q2", "borrower_id": "bor-q2", "lender_id": "l-1", "started_at": "not-a-timestamp", "turns": [], "tool_calls": []}
                """.trim();

        IngestionBatch batch = ingestor.ingestLines(
                List.of(badEnumWithTimestamp, badTimestampWithBorrower),
                POLICY_VERSION
        );

        assertTrue(batch.conflictsByBorrower().containsKey("bor-q1"));
        BorrowerConflict q1Conflict = batch.conflictsByBorrower().get("bor-q1");
        assertEquals(OffsetDateTime.parse("2026-12-04T10:00:00+05:30"), q1Conflict.earliestStartedAt());
        assertEquals(List.of("c-q1"), q1Conflict.conflictedCallIds());

        assertTrue(batch.conflictsByBorrower().containsKey("bor-q2"));
        BorrowerConflict q2Conflict = batch.conflictsByBorrower().get("bor-q2");
        assertNull(q2Conflict.earliestStartedAt());
        assertEquals(List.of("c-q2"), q2Conflict.conflictedCallIds());
    }

    @Test
    void earliestStartedAtIsOrderIndependentWhenInstantsTieAcrossDifferentOffsets() {
        String v1 = validCallJson(
                "c-tie", "bor-tie", "len-1", "Asia/Kolkata",
                "2026-12-04T10:00:00+05:30", null
        );
        String v2 = validCallJson(
                "c-tie", "bor-tie", "len-1", "Asia/Kolkata",
                "2026-12-04T04:30:00Z", null
        );

        IngestionBatch forward = ingestor.ingestLines(List.of(v1, v2), POLICY_VERSION);
        IngestionBatch reversed = ingestor.ingestLines(List.of(v2, v1), POLICY_VERSION);

        assertEquals(forward.conflictsByBorrower(), reversed.conflictsByBorrower());
    }

    private static List<String> stripLineNumbers(List<QuarantinedRecord> records) {
        return records.stream()
                .map(q -> q.verdictKey() + "|" + q.lineHash() + "|" + q.reason() + "|" + q.detail())
                .toList();
    }
}
