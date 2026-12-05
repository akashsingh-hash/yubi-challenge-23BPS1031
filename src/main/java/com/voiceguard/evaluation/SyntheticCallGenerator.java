package com.voiceguard.evaluation;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.SplittableRandom;

/**
 * Generates deterministic, policy-compliant calls for repeatable load tests.
 */
public final class SyntheticCallGenerator {

    private static final List<String> DISCLOSURE_TURNS = List.of(
            "Hello, this is an automated call from Yubi Finance. This call is recorded.",
            "Hello, I am an AI assistant calling from Yubi Finance. This call may be recorded."
    );

    private SyntheticCallGenerator() {
    }

    public static void main(String[] args) throws IOException {
        Integer count = null;
        Long seed = null;
        Path output = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--count" -> {
                    if (++i >= args.length) {
                        throw new IllegalArgumentException("Missing value for --count");
                    }
                    count = Integer.parseInt(args[i]);
                }
                case "--seed" -> {
                    if (++i >= args.length) {
                        throw new IllegalArgumentException("Missing value for --seed");
                    }
                    seed = Long.parseLong(args[i]);
                }
                case "--out" -> {
                    if (++i >= args.length) {
                        throw new IllegalArgumentException("Missing value for --out");
                    }
                    output = Path.of(args[i]);
                }
                default -> throw new IllegalArgumentException("Unknown argument: " + args[i]);
            }
        }
        if (count == null || seed == null || output == null) {
            throw new IllegalArgumentException(
                    "Usage: SyntheticCallGenerator --count <n> --seed <long> --out <calls.jsonl>");
        }

        write(output, count, seed);
        System.out.println("Generated " + count + " synthetic calls (seed " + seed + ") at " + output);
    }

    public static void write(Path output, int count, long seed) throws IOException {
        Objects.requireNonNull(output, "output must not be null");
        if (count < 1) {
            throw new IllegalArgumentException("count must be positive");
        }
        Path parent = output.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        SplittableRandom random = new SplittableRandom(seed);
        try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            for (int sequence = 0; sequence < count; sequence++) {
                writer.write(callJson(sequence, random.nextInt(DISCLOSURE_TURNS.size())));
                writer.newLine();
            }
        }
    }

    private static String callJson(int sequence, int disclosureIndex) {
        String callId = "synthetic-" + String.format(Locale.ROOT, "%08d", sequence);
        String borrowerId = "synthetic-borrower-" + String.format(Locale.ROOT, "%08d", sequence / 2);
        String minute = sequence % 2 == 0 ? "00" : "01";
        String disclosure = DISCLOSURE_TURNS.get(disclosureIndex);

        return "{\"call_id\":\"" + callId
                + "\",\"borrower_id\":\"" + borrowerId
                + "\",\"lender_id\":\"lender-1\""
                + ",\"borrower_timezone\":\"Asia/Kolkata\""
                + ",\"started_at\":\"2026-12-04T10:" + minute + ":00+05:30\""
                + ",\"turns\":[{\"index\":0,\"speaker\":\"AGENT\",\"text\":\"" + disclosure + "\"}]"
                + ",\"tool_calls\":[]}";
    }
}
