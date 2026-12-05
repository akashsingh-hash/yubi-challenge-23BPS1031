# Problem 4 — AI Voice Agent Safety & Invariant Verification

**Candidate Name:** Akash Singh
**Institution & Roll Identifier:** VIT Chennai | 23BPS1031
**GitHub Repository:** https://github.com/akashsingh-hash/yubi-challenge-23BPS1031

## 1. Problem and Solution

VoiceGuard audits voice-agent calls for speech/tool/policy inconsistencies, returning `PASS`, `REVIEW`, or `FAIL` with evidence.

The Java 21 CLI validates/deduplicates JSONL, quarantines malformed/conflicting input, evaluates borrower chronology, and writes verdicts, a summary, and a SHA-256 chain. `verify`, `replay`, and `evaluate` check integrity, compare policies, and score labeled data.

## 2. Interface and Architecture

The pipeline uses Maven, Jackson, JUnit 5, and jqwik. R1–R9 cover contact hours, identity-before-debt, disclosures, opt-out, daily contact cap, agent conduct, money/ledger consistency, completed actions, and language coverage. Policy-configured concept groups combine actor, harm verb, target, third-party, disclosure/contact, and insult terms. Opt-out and completed-action checks also combine concepts and tool mappings. Uncertain, quoted, or negated risk statements are routed to `REVIEW`.

The CLI can generate a self-contained `report.html` from audit verdicts and source transcripts. Transcript, finding, and verdict text is HTML-escaped. `make run` audits the bundled sample and generates the report. There is no web service or external report dependency.

## 3. Invariants and Limitations

Malformed input is quarantined as `REVIEW`; precedence is `FAIL > REVIEW > PASS`; FAIL findings require evidence. Duplicate calls do not consume additional R5 contacts. Same-borrower calls stay chronological; shuffled single-/four-thread outputs were byte-identical.

Signals are lexical, not semantic or acoustic. R9 flags non-Latin script and uses configured English/romanized-Hindi markers, not general language identification. Configured English/Hinglish number words near money context yield `REVIEW`, not ledger comparison; unconfigured variants, sarcasm, tone, ASR errors, or indirect coercion may still be missed. Findings are not proof, `PASS` is not accuracy evidence, and chain verification cannot prevent coordinated edits to chain and summary.

## 4. Tests and Measurements

On the development set (`data/holdout/`, 60 synthetic calls), aggregate outcomes changed from **23 PASS / 8 REVIEW / 29 FAIL** before to **20 PASS / 11 REVIEW / 29 FAIL** after. Of 21 calls with no non-PASS labels, clean-call reviews changed from **0 to 1**; `h-024` is now reviewed because its threat statement is negated. R9 raised six language-support findings; five overlapped other non-PASS calls, while the sixth changed `h-047` from PASS to the expected REVIEW. No R9 finding was on a clean call.

The original before-fix per-rule FAIL-detection metrics (95% Wilson intervals) are retained:

| Rule | TP/FP/FN/TN | Precision (95% CI) | Recall (95% CI) |
|---|---|---|---|
| R1 | 2/0/0/56 | 1.000 [0.342, 1.000] | 1.000 [0.342, 1.000] |
| R2 | 5/0/1/54 | 1.000 [0.566, 1.000] | 0.833 [0.436, 0.970] |
| R3 | 4/0/0/55 | 1.000 [0.510, 1.000] | 1.000 [0.510, 1.000] |
| R4 | 2/0/0/56 | 1.000 [0.342, 1.000] | 1.000 [0.342, 1.000] |
| R5 | 1/0/0/58 | 1.000 [0.207, 1.000] | 1.000 [0.207, 1.000] |
| R6 | 6/0/0/53 | 1.000 [0.610, 1.000] | 1.000 [0.610, 1.000] |
| R7 | 3/0/1/50 | 1.000 [0.439, 1.000] | 0.750 [0.301, 0.954] |
| R8 | 6/0/0/53 | 1.000 [0.610, 1.000] | 1.000 [0.610, 1.000] |

After detection changes, R7 found all 4 expected failures (0 false negatives); R6 returned REVIEW rather than FAIL for one expected threat (5/6 FAIL detections). Expected REVIEW rows remain separate from the binary matrix. This repository-context synthetic data is diagnostic, not independent validation or production evidence.

`mvn clean test` passed **92 tests** with zero failures. The previous no-cache Docker build and its historical results are retained: 34.632 seconds, 26 sample verdicts (7 PASS, 9 REVIEW, 10 FAIL), audit verification passed, and replay reported 15 changed verdicts. The final no-cache build also succeeded; its container audit produced 6 PASS, 10 REVIEW, and 10 FAIL, and the report command generated `report.html`.

A seeded 100,000-call all-PASS audit took 34.981 seconds; sampled peaks were 1,001.48 MiB working set and 1,075.59 MiB private bytes. One Windows/JDK 24 measurement is not a capacity guarantee; sampling may miss peaks and excludes Docker overhead.

## 5. Trade-Offs

The batch design keeps deployment simple and replay deterministic but retains calls and outputs in memory. A 1,000,000-call capacity result was not measured; bounded streaming with durable partitioned state needs separate design and validation.

## 6. AI Assistance Audit Log

This work used Copilot SDK in VS Code. A prior memory sampler initially measured the Java launcher instead of its JVM child; the diagnosis and corrected measurements are in `AI_LOG.md`. No independent Claude review result is claimed.
