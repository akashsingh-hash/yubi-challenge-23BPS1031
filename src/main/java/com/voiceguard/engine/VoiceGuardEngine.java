package com.voiceguard.engine;

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.Finding;
import com.voiceguard.domain.Policy;
import com.voiceguard.domain.RuleId;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.ingest.BorrowerConflict;
import com.voiceguard.ingest.IngestedCall;
import com.voiceguard.ingest.IngestionBatch;
import com.voiceguard.ingest.JsonlCallIngestor;
import com.voiceguard.policy.PolicyLoader;
import com.voiceguard.rules.CallEvaluationResult;
import com.voiceguard.rules.CallRuleEvaluator;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Orchestrates ingestion, borrower-partitioned chronological rule evaluation,
 * and deterministic output serialization ({@code verdicts.jsonl} and {@code summary.json}).
 */
public final class VoiceGuardEngine {

    public static final int MAX_THREAD_COUNT = 64;

    private static final ObjectMapper OUTPUT_MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .build();

    private static final DefaultPrettyPrinter LF_PRETTY_PRINTER = new DefaultPrettyPrinter()
            .withObjectIndenter(new DefaultIndenter("  ", "\n"))
            .withArrayIndenter(new DefaultIndenter("  ", "\n"));

    private final JsonlCallIngestor ingestor;
    private final PolicyLoader policyLoader;
    private final CallRuleEvaluator ruleEvaluator;

    public VoiceGuardEngine() {
        this(new JsonlCallIngestor(), new PolicyLoader(), new CallRuleEvaluator());
    }

    public VoiceGuardEngine(
            JsonlCallIngestor ingestor,
            PolicyLoader policyLoader,
            CallRuleEvaluator ruleEvaluator) {
        this.ingestor = Objects.requireNonNull(ingestor, "ingestor must not be null");
        this.policyLoader = Objects.requireNonNull(policyLoader, "policyLoader must not be null");
        this.ruleEvaluator = Objects.requireNonNull(ruleEvaluator, "ruleEvaluator must not be null");
    }

    public BatchEvaluationResult evaluate(Path callsPath, Path policyPath) throws IOException {
        return evaluate(callsPath, policyPath, 1);
    }

    public BatchEvaluationResult evaluate(Path callsPath, Path policyPath, int threadCount) throws IOException {
        Objects.requireNonNull(callsPath, "callsPath must not be null");
        Objects.requireNonNull(policyPath, "policyPath must not be null");
        requirePositiveThreadCount(threadCount);
        Policy policy = policyLoader.load(policyPath);
        IngestionBatch batch = ingestor.ingest(callsPath, policy.version());
        return evaluateBatch(batch, policy, threadCount);
    }

    public BatchEvaluationResult evaluateLines(List<String> lines, Policy policy) {
        return evaluateLines(lines, policy, 1);
    }

    public BatchEvaluationResult evaluateLines(List<String> lines, Policy policy, int threadCount) {
        Objects.requireNonNull(lines, "lines must not be null");
        Objects.requireNonNull(policy, "policy must not be null");
        requirePositiveThreadCount(threadCount);
        IngestionBatch batch = ingestor.ingestLines(lines, policy.version());
        return evaluateBatch(batch, policy, threadCount);
    }

    public void writeOutputs(BatchEvaluationResult result, Path outputDir) throws IOException {
        Objects.requireNonNull(result, "result must not be null");
        Objects.requireNonNull(outputDir, "outputDir must not be null");
        Files.createDirectories(outputDir);

        Path verdictsFile = outputDir.resolve("verdicts.jsonl");
        try (BufferedWriter writer = Files.newBufferedWriter(verdictsFile, StandardCharsets.UTF_8)) {
            for (CallVerdict verdict : result.verdicts()) {
                writer.write(OUTPUT_MAPPER.writeValueAsString(verdict));
                writer.write('\n');
            }
        }

        AuditLog.write(result.auditRecords(), outputDir.resolve("audit.jsonl"));

        Path summaryFile = outputDir.resolve("summary.json");
        String summaryJson = OUTPUT_MAPPER.writer(LF_PRETTY_PRINTER).writeValueAsString(result.summary()) + "\n";
        Files.writeString(summaryFile, summaryJson, StandardCharsets.UTF_8);
    }

    public AuditVerification verifyAudit(Path outputDir) throws IOException {
        Objects.requireNonNull(outputDir, "outputDir must not be null");
        return AuditLog.verify(outputDir.resolve("audit.jsonl"), outputDir.resolve("summary.json"));
    }

