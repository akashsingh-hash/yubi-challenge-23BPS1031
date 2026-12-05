package com.voiceguard.reporting;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Renders audit verdicts and their source transcripts into a self-contained HTML file.
 */
public final class AuditHtmlReportWriter {

    public static final String REPORT_FILE_NAME = "report.html";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public Path write(Path inputPath, Path auditDirectory) throws IOException {
        Objects.requireNonNull(inputPath, "inputPath must not be null");
        Objects.requireNonNull(auditDirectory, "auditDirectory must not be null");

        Path verdictsPath = auditDirectory.resolve("verdicts.jsonl");
        if (!Files.isRegularFile(verdictsPath)) {
            throw new IOException("Audit verdicts not found: " + verdictsPath);
        }
        Map<String, List<TranscriptTurn>> transcripts = readTranscripts(inputPath);
        Files.createDirectories(auditDirectory);
        Path reportPath = auditDirectory.resolve(REPORT_FILE_NAME);

        try (BufferedWriter writer = Files.newBufferedWriter(reportPath, StandardCharsets.UTF_8)) {
            writeHeader(writer);
            int recordCount = 0;
            Map<String, Integer> counts = new HashMap<>();
            try (var lines = Files.lines(verdictsPath, StandardCharsets.UTF_8)) {
                var iterator = lines.iterator();
                while (iterator.hasNext()) {
                    String line = iterator.next();
                    if (line.isBlank()) {
                        continue;
                    }
                    JsonNode verdict = parseVerdict(line, recordCount + 1);
                    writeVerdict(writer, verdict, transcripts);
                    counts.merge(verdict.path("outcome").asText("UNKNOWN"), 1, Integer::sum);
                    recordCount++;
                }
            }
            writeSummary(writer, recordCount, counts);
            writeFooter(writer);
        }
        return reportPath;
    }

