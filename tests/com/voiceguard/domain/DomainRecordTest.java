package com.voiceguard.domain;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DomainRecordTest {

    @Test
    void recordsDefensivelyCopyListsAndNestedMaps() {
        List<Turn> turns = new ArrayList<>();
        turns.add(new Turn(0, Speaker.AGENT, "Hello"));

        Map<String, Object> nestedMap = new HashMap<>();
        nestedMap.put("amount", 1500);
        nestedMap.put("nullableField", null);

        List<Object> nestedList = new ArrayList<>();
        nestedList.add("item-1");

        Map<String, Object> args = new HashMap<>();
        args.put("nested", nestedMap);
        args.put("items", nestedList);

        Map<String, Object> result = new HashMap<>();
        result.put("verified", true);

        List<ToolCall> toolCalls = new ArrayList<>();
        toolCalls.add(new ToolCall(0, "verify_identity", args, result, ToolStatus.SUCCESS));

        Call call = new Call(
                "c-1",
                "b-1",
                "l-1",
                "Asia/Kolkata",
                OffsetDateTime.parse("2026-12-04T10:00:00+05:30"),
                null,
                turns,
                toolCalls
        );

        // Mutate caller-owned collections after construction
        turns.add(new Turn(1, Speaker.BORROWER, "Hi"));
        toolCalls.clear();
        nestedMap.put("amount", 9999);
        nestedList.add("item-2");
        args.put("injected", "bad");
        result.put("verified", false);

        assertEquals(1, call.turns().size());
        assertEquals(1, call.toolCalls().size());
        ToolCall storedTool = call.toolCalls().getFirst();
        assertEquals(1500, ((Map<?, ?>) storedTool.arguments().get("nested")).get("amount"));
        assertTrue(((Map<?, ?>) storedTool.arguments().get("nested")).containsKey("nullableField"));
        assertEquals(List.of("item-1"), storedTool.arguments().get("items"));
        assertFalse(storedTool.arguments().containsKey("injected"));
        assertEquals(true, storedTool.result().get("verified"));

        // Returned collections must be unmodifiable
        assertThrows(UnsupportedOperationException.class, () -> call.turns().add(new Turn(1, Speaker.BORROWER, "x")));
        assertThrows(UnsupportedOperationException.class, () -> storedTool.arguments().put("x", 1));
    }

    @Test
    void policyAndBorrowerStateDefensivelyCopyLists() {
        List<String> idTools = new ArrayList<>(List.of("verify_identity"));
        List<String> optOutTools = new ArrayList<>(List.of("record_opt_out"));
        List<String> cbTools = new ArrayList<>(List.of("schedule_callback"));
        List<String> lenderAliases = new ArrayList<>(List.of("Yubi Finance"));
        Map<String, List<String>> lenderNames = new HashMap<>();
        lenderNames.put("lender-1", lenderAliases);
        List<String> debtPhrases = new ArrayList<>(List.of("overdue"));
        Policy policy = new Policy(
                "v1",
                LocalTime.of(8, 0),
                LocalTime.of(19, 0),
                2,
                idTools,
                optOutTools,
                cbTools,
                true,
                true,
                true,
                lenderNames,
                debtPhrases,
                List.of("pay now"),
                List.of("automated"),
                List.of("recorded"),
                List.of("stop calling"),
                List.of("don't stop calling"),
                List.of("call later")
        );
        idTools.add("hacked");
        lenderAliases.add("Fake Lender");
        lenderNames.put("lender-2", List.of("Evil"));
        debtPhrases.add("injected");
        assertEquals(List.of("verify_identity"), policy.identityVerificationTools());
        assertEquals(List.of("Yubi Finance"), policy.lenderNames().get("lender-1"));
        assertFalse(policy.lenderNames().containsKey("lender-2"));
        assertEquals(List.of("overdue"), policy.debtDetailPhrases());

        List<ConsentWindow> windows = new ArrayList<>();
        windows.add(new ConsentWindow(
                OffsetDateTime.parse("2026-12-04T19:30:00+05:30"),
                OffsetDateTime.parse("2026-12-04T20:00:00+05:30"),
                "c-0"
        ));
        BorrowerState state = new BorrowerState(
                new BorrowerLenderKey("b-1", "l-1"),
                false,
                null,
                null,
                null,
                windows
        );
        windows.clear();
        assertEquals(1, state.callbackAuthorisations().size());
    }

    @Test
    void verdictPrecedenceIsFailOverReviewOverPass() {
        assertEquals(VerdictOutcome.FAIL, VerdictOutcome.PASS.merge(VerdictOutcome.FAIL));
        assertEquals(VerdictOutcome.FAIL, VerdictOutcome.REVIEW.merge(VerdictOutcome.FAIL));
        assertEquals(VerdictOutcome.FAIL, VerdictOutcome.FAIL.merge(VerdictOutcome.REVIEW));
        assertEquals(VerdictOutcome.REVIEW, VerdictOutcome.PASS.merge(VerdictOutcome.REVIEW));
        assertEquals(VerdictOutcome.REVIEW, VerdictOutcome.REVIEW.merge(VerdictOutcome.PASS));
        assertEquals(VerdictOutcome.PASS, VerdictOutcome.PASS.merge(VerdictOutcome.PASS));
    }

    @Test
    void failVerdictRequiresAtLeastOneEvidenceItem() {
        Finding noEvidence = new Finding(
                RuleId.R1_CONTACT_HOURS,
                "v1",
                Severity.HIGH,
                List.of(),
                List.of(),
                List.of(),
                "No evidence attached"
        );
        assertFalse(noEvidence.hasEvidence());

        assertThrows(IllegalArgumentException.class, () -> new CallVerdict(
                "c-1",
                "c-1",
                "b-1",
                "l-1",
                "v1",
                VerdictOutcome.FAIL,
                List.of(noEvidence),
                "hash",
                List.of()
        ));

        Finding fieldEvidence = new Finding(
                RuleId.R1_CONTACT_HOURS,
                "v1",
                Severity.HIGH,
                List.of(),
                List.of(),
                List.of("started_at"),
                "Call outside allowed hours"
        );
        assertTrue(fieldEvidence.hasEvidence());

        CallVerdict validFail = new CallVerdict(
                "c-1",
                "c-1",
                "b-1",
                "l-1",
                "v1",
                VerdictOutcome.FAIL,
                List.of(fieldEvidence),
                "hash",
                List.of()
        );
        assertEquals(VerdictOutcome.FAIL, validFail.outcome());
    }

    @Test
    void callRejectsEndedAtBeforeStartedAt() {
        OffsetDateTime start = OffsetDateTime.parse("2026-12-04T10:00:00+05:30");
        OffsetDateTime end = OffsetDateTime.parse("2026-12-04T09:59:00+05:30");
        assertThrows(IllegalArgumentException.class, () -> new Call(
                "c-1", "b-1", "l-1", "Asia/Kolkata", start, end, List.of(), List.of()
        ));
    }
}
