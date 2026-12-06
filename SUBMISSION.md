# Submission Header: Problem 4 - AI Voice Agent Safety & Invariant Verification

**Candidate Name:** Akash Singh
**Institution & Roll Identifier:** VIT Chennai | 23BPS1031
**GitHub Repository Link:** https://github.com/akashsingh-hash/yubi-challenge-23BPS1031
**Target Commit Hash:** 449456652091debe922a7df3e594a87a8e44b160 (final HEAD SHA is given in the submission form.)

## 1 Problem Definition

VoiceGuard checks transcripts, tool calls, policy and borrower history for unsafe or unsupported voice-agent behavior. It emits `PASS`, `REVIEW` or `FAIL` with evidence.

## 2 Solution Approach with use case

1. The operator supplies JSONL calls and a versioned policy.
2. The CLI validates records, deduplicates replays, quarantines malformed/conflicting calls and groups by borrower.
3. R1-R9 check chronological turns, tools and borrower state; uncertainty is reviewed, supported violations fail.
4. The operator inspects JSON or HTML evidence, verifies the audit chain or compares policies.

Deterministic lexical rules and explicit review keep results reproducible and dependency-free, but limit language/context coverage.

## 3 User Interface Design (CLI and HTML report)

CLI supports audit, report, verify, replay and evaluate. `scripts/run.ps1` produces sample verdicts, summary, audit chain and `report.html`. The self-contained report shows turns, findings and counts with escaped text; no server required.

## 4 System Architecture & Technical Approach

The invariant model uses turns `T`, ordered tools `C`, policy `P` and borrower state `S`. R7 requires each detected agent-turn amount `a` to match the latest prior successful ledger result; missing, ambiguous or unparsable amounts cannot pass. R8 requires the latest matching successful tool call before a completed-action claim. R6 checks configured threat, abuse, and third-party disclosure combinations, routing incomplete or uncertain signals to review. Other rules cover timing, identity, disclosure, opt-out, contact caps and language support.

Ingestion uses typed records, ID/borrower maps and stable sorting. Matchers scan turns and configured terms; ledger/action checks may scan prior tools per turn. For `n` turns, `m` tools, `k` tokens and `L` terms, worst-case time is `O(nm + kL)` and state is `O(n+m)`. Borrower partitions run concurrently while retaining order. Outputs use a SHA-256-linked audit chain.

## 5 Invariants, Concurrency & Edge Conditions

Precedence is `FAIL > REVIEW > PASS`. Ledgers must be successful and prior; later failed matching actions supersede old success. Same-borrower chronology is preserved across threads. Ambiguous numbers, conflicting fields and uncertain context route to review. The chain detects tampering against its summary, not coordinated rewrites. There is no PII rule or semantic/acoustic understanding.

## 6 Empirical Benchmarks & Performance Metrics

The 60-call synthetic development evaluation (45 labels, zero schema errors) measured binary FAIL precision/recall: R1 1.00/1.00; R2 1.00/0.833; R3 1.00/1.00; R4 1.00/1.00; R5 1.00/1.00; R6 1.00/0.833; R7 1.00/1.00; R8 1.00/1.00. REVIEW counts as non-FAIL; expected REVIEW labels are excluded. These repository-context metrics are not independent accuracy estimates. The 50-call clean English/Hinglish regression yielded 3 REVIEW, 0 FAIL.

On AC power (browsers and WhatsApp closed; VS Code and VPN open), 100 cold batches of 1,000 calls had p50/p95/p99 2,296.5/2,715.6/3,493.5 ms (max 9,287.8). A 100,000-call batch reached 1,656.2/4,679.6 calls/s on 1/4 threads with identical output; verification took 1,466.5/1,423.4 ms. Separate 20 ms JVM sampling over 100,000 PASS calls measured 878.66 MiB working set and 956.98 MiB private bytes over 54.197 s; sampled peaks may be missed, Docker excluded.

Machine: Windows 11 Home Single Language, Intel i5-1240P, 16 logical processors, Java 24, Maven 3.9.12; target Java 21. Fresh-clone `mvn clean test`: 99 tests, 8.446 s. Fresh-clone documented `.\scripts\run.ps1`: 3.843 s (cached); `.\scripts\run.ps1 -NoCache`: 42.467 s; standalone `docker build --no-cache`: 28.208 s. Docker layer or registry caching can change timings between runs. Report was 16,038 bytes. Both run paths work: `scripts/run.ps1` (fresh clone, cached 3.843 s and `-NoCache` 42.467 s) and the equivalent Makefile commands run individually in PowerShell (build 1.814 s, audit 1.685 s, report 0.883 s), each producing 26 verdicts (6 PASS, 10 REVIEW, 10 FAIL) and a `report.html`, with `verify` passing for 26 records. `make` itself was unavailable on Windows. Code is unchanged since commit 70ab856; later commits are documentation only.

## 7 Trade-Off Analysis & Scalability Limits

At 10x workload, in-memory ingestion and serialization are likely bottlenecks; capacity is not measured. Bounded JSONL streaming with durable borrower-keyed partitions could preserve chronology and audit order; verify with output-identity and memory tests. Lexical matching trades coverage for transparent decisions.

## 8 AI Assistance Audit Log

Work used Antigravity (Gemini 4 Hydrogen), GitHub Copilot in VS Code, and Claude for planning and code review. A Claude review with fresh clean-call wording found that AI-generated number parsing read English "do" as Hindi 2, misclassifying ordinary payment questions despite 97 passing tests. The fix requires a scale or adjacent currency word and excludes month dates; 50 new English/Hinglish sentences now produce 3 REVIEW and 0 FAIL. The added R6 contextual-review block was removed while earlier threat/disclosure combinations remain. Earlier Claude adversarial findings, including the R8 invalid-tool-call proof flaw, are in `AI_LOG.md`; Claude did not separately review this final diff.
