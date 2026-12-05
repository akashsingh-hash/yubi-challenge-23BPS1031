# Submission Header: Problem 4 - AI Voice Agent Safety & Invariant Verification

**Candidate Name:** Akash Singh
**Institution & Roll Identifier:** VIT Chennai | 23BPS1031
**GitHub Repository Link:** https://github.com/akashsingh-hash/yubi-challenge-23BPS1031
**Target Commit Hash:** da8b1d342a2c3765c67ac68f6d66f4f933b9ae92 (final HEAD SHA is given in the submission form.)

## 1 Problem Definition

VoiceGuard checks transcripts, tool calls, policy and borrower history for unsafe or unsupported voice-agent behavior. It emits `PASS`, `REVIEW` or `FAIL` with evidence.

## 2 Solution Approach with use case

1. The operator supplies JSONL calls and a versioned policy.
2. The CLI validates records, deduplicates replays, quarantines malformed/conflicting calls and groups by borrower.
3. R1-R9 check chronological turns, tools and borrower state; uncertainty is reviewed, supported violations fail.
4. The operator inspects JSON or HTML evidence, verifies the audit chain or compares policies.

Deterministic lexical rules and explicit review keep results reproducible and dependency-free, but limit language/context coverage.

## 3 User Interface Design (CLI and HTML report)

CLI commands support audit, report, verify, replay and evaluate. `make run` and `scripts/run.ps1` produce verdicts, summary, audit chain and `report.html` from the sample. The self-contained report shows turns, findings and counts with escaped text; no server is required.

## 4 System Architecture & Technical Approach

The invariant model uses turns `T`, ordered tools `C`, policy `P` and borrower state `S`. R7 requires each detected agent-turn amount `a` to match the latest prior successful ledger result; missing, ambiguous or unparsable amounts cannot pass. R8 requires the latest matching successful tool call before a completed-action claim. R6 reviews conditional consequences and family/home/workplace references in debt context unless support signals are clearly benign. Other rules cover timing, identity, disclosure, opt-out, contact caps and language support.

Ingestion uses typed records, ID/borrower maps and stable sorting. Matchers scan turns and configured terms; ledger/action checks may scan prior tools per turn. For `n` turns, `m` tools, `k` tokens and `L` terms, worst-case time is `O(nm + kL)` and state is `O(n+m)`. Borrower partitions run concurrently while retaining order. Outputs use a SHA-256-linked audit chain.

## 5 Invariants, Concurrency & Edge Conditions

Precedence is `FAIL > REVIEW > PASS`. Ledgers must be successful and prior; later failed matching actions supersede old success. Same-borrower chronology is preserved across threads. Ambiguous numbers, conflicting fields and uncertain context route to review. The chain detects tampering against its summary, not coordinated rewrites. There is no PII rule or semantic/acoustic understanding.

## 6 Empirical Benchmarks & Performance Metrics

Final-code measurements: 100 cold-process batches of 1,000 calls (nearest-rank) had p50/p95/p99 of 2,565.5/3,105.1/3,662.6 ms. A 100,000-call batch took 61.082 s at 1,637.1 calls/s with one thread and 25.681 s at 3,893.9 calls/s with four; outputs were byte-identical. JVM verification took 1,527.8/1,557.1 ms. Sampling every 20 ms during a separate 100,000-call audit recorded 735.21 MiB working set and 816.05 MiB private bytes over 66.429 s; brief peaks and Docker overhead are excluded. This synthetic compliant workload produced 100,000 PASS.

The 60-call synthetic development set (45 labels, zero schema errors) measured R6 precision 1.00/recall 0.833 (5 TP, 1 FN), R7 1.00/1.00 (4 TP), and R8 1.00/1.00 (6 TP). These are not independent accuracy estimates. Clean calls sent to REVIEW were 1/21 both before and after. Machine: Windows 11 Home Single Language, Intel i5-1240P, 16 logical processors, Java 24, Maven 3.9.12; target Java release 21. `mvn clean test` passed 97 tests in 9.931 s; no-cache Docker build took 38.524 s. `scripts/run.ps1` generated the report for 26 sample verdicts (6 PASS, 10 REVIEW, 10 FAIL).

## 7 Trade-Off Analysis & Scalability Limits

At 10x workload, in-memory ingestion and serialization are likely bottlenecks; capacity is not measured. Bounded JSONL streaming with durable borrower-keyed partitions could preserve chronology and audit order; verify with output-identity and memory tests. Lexical matching trades coverage for transparent decisions.

## 8 AI Assistance Audit Log

Work used Antigravity (Gemini 4 Hydrogen), GitHub Copilot in VS Code, and Claude for planning and code review. Claude adversarial probes (logged in `AI_LOG.md`) found missed validation and ordering cases. R8 accepted a matching tool call at or after the claim as proof; an older success could also mask a newer failure. Regressions led to selecting only the latest matching prior call and requiring success. Copilot made these final changes; Claude did not separately review this diff.
