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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Orchestrates ingestion, borrower-partitioned chronological rule evaluation,
 * and deterministic output serialization ({@code verdicts.jsonl} and {@code summary.json}).
 */
public final class VoiceGuardEngine {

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
        Objects.requireNonNull(callsPath, "callsPath must not be null");
        Objects.requireNonNull(policyPath, "policyPath must not be null");
        Policy policy = policyLoader.load(policyPath);
        IngestionBatch batch = ingestor.ingest(callsPath, policy.version());
        return evaluateBatch(batch, policy);
    }

    public BatchEvaluationResult evaluateLines(List<String> lines, Policy policy) {
        Objects.requireNonNull(lines, "lines must not be null");
        Objects.requireNonNull(policy, "policy must not be null");
        IngestionBatch batch = ingestor.ingestLines(lines, policy.version());
        return evaluateBatch(batch, policy);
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

        Path summaryFile = outputDir.resolve("summary.json");
        String summaryJson = OUTPUT_MAPPER.writer(LF_PRETTY_PRINTER).writeValueAsString(result.summary()) + "\n";
        Files.writeString(summaryFile, summaryJson, StandardCharsets.UTF_8);
    }

    private BatchEvaluationResult evaluateBatch(IngestionBatch batch, Policy policy) {
        Map<String, List<IngestedCall>> byBorrower = new TreeMap<>();
        for (IngestedCall ic : batch.acceptedCalls()) {
            byBorrower.computeIfAbsent(ic.call().borrowerId(), ignored -> new ArrayList<>()).add(ic);
        }

        List<CallVerdict> verdicts = new ArrayList<>(batch.quarantinedVerdicts());

        for (Map.Entry<String, List<IngestedCall>> entry : byBorrower.entrySet()) {
            String borrowerId = entry.getKey();
            BorrowerConflict conflict = batch.conflictsByBorrower().get(borrowerId);
            Map<BorrowerLenderKey, BorrowerState> stateByLender = new LinkedHashMap<>();

            for (IngestedCall ic : entry.getValue()) {
                Call call = ic.call();
                BorrowerLenderKey key = new BorrowerLenderKey(call.borrowerId(), call.lenderId());
                BorrowerState state = stateByLender.computeIfAbsent(key, BorrowerState::empty);
                CallEvaluationResult evalResult = ruleEvaluator.evaluate(
                        call, ic.contentHash(), state, policy, conflict);
                verdicts.add(evalResult.verdict());
                stateByLender.put(key, evalResult.nextState());
            }
        }

        verdicts.sort(Comparator.comparing(CallVerdict::key));

        BatchSummary summary = buildSummary(batch, verdicts, policy.version());
        return new BatchEvaluationResult(verdicts, summary, batch);
    }

    private static BatchSummary buildSummary(
            IngestionBatch batch,
            List<CallVerdict> verdicts,
            String policyVersion) {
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
                List.copyOf(batch.conflictsByBorrower().keySet())
        );
    }
}
