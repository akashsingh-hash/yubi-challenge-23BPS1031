package com.voiceguard.cli;

import com.voiceguard.engine.BatchEvaluationResult;
import com.voiceguard.engine.BatchSummary;
import com.voiceguard.engine.VoiceGuardEngine;

import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Command-line entrypoint for VoiceGuard P0 auditing.
 */
public final class VoiceGuardCli {

    private static final Path DEFAULT_INPUT = Path.of("data/sample/calls.jsonl");
    private static final Path DEFAULT_POLICY = Path.of("policies/policy-v1.json");
    private static final Path DEFAULT_OUT = Path.of("output");

    private final VoiceGuardEngine engine;
    private final PrintStream out;
    private final PrintStream err;

    public VoiceGuardCli() {
        this(new VoiceGuardEngine(), System.out, System.err);
    }

    public VoiceGuardCli(VoiceGuardEngine engine, PrintStream out, PrintStream err) {
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        this.out = Objects.requireNonNull(out, "out must not be null");
        this.err = Objects.requireNonNull(err, "err must not be null");
    }

    public static void main(String[] args) {
        int exitCode = new VoiceGuardCli().run(args);
        System.exit(exitCode);
    }

    public int run(String[] args) {
        Path inputPath = DEFAULT_INPUT;
        Path policyPath = DEFAULT_POLICY;
        Path outDir = DEFAULT_OUT;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "-h", "--help" -> {
                    printUsage();
                    return 0;
                }
                case "--input" -> {
                    if (i + 1 >= args.length) {
                        err.println("Missing value for --input");
                        return 2;
                    }
                    inputPath = Path.of(args[++i]);
                }
                case "--policy" -> {
                    if (i + 1 >= args.length) {
                        err.println("Missing value for --policy");
                        return 2;
                    }
                    policyPath = Path.of(args[++i]);
                }
                case "--out" -> {
                    if (i + 1 >= args.length) {
                        err.println("Missing value for --out");
                        return 2;
                    }
                    outDir = Path.of(args[++i]);
                }
                default -> {
                    err.println("Unknown argument: " + arg);
                    printUsage();
                    return 2;
                }
            }
        }

        if (!Files.isRegularFile(inputPath)) {
            err.println("Input file not found: " + inputPath);
            return 1;
        }
        if (!Files.isRegularFile(policyPath)) {
            err.println("Policy file not found: " + policyPath);
            return 1;
        }

        try {
            BatchEvaluationResult result = engine.evaluate(inputPath, policyPath);
            engine.writeOutputs(result, outDir);
            BatchSummary s = result.summary();
            out.println("VoiceGuard audit complete (policy " + s.policyVersion() + ")");
            out.println("  Accepted calls:   " + s.totalAcceptedCalls());
            out.println("  Duplicates:       " + s.duplicateCount());
            out.println("  Quarantined rows: " + s.quarantinedCount());
            out.println("  Total verdicts:   " + s.totalVerdicts() + " " + s.verdictCounts());
            out.println("  Output written:   " + outDir.toAbsolutePath());
            return 0;
        } catch (Exception e) {
            err.println("VoiceGuard failed: " + e.getMessage());
            return 1;
        }
    }

    private void printUsage() {
        out.println("Usage: voiceguard [--input <calls.jsonl>] [--policy <policy.json>] [--out <dir>]");
    }
}