    public ReplayDiff replay(
            Path callsPath,
            Path policyAPath,
            Path policyBPath,
            Path outputDir) throws IOException {
        Objects.requireNonNull(callsPath, "callsPath must not be null");
        Objects.requireNonNull(policyAPath, "policyAPath must not be null");
        Objects.requireNonNull(policyBPath, "policyBPath must not be null");
        Objects.requireNonNull(outputDir, "outputDir must not be null");

        BatchEvaluationResult policyAResult = evaluate(callsPath, policyAPath);
        BatchEvaluationResult policyBResult = evaluate(callsPath, policyBPath);
        ReplayDiff diff = createReplayDiff(policyAResult, policyBResult);
        Files.createDirectories(outputDir);
        String json = OUTPUT_MAPPER.writer(LF_PRETTY_PRINTER).writeValueAsString(diff) + "\n";
        Files.writeString(outputDir.resolve("replay-diff.json"), json, StandardCharsets.UTF_8);
        return diff;
    }

    private BatchEvaluationResult evaluateBatch(IngestionBatch batch, Policy policy, int threadCount) {
        Map<String, List<IngestedCall>> byBorrower = new TreeMap<>();
        for (IngestedCall ic : batch.acceptedCalls()) {
            byBorrower.computeIfAbsent(ic.call().borrowerId(), ignored -> new ArrayList<>()).add(ic);
        }

        List<CallVerdict> verdicts = new ArrayList<>(batch.quarantinedVerdicts());
        if (threadCount == 1 || byBorrower.size() < 2) {
            for (Map.Entry<String, List<IngestedCall>> entry : byBorrower.entrySet()) {
                evaluateBorrower(
                        entry.getValue(),
                        batch.conflictsByBorrower().get(entry.getKey()),
                        policy,
                        verdicts
                );
            }
        } else {
            evaluateBorrowersInParallel(byBorrower, batch.conflictsByBorrower(), policy, threadCount, verdicts);
        }

        verdicts.sort(Comparator.comparing(CallVerdict::key));

        List<AuditRecord> auditRecords = AuditLog.createRecords(verdicts);
        String auditHeadHash = auditRecords.isEmpty()
                ? AuditLog.genesisHash()
                : auditRecords.getLast().recordHash();
        BatchSummary summary = buildSummary(
                batch, verdicts, policy.version(), auditHeadHash, auditRecords.size());
        return new BatchEvaluationResult(verdicts, summary, batch, auditRecords);
    }

