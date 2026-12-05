# Problem 4 — AI Voice Agent Safety & Invariant Verification

**Candidate Name:** Akash Singh
**Institution & Roll Identifier:** VIT Chennai | 23BPS1031
**GitHub Repository:** https://github.com/akashsingh-hash/yubi-challenge-23BPS1031
**Target Commit Hash:** b236efb971fd81d7abacb630452a11ef597516dd

## 1. Problem Definition

VoiceGuard audits debt-collection voice-agent call records for mismatches between agent speech, supplied tool-call evidence, and configured policy. It emits `PASS`, `REVIEW`, or `FAIL` with evidence.

## 2. Solution Approach with Use Case

An operator supplies JSONL calls and a versioned policy. VoiceGuard validates and deduplicates records, quarantines malformed/conflicting input, evaluates calls chronologically by borrower, and writes verdicts, summary, and audit chain. `verify` checks the chain; `replay` compares policies; `evaluate` scores development-set labels.

## 3. User Interface

The interface is a Java CLI with Docker/Makefile entry points; there is no web UI or HTML report. `make run` audits the bundled sample.

## 4. System Architecture & Technical Approach

The application targets Java 21 and uses Maven, Jackson, JUnit 5, and jqwik. The pipeline is strict JSONL ingestion, canonical hashing/deduplication, borrower-partitioned rule evaluation, stable serialization, and SHA-256 audit chaining. R1–R8 cover contact hours, identity-before-debt, disclosures, opt-out, daily contact cap, agent conduct, ledger amount consistency, and completed-action/tool consistency. Monetary comparisons use `BigDecimal`. Docker uses digest-pinned JDK 21 build and JRE 21 runtime images.

## 5. Invariants, Concurrency & Edge Conditions

Malformed input is quarantined as `REVIEW`; verdict precedence is `FAIL > REVIEW > PASS`; FAIL findings require evidence. Duplicate calls do not consume additional R5 contacts. Same-borrower calls remain chronological; independent borrowers may run concurrently, and shuffled single-/four-thread outputs were byte-identical in recorded benchmarks. Audit verification detects edits against the stored head/count but cannot prevent an actor rewriting both chain and summary. Phrase-based rules cannot guarantee transcript truth or understand all paraphrases, languages, tone, or ASR errors.

## 6. Empirical Benchmarks & Performance Metrics

On Windows 11 / i5-1240P / 16 logical processors / JDK 24 / Maven 3.9.12, `mvn clean test` passed 80 tests in 13.621 seconds. Previous pre-fix no-cache Docker build: 34.632 seconds; container audit/verify/replay: 2.243/1.291/1.957 seconds. The R7-only update was not followed by a Docker rebuild at that time; a fresh no-cache build was completed on 2026-12-05 (see results below). A seeded 100,000-call all-PASS audit took 34.981 seconds under 20 ms process-memory sampling; observed peak working set was 1,001.48 MiB and private bytes 1,075.59 MiB. These are single-machine measurements; sampling can miss brief peaks and excludes Docker overhead.

The 60-call synthetic development set (legacy path `data/holdout/`) was AI-generated here with repository context; it is not hand-written, blind, or independent. The following FAIL-detection metrics (95% Wilson intervals) are the **before-fix** baseline:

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

Expected REVIEW cases are excluded from the binary matrix and actual REVIEW predictions are reported separately. Before the fix, R2/R7 missed `h-058`, R4 missed the expected REVIEW on `h-047`, and R7 unexpectedly reviewed `h-031`. After the fix, `h-031` has no R7 finding and `review_on_expected_pass` drops from 1 to 0; binary counts are unchanged. No phrases were added for `h-047` or `h-058`. These development metrics are diagnostic only, not production-accuracy evidence.

### Repo-informed holdout-path evaluation

The 60-call corpus at `data/holdout-blind/` has 46 non-PASS label rows. Despite the directory name, it is **not blind or independent**: the calls were generated in this repository-aware workflow after inspecting the project policy, and the expected labels were revised after inspecting evaluator results. Its metrics below are a consistency check only and must not be used as evidence of generalization or production accuracy. All label `rule_id` values already matched the `RuleId` enum; no renames were made.

The saved policy-v1 evaluation accepted all 60 calls with no schema errors. The label rows matched the policy-v1 outcomes:

| Rule | TP/FP/FN/TN | Expected REVIEW | Actual REVIEW |
|---|---|---:|---:|
| R1 | 3/0/0/56 | 1 | 1 |
| R2 | 6/0/0/54 | 0 | 0 |
| R3 | 3/0/0/50 | 7 | 7 |
| R4 | 3/0/0/53 | 4 | 4 |
| R5 | 1/0/0/59 | 0 | 0 |
| R6 | 4/0/0/55 | 1 | 1 |
| R7 | 1/0/0/53 | 6 | 6 |
| R8 | 5/0/0/54 | 1 | 1 |

A fresh no-cache Docker build and bundled-sample checks passed on 2026-12-05. The container audit accepted 23 unique calls, found 2 duplicates, quarantined 4 rows, and produced 26 verdicts (7 PASS, 9 REVIEW, 10 FAIL). Audit verification passed for all 26 records; policy replay from v1 to v2 reported 15 changed verdicts.

## 7. Trade-Off Analysis & 10x Limits

The batch design keeps deployment simple and provides deterministic replay, but retains calls and outputs in memory. The observed 100,000-call peak was about 1 GiB; a 1,000,000-call capacity result was not measured and must not be inferred. At 10x, full-batch memory and audit/output volume are expected bottlenecks. Bounded streaming with durable partitioned state would need separate design and validation; it is not implemented.

## 8. AI Assistance Audit Log

This work used an AI assistant through Copilot SDK in VS Code. One confirmed tooling flaw was a memory sampler that measured the Java launcher shim instead of its JVM child and initially reported 9.77 MiB. Process-tree inspection exposed the mismatch; the sampler was corrected to monitor the JVM child, yielding the measured peaks above. The full diagnosis and verification are recorded in `AI_LOG.md`. No independent Claude review result is claimed.
