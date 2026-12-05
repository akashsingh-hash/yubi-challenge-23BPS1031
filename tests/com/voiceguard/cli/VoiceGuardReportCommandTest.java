package com.voiceguard.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoiceGuardReportCommandTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    @Test
    void reportCommandWritesSelfContainedHtmlAndEscapesTranscriptAndFindingText() throws Exception {
        String transcript = "Buyer said <script>alert(\"x\")</script> & 'pay'";
        String explanation = "<img src=x onerror=alert(1)>";
        Path input = tempDir.resolve("calls.jsonl");
        Path output = tempDir.resolve("audit");
        Files.createDirectories(output);
        Files.writeString(input, MAPPER.writeValueAsString(Map.of(
                "call_id", "report-call",
                "turns", List.of(Map.of("index", 0, "speaker", "BORROWER", "text", transcript))
        )) + "\n", StandardCharsets.UTF_8);
        Files.writeString(output.resolve("verdicts.jsonl"), MAPPER.writeValueAsString(Map.of(
                "key", "report-call",
                "call_id", "report-call",
                "outcome", "REVIEW",
                "findings", List.of(Map.of(
                        "rule_id", "R9_LANGUAGE_SUPPORT",
                        "severity", "MEDIUM",
                        "explanation", explanation
                )),
                "review_reasons", List.of()
        )) + "\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        VoiceGuardCli cli = new VoiceGuardCli(
                new com.voiceguard.engine.VoiceGuardEngine(),
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8)
        );
        int exitCode = cli.run(new String[]{
                "report", "--input", input.toString(), "--out", output.toString()
        });

        assertEquals(0, exitCode, stderr.toString(StandardCharsets.UTF_8));
        Path report = output.resolve("report.html");
        assertTrue(Files.isRegularFile(report));
        String html = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(html.contains("&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt;"));
        assertTrue(html.contains("&amp; &#39;pay&#39;"));
        assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt;"));
        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("<img"));
        assertFalse(html.contains("https://"));
    }
}
