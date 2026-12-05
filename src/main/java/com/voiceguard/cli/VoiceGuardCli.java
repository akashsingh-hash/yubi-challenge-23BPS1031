package com.voiceguard.cli;

import com.voiceguard.engine.BatchEvaluationResult;
import com.voiceguard.engine.BatchSummary;
import com.voiceguard.engine.VoiceGuardEngine;
import com.voiceguard.evaluation.HoldoutEvaluator;
import com.voiceguard.reporting.AuditHtmlReportWriter;

import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;

/**
 * Command-line entrypoint for VoiceGuard P0 auditing.
 */
public final class VoiceGuardCli {

    private static final Path DEFAULT_INPUT = Path.of("data/sample/calls.jsonl");
    private static final Path DEFAULT_POLICY = Path.of("policies/policy-v1.json");
    private static final Path DEFAULT_OUT = Path.of("output");
    private static final Path DEFAULT_HOLDOUT_INPUT = Path.of("data/holdout/calls.jsonl");
    private static final Path DEFAULT_HOLDOUT_LABELS = Path.of("data/holdout/labels.csv");

    private final VoiceGuardEngine engine;
    private final HoldoutEvaluator holdoutEvaluator;
    private final PrintStream out;
    private final PrintStream err;

    public VoiceGuardCli() {
        this(new VoiceGuardEngine(), System.out, System.err);
    }

    public VoiceGuardCli(VoiceGuardEngine engine, PrintStream out, PrintStream err) {
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        this.holdoutEvaluator = new HoldoutEvaluator();
        this.out = Objects.requireNonNull(out, "out must not be null");
        this.err = Objects.requireNonNull(err, "err must not be null");
    }

    public static void main(String[] args) {
        int exitCode = new VoiceGuardCli().run(args);
        System.exit(exitCode);
    }

    public int run(String[] args) {
        if (args.length > 0) {
            if ("verify".equals(args[0])) {
                return runVerify(Arrays.copyOfRange(args, 1, args.length));
            }
            if ("replay".equals(args[0])) {
                return runReplay(Arrays.copyOfRange(args, 1, args.length));
            }
            if ("evaluate".equals(args[0])) {
                return runEvaluate(Arrays.copyOfRange(args, 1, args.length));
            }
            if ("report".equals(args[0])) {
                return runReport(Arrays.copyOfRange(args, 1, args.length));
            }
        }

        Path inputPath = DEFAULT_INPUT;
        Path policyPath = DEFAULT_POLICY;
        Path outDir = DEFAULT_OUT;
        int threadCount = 1;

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
                case "--threads" -> {
                    if (i + 1 >= args.length) {
                        err.println("Missing value for --threads");
                        return 2;
                    }
                    try {
                        threadCount = Integer.parseInt(args[++i]);
                    } catch (NumberFormatException e) {
                        err.println("Invalid value for --threads: " + args[i]);
                        return 2;
                    }
                    if (threadCount < 1) {
                        err.println("--threads must be at least 1");
                        return 2;
                    }
                    if (threadCount > VoiceGuardEngine.MAX_THREAD_COUNT) {
                        err.println("--threads must not exceed " + VoiceGuardEngine.MAX_THREAD_COUNT);
                        return 2;
                    }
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
            BatchEvaluationResult result = engine.evaluate(inputPath, policyPath, threadCount);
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

    private int runVerify(String[] args) {
        Path outDir = DEFAULT_OUT;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("-h".equals(arg) || "--help".equals(arg)) {
                printUsage();
                return 0;
            }
            if ("--out".equals(arg)) {
                if (i + 1 >= args.length) {
                    err.println("Missing value for --out");
                    return 2;
                }
                outDir = Path.of(args[++i]);
            } else {
                err.println("Unknown verify argument: " + arg);
                printUsage();
                return 2;
            }
        }

        try {
            var verification = engine.verifyAudit(outDir);
            if (!verification.valid()) {
                err.println("Audit verification failed: " + verification.message());
                return 1;
            }
            out.println("Audit verification passed");
            out.println("  Records: " + verification.recordCount());
            out.println("  Head hash: " + verification.headHash());
            return 0;
        } catch (Exception e) {
            err.println("Audit verification failed: " + e.getMessage());
            return 1;
        }
    }

    private int runReplay(String[] args) {
        Path inputPath = DEFAULT_INPUT;
        Path policyAPath = null;
        Path policyBPath = null;
        Path outDir = DEFAULT_OUT;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("-h".equals(arg) || "--help".equals(arg)) {
                printUsage();
                return 0;
            }
            if ("--input".equals(arg) || "--policy-a".equals(arg)
                    || "--policy-b".equals(arg) || "--out".equals(arg)) {
                if (i + 1 >= args.length) {
                    err.println("Missing value for " + arg);
                    return 2;
                }
                Path value = Path.of(args[++i]);
                switch (arg) {
                    case "--input" -> inputPath = value;
                    case "--policy-a" -> policyAPath = value;
                    case "--policy-b" -> policyBPath = value;
                    case "--out" -> outDir = value;
                    default -> throw new IllegalStateException("Unhandled replay option: " + arg);
                }
            } else {
                err.println("Unknown replay argument: " + arg);
                printUsage();
                return 2;
            }
        }

        if (policyAPath == null) {
            err.println("Missing required option: --policy-a");
            return 2;
        }
        if (policyBPath == null) {
            err.println("Missing required option: --policy-b");
            return 2;
        }
        if (!Files.isRegularFile(inputPath)) {
            err.println("Input file not found: " + inputPath);
            return 1;
        }
        if (!Files.isRegularFile(policyAPath)) {
            err.println("Policy A file not found: " + policyAPath);
            return 1;
        }
        if (!Files.isRegularFile(policyBPath)) {
            err.println("Policy B file not found: " + policyBPath);
            return 1;
        }

        try {
            var diff = engine.replay(inputPath, policyAPath, policyBPath, outDir);
            out.println("VoiceGuard replay complete (" + diff.policyAVersion()
                    + " -> " + diff.policyBVersion() + ")");
            out.println("  Changed verdicts: " + diff.changedVerdicts().size());
            out.println("  Output written:   " + outDir.resolve("replay-diff.json").toAbsolutePath());
            return 0;
        } catch (Exception e) {
            err.println("Replay failed: " + e.getMessage());
            return 1;
        }
    }