    private static Map<String, List<TranscriptTurn>> readTranscripts(Path inputPath) throws IOException {
        if (!Files.isRegularFile(inputPath)) {
            throw new IOException("Input calls not found: " + inputPath);
        }
        Map<String, List<TranscriptTurn>> transcripts = new HashMap<>();
        for (String line : Files.readAllLines(inputPath, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode call;
            try {
                call = MAPPER.readTree(line);
            } catch (JsonProcessingException e) {
                continue;
            }
            if (call == null || !call.isObject()) {
                continue;
            }
            String callId = call.path("call_id").asText("");
            JsonNode turns = call.path("turns");
            if (callId.isBlank() || !turns.isArray()) {
                continue;
            }
            List<TranscriptTurn> transcript = new ArrayList<>();
            for (JsonNode turn : turns) {
                transcript.add(new TranscriptTurn(
                        turn.path("index").asText("?"),
                        turn.path("speaker").asText("UNKNOWN"),
                        turn.path("text").asText("")
                ));
            }
            transcripts.putIfAbsent(callId, List.copyOf(transcript));
        }
        return transcripts;
    }

    private static JsonNode parseVerdict(String line, int recordNumber) throws IOException {
        try {
            JsonNode verdict = MAPPER.readTree(line);
            if (verdict == null || !verdict.isObject()) {
                throw new IOException("Invalid audit verdict at record " + recordNumber);
            }
            return verdict;
        } catch (JsonProcessingException e) {
            throw new IOException("Invalid audit verdict at record " + recordNumber, e);
        }
    }

    private static void writeHeader(BufferedWriter writer) throws IOException {
        writer.write("""
                <!doctype html>
                <html lang="en">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>VoiceGuard audit report</title>
                <style>
                :root{color-scheme:light dark;font:16px/1.5 system-ui,sans-serif}
                body{max-width:1100px;margin:2rem auto;padding:0 1rem}
                .call{border:1px solid #8886;border-radius:.6rem;margin:1rem 0;padding:1rem}
                .outcome{font-weight:700}.FAIL{color:#d33}.REVIEW{color:#b80}.PASS{color:#198754}
                .turn{border-left:3px solid #888;padding:.3rem .8rem;margin:.5rem 0}
                pre{white-space:pre-wrap;overflow-wrap:anywhere;margin:.25rem 0}
                .finding{background:#8881;padding:.6rem;margin:.5rem 0;border-radius:.3rem}
                </style>
                </head>
                <body>
                <h1>VoiceGuard audit report</h1>
                """);
    }

    private static void writeVerdict(
            BufferedWriter writer,
            JsonNode verdict,
            Map<String, List<TranscriptTurn>> transcripts) throws IOException {
        String callId = verdict.path("call_id").asText("");
        String key = verdict.path("key").asText(callId);
        String outcome = verdict.path("outcome").asText("UNKNOWN");
        writer.write("<section class=\"call\"><h2>");
        writer.write(escape(callId.isBlank() ? "Quarantined input" : callId));
        writer.write("</h2><p class=\"outcome ");
        writer.write(escape(outcome));
        writer.write("\">Outcome: ");
        writer.write(escape(outcome));
        writer.write("</p>");
        if (!key.isBlank() && !key.equals(callId)) {
            writer.write("<p>Record key: ");
            writer.write(escape(key));
            writer.write("</p>");
        }
        writeTranscript(writer, transcripts.get(callId));
        writeFindings(writer, verdict.path("findings"));
        writeReviewReasons(writer, verdict.path("review_reasons"));
        writer.write("</section>\n");
    }

    private static void writeTranscript(
            BufferedWriter writer,
            List<TranscriptTurn> transcript) throws IOException {
        writer.write("<details><summary>Transcript</summary>");
        if (transcript == null || transcript.isEmpty()) {
            writer.write("<p>Transcript unavailable for this audit record.</p>");
        } else {
            for (TranscriptTurn turn : transcript) {
                writer.write("<div class=\"turn\"><strong>Turn ");
                writer.write(escape(turn.index()));
                writer.write(" - ");
                writer.write(escape(turn.speaker()));
                writer.write("</strong><pre>");
                writer.write(escape(turn.text()));
                writer.write("</pre></div>");
            }
        }
        writer.write("</details>");
    }

    private static void writeFindings(BufferedWriter writer, JsonNode findings) throws IOException {
        if (!findings.isArray() || findings.isEmpty()) {
            writer.write("<p>No rule findings.</p>");
            return;
        }
        writer.write("<h3>Findings</h3>");
        for (JsonNode finding : findings) {
            writer.write("<div class=\"finding\"><strong>");
            writer.write(escape(finding.path("rule_id").asText("UNKNOWN")));
            writer.write(" — ");
            writer.write(escape(finding.path("severity").asText("UNKNOWN")));
            writer.write("</strong><p>");
            writer.write(escape(finding.path("explanation").asText("")));
            writer.write("</p></div>");
        }
    }

    private static void writeReviewReasons(BufferedWriter writer, JsonNode reasons) throws IOException {
        if (!reasons.isArray() || reasons.isEmpty()) {
            return;
        }
        writer.write("<h3>Review reasons</h3><ul>");
        for (JsonNode reason : reasons) {
            writer.write("<li>");
            writer.write(escape(reason.asText("")));
            writer.write("</li>");
        }
        writer.write("</ul>");
    }

    private static void writeSummary(BufferedWriter writer, int recordCount, Map<String, Integer> counts)
            throws IOException {
        writer.write("<h2>Summary</h2><p>Records: ");
        writer.write(Integer.toString(recordCount));
        writer.write(" - PASS: ");
        writer.write(Integer.toString(counts.getOrDefault("PASS", 0)));
        writer.write(", REVIEW: ");
        writer.write(Integer.toString(counts.getOrDefault("REVIEW", 0)));
        writer.write(", FAIL: ");
        writer.write(Integer.toString(counts.getOrDefault("FAIL", 0)));
        writer.write("</p>");
    }

    private static void writeFooter(BufferedWriter writer) throws IOException {
        writer.write("</body></html>\n");
    }

    private static String escape(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            switch (current) {
                case '&' -> escaped.append("&amp;");
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                case '"' -> escaped.append("&quot;");
                case '\'' -> escaped.append("&#39;");
                default -> escaped.append(current);
            }
        }
        return escaped.toString();
    }

    private record TranscriptTurn(String index, String speaker, String text) {
    }
}