    private void evaluateBorrowersInParallel(
            Map<String, List<IngestedCall>> byBorrower,
            Map<String, BorrowerConflict> conflictsByBorrower,
            Policy policy,
            int requestedThreadCount,
            List<CallVerdict> verdicts) {
        List<String> borrowerIds = List.copyOf(byBorrower.keySet());
        int workerCount = Math.min(requestedThreadCount, borrowerIds.size());
        ExecutorService executor = Executors.newFixedThreadPool(workerCount);
        List<Future<List<CallVerdict>>> futures = new ArrayList<>(workerCount);
        try {
            for (int workerIndex = 0; workerIndex < workerCount; workerIndex++) {
                int assignedWorker = workerIndex;
                futures.add(executor.submit(() -> {
                    List<CallVerdict> workerVerdicts = new ArrayList<>();
                    for (int borrowerIndex = assignedWorker;
                         borrowerIndex < borrowerIds.size();
                         borrowerIndex += workerCount) {
                        String borrowerId = borrowerIds.get(borrowerIndex);
                        evaluateBorrower(
                                byBorrower.get(borrowerId),
                                conflictsByBorrower.get(borrowerId),
                                policy,
                                workerVerdicts
                        );
                    }
                    return workerVerdicts;
                }));
            }
            for (Future<List<CallVerdict>> future : futures) {
                verdicts.addAll(future.get());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Parallel borrower evaluation was interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Parallel borrower evaluation failed", cause);
        } finally {
            executor.shutdownNow();
        }
    }

    private void evaluateBorrower(
            List<IngestedCall> calls,
            BorrowerConflict conflict,
            Policy policy,
            List<CallVerdict> verdicts) {
        Map<BorrowerLenderKey, BorrowerState> stateByLender = new LinkedHashMap<>();
        for (IngestedCall ingestedCall : calls) {
            Call call = ingestedCall.call();
            BorrowerLenderKey key = new BorrowerLenderKey(call.borrowerId(), call.lenderId());
            BorrowerState state = stateByLender.computeIfAbsent(key, BorrowerState::empty);
            CallEvaluationResult evalResult = ruleEvaluator.evaluate(
                    call, ingestedCall.contentHash(), state, policy, conflict);
            verdicts.add(evalResult.verdict());
            stateByLender.put(key, evalResult.nextState());
        }
    }

    private static void requirePositiveThreadCount(int threadCount) {
        if (threadCount < 1 || threadCount > MAX_THREAD_COUNT) {
            throw new IllegalArgumentException(
                    "threadCount must be between 1 and " + MAX_THREAD_COUNT);
        }
    }

    private static BatchSummary buildSummary(
            IngestionBatch batch,
            List<CallVerdict> verdicts,
            String policyVersion,
            String auditHeadHash,
            int auditRecordCount) {
        Map<VerdictOutcome, Integer> outcomeCounts = new EnumMap<>(VerdictOutcome.class);
        for (VerdictOutcome outcome : VerdictOutcome.values()) {
            outcomeCounts.put(outcome, 0);
        }

        Map<RuleId, Integer> ruleCounts = new EnumMap<>(RuleId.class);
        for (RuleId ruleId : RuleId.values()) {
            ruleCounts.put(ruleId, 0);
        }

        for (CallVerdict verdict : verdicts) {
            outcomeCounts.merge(verdict.outcome(), 1, Integer::sum);
            for (Finding finding : verdict.findings()) {
                ruleCounts.merge(finding.ruleId(), 1, Integer::sum);
            }
        }

        Map<String, Integer> orderedVerdictCounts = new LinkedHashMap<>();
        orderedVerdictCounts.put(VerdictOutcome.PASS.name(), outcomeCounts.get(VerdictOutcome.PASS));
        orderedVerdictCounts.put(VerdictOutcome.REVIEW.name(), outcomeCounts.get(VerdictOutcome.REVIEW));
        orderedVerdictCounts.put(VerdictOutcome.FAIL.name(), outcomeCounts.get(VerdictOutcome.FAIL));

        Map<String, Integer> orderedRuleCounts = new LinkedHashMap<>();
        for (RuleId ruleId : RuleId.values()) {
            orderedRuleCounts.put(ruleId.name(), ruleCounts.get(ruleId));
        }

        return new BatchSummary(
                policyVersion,
                batch.acceptedCalls().size(),
                batch.duplicateCount(),
                batch.quarantined().size(),
                verdicts.size(),
                orderedVerdictCounts,
                orderedRuleCounts,
                List.copyOf(batch.conflictsByBorrower().keySet()),
                auditHeadHash,
                auditRecordCount
        );
    }

    private static ReplayDiff createReplayDiff(
            BatchEvaluationResult policyAResult,
            BatchEvaluationResult policyBResult) {
        Map<String, CallVerdict> policyAByKey = new TreeMap<>();
        for (CallVerdict verdict : policyAResult.verdicts()) {
            policyAByKey.put(verdict.key(), verdict);
        }
        Map<String, CallVerdict> policyBByKey = new TreeMap<>();
        for (CallVerdict verdict : policyBResult.verdicts()) {
            policyBByKey.put(verdict.key(), verdict);
        }

        TreeSet<String> keys = new TreeSet<>(policyAByKey.keySet());
        keys.addAll(policyBByKey.keySet());
        List<ReplayDiff.ChangedVerdict> changes = new ArrayList<>();
        for (String key : keys) {
            CallVerdict policyA = policyAByKey.get(key);
            CallVerdict policyB = policyBByKey.get(key);
            if (policyA == null || policyB == null) {
                throw new IllegalStateException("Same input produced different verdict keys across policies");
            }
            ReplayDiff.VerdictSnapshot snapshotA = replaySnapshot(policyA);
            ReplayDiff.VerdictSnapshot snapshotB = replaySnapshot(policyB);
            if (!snapshotA.equals(snapshotB)) {
                changes.add(new ReplayDiff.ChangedVerdict(
                        key, policyA.callId(), snapshotA, snapshotB));
            }
        }
        return new ReplayDiff(
                policyAResult.summary().policyVersion(),
                policyBResult.summary().policyVersion(),
                changes
        );
    }

    private static ReplayDiff.VerdictSnapshot replaySnapshot(CallVerdict verdict) {
        List<ReplayDiff.FindingSnapshot> findings = verdict.findings().stream()
                .map(finding -> new ReplayDiff.FindingSnapshot(
                        finding.ruleId(),
                        finding.severity(),
                        finding.evidenceTurnIndexes(),
                        finding.evidenceToolCallIndexes(),
                        finding.evidenceCallFields(),
                        finding.explanation()
                ))
                .toList();
        return new ReplayDiff.VerdictSnapshot(verdict.outcome(), findings);
    }
}