    private int runEvaluate(String[] args) {
        Path inputPath = DEFAULT_HOLDOUT_INPUT;
        Path labelsPath = DEFAULT_HOLDOUT_LABELS;
        Path policyPath = DEFAULT_POLICY;
        Path outDir = DEFAULT_OUT;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("-h".equals(arg) || "--help".equals(arg)) {
                printUsage();
                return 0;
            }

            if ("--input".equals(arg) || "--labels".equals(arg)
                    || "--policy".equals(arg) || "--out".equals(arg)) {
                if (i + 1 >= args.length) {
                    err.println("Missing value for " + arg);
                    return 2;
                }
                Path value = Path.of(args[++i]);
                switch (arg) {
                    case "--input" -> inputPath = value;
                    case "--labels" -> labelsPath = value;
                    case "--policy" -> policyPath = value;
                    case "--out" -> outDir = value;
                    default -> throw new IllegalStateException("Unhandled evaluate option: " + arg);
                }
            } else {
                err.println("Unknown evaluate argument: " + arg);
                printUsage();
                return 2;
            }
        }

        if (!Files.isRegularFile(inputPath)) {
            err.println("Input file not found: " + inputPath);
            return 1;
        }
        if (!Files.isRegularFile(labelsPath)) {
            err.println("Labels file not found: " + labelsPath);
            return 1;
        }
        if (!Files.isRegularFile(policyPath)) {
            err.println("Policy file not found: " + policyPath);
            return 1;
        }

        try {
            BatchEvaluationResult batch = engine.evaluate(inputPath, policyPath);
            HoldoutEvaluator.EvaluationReport report = holdoutEvaluator.evaluate(batch, labelsPath);
            holdoutEvaluator.writeReport(report, outDir);
            if (!report.schemaErrors().isEmpty()) {
                err.println("Evaluation schema errors:");
                for (String schemaError : report.schemaErrors()) {
                    err.println("  " + schemaError);
                }
                err.println("  Report written: " + outDir.resolve(HoldoutEvaluator.REPORT_FILE_NAME)
                        .toAbsolutePath());
                return 2;
            }
            out.println("VoiceGuard evaluation complete (policy " + batch.summary().policyVersion() + ")");
            out.println("  Calls evaluated: " + report.callsEvaluated());
            out.println("  Non-PASS labels: " + report.labelRows());
            out.println("  Report written:  " + outDir.resolve(HoldoutEvaluator.REPORT_FILE_NAME).toAbsolutePath());
            return 0;
        } catch (Exception e) {
            err.println("Evaluation failed: " + e.getMessage());
            return 1;
        }
    }

    private int runReport(String[] args) {
        Path inputPath = DEFAULT_INPUT;
        Path outDir = DEFAULT_OUT;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("-h".equals(arg) || "--help".equals(arg)) {
                printUsage();
                return 0;
            }
            if ("--input".equals(arg) || "--out".equals(arg)) {
                if (i + 1 >= args.length) {
                    err.println("Missing value for " + arg);
                    return 2;
                }
                Path value = Path.of(args[++i]);
                if ("--input".equals(arg)) {
                    inputPath = value;
                } else {
                    outDir = value;
                }
            } else {
                err.println("Unknown report argument: " + arg);
                printUsage();
                return 2;
            }
        }

        try {
            Path reportPath = new AuditHtmlReportWriter().write(inputPath, outDir);
            out.println("VoiceGuard report written: " + reportPath.toAbsolutePath());
            return 0;
        } catch (Exception e) {
            err.println("Report generation failed: " + e.getMessage());
            return 1;
        }
    }

    private void printUsage() {
        out.println("Usage:");
        out.println("  voiceguard [--input <calls.jsonl>] [--policy <policy.json>] [--out <dir>]"
                + " [--threads <n>]");
        out.println("  voiceguard verify [--out <dir>]");
        out.println("  voiceguard replay [--input <calls.jsonl>] --policy-a <policy.json>"
                + " --policy-b <policy.json> [--out <dir>]");
        out.println("  voiceguard evaluate [--input <calls.jsonl>] [--labels <labels.csv>]"
                + " [--policy <policy.json>] [--out <dir>]");
        out.println("  voiceguard report [--input <calls.jsonl>] [--out <audit-output-dir>]");
    }
}
