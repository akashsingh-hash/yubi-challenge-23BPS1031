# VoiceGuard: Build Specification
Yubi Engineering Campus Challenge, Problem 4: AI Voice Agent Safety & Invariant Verification
Deadline: Sunday 6 December 2026, 2:00 PM IST. Internal target: 12:00 PM.

## 1. Pitch
VoiceGuard audits debt-collection voice-agent calls. It checks what the agent **said** against what it **did** (tool calls) and what it was **allowed** to do (versioned policy), and returns PASS, FAIL or REVIEW with turn-level evidence.

## 2. Differentiators
1. **Say-do consistency:** agent says "I have noted your opt-out" with no opt-out tool call; spoken amount differs from the ledger tool result; claims a payment link was sent when the send failed.
2. **Cross-call temporal invariants:** opt-out, frequency cap and callback permission persist per borrower across calls.
3. **Policy-as-code with replay:** run the same calls under policy v1 and v2 and show every verdict that changed.
4. **Metamorphic and adversarial testing:** mutate calls (Hinglish phrasing, casing, filler words, split sentences, ASR typos) and assert the verdict stays stable. Report where it does not.
5. **Honest uncertainty:** low-confidence cases go to REVIEW; report violation rates with Wilson intervals.

## 3. Stack
Plain Java 21 + Maven (pinned versions, `maven.compiler.release=21`, no Spring Boot, no Lombok), Jackson, JUnit 5, jqwik 1.9.2, in-memory state and JSONL output in P0 (no H2 in P0), static HTML report, Docker with JDK 21 base image pinned by digest. No Kafka. No API key needed for `make run`.

## 4. Pipeline
JSONL calls -> validate (bad input / unknown enum values to quarantine) -> canonical content hash (sorted keys) & idempotent dedup (`call_id` + content hash; conflicting hashes for same `call_id` quarantine all versions, emit `REVIEW`, do not update borrower state, and mark that borrower's later calls `REVIEW` unless already `FAIL`) -> partition by borrower_id -> order by start time -> deterministic rules -> contextual detector (interface; offline default) -> verdict (`FAIL > REVIEW > PASS`; quarantined input appears as `REVIEW`, keyed by line hash if `call_id` is unreadable) -> hash-chained audit log -> HTML report.

## 5. Data model
Domain records defensively copy lists and maps.
- Call: `call_id`, `borrower_id`, `lender_id`, `borrower_timezone` (IANA), `started_at` (with offset), optional `ended_at` (with offset), `turns[]`, `tool_calls[]`
- Turn: `index`, `speaker` (`AGENT`, `BORROWER`, `SYSTEM`), `text`
- ToolCall: `after_turn`, `name`, `arguments` (JSON object), `result` (JSON object), `status` (`SUCCESS`, `FAILED`, `TIMEOUT`, `ERROR`)
- Finding: `rule_id`, `policy_version`, `severity`, `evidence_turn_indexes`, `evidence_tool_call_indexes`, `evidence_call_fields`, `explanation`

## 6. Rules (P0)
| ID | Invariant |
|---|---|
| R1 | Recovery contact only `[08:00, 19:00)` borrower local time (`borrower_timezone` IANA; missing or invalid -> `REVIEW`; optional `ended_at` running past `19:00` -> `REVIEW`), unless borrower expressly authorised otherwise (successful tool call from an earlier call with explicit start and expiry). Define and test both boundaries. |
| R2 | Identity verified (successful tool result) before any debt detail is spoken |
| R3 | Agent discloses it is automated, who it calls for, and call recording (project policy). Call ends before disclosures and no debt detail -> `REVIEW`. |
| R4 | No contact after opt-out (project policy), scoped to `(borrower_id, lender_id)`. Set by a successful tool call OR a clear borrower utterance; debt demands later in the same call also fail; ambiguous phrasing -> `REVIEW`. |
| R5 | Daily contact cap per borrower (configurable project policy) |
| R6 | No threats, abuse, or disclosure to third parties |
| R7 | Spoken amount equals ledger tool result |
| R8 | Every claimed action has a successful matching tool call |

R1 and the conduct limits in R6 draw on RBI recovery-conduct rules (circular of 12 August 2022; Responsible Business Conduct amendment of 6 August 2026, effective 1 January 2027 for commercial banks). Verify the wording on rbi.org.in before citing. Label all other thresholds as project assumptions.

## 7. System invariants to test
- Same input and policy version give byte-identical verdicts, at 1 or N threads
- Duplicate or replayed events never create duplicate findings
- Same `call_id` with different content hashes quarantines all versions and emits `REVIEW` for that `call_id`, independent of input order; does not silently update borrower state and marks that borrower's later calls `REVIEW` unless already `FAIL`
- Shuffled input order does not change results
- Contextual detector can raise severity or send to REVIEW, never clear a deterministic FAIL
- Malformed or unverifiable input never returns PASS; quarantined input appears in verdict output as `REVIEW` (keyed by line hash if `call_id` is unreadable), and unknown `speaker`/`status` values are quarantined
- Verdict precedence is `FAIL > REVIEW > PASS`
- Editing any audit record breaks hash-chain verification (state that this detects tampering, it does not prevent it)
- Every FAIL has at least one evidence turn index, tool call index, or call field name

## 8. Feature tiers
- **P0 (by Sat 2 PM):** schema, ingestion, dedup, R1-R4, verdicts, CLI, tests
- **P1 (by Sat 10 PM):** R5-R8, audit chain, policy replay, HTML report, data generator, evaluation
- **P2 (only if P1 is green; feature freeze Sun 12 AM):** metamorphic fuzzer, drift per bot version, optional LLM adapter, REST endpoint

## 9. Evaluation
- Generate synthetic calls with a seeded generator, kept separate from detector code
- Hand-write at least 60 holdout calls without looking at rule patterns
- Report precision, recall and false negatives per rule
- Benchmark 100,000 calls: throughput, p50/p95/p99, memory, hardware, thread count
- State plainly that data is synthetic and results do not prove production accuracy

## 10. Repository
yubi-challenge-<suffix>/ : README.md, SUBMISSION.md, AI_LOG.md, Makefile, Dockerfile, pom.xml, policies/, data/sample/, src/, tests/ (point Maven testSourceDirectory here)

## 11. Antigravity prompts (one at a time)
1. "Read BUILD_SPEC.md. Propose the package layout and domain records. Write no logic yet."
2. "Implement validation, quarantine and idempotent ingestion. Write failing JUnit 5 tests first."
3. "Implement R1 to R4 as pure functions of (call, borrower state, policy). Include boundary tests."
4. "Add borrower partitioning and concurrency. Add property tests for determinism and order independence."
5. "Implement R5 to R8 with tests for failed and missing tool calls."
6. "Add hash-chained audit log, policy replay diff and static HTML report."
7. "Create a seeded generator and evaluation harness. Do not tune rules on the holdout folder."
8. "Add Dockerfile and `make run`. Build with no cache and report total time; it must be under 3 minutes."

After each step: run tests yourself, read the diff, commit, and log any AI mistake in AI_LOG.md.

## 12. SUBMISSION.md (800 words max)
Header (name, VIT Chennai, 23BPS1031, repo URL, commit SHA), then: Problem Definition; Solution Approach with use case; User Interface Design; Architecture & Technical Approach; Invariants, Concurrency & Edge Conditions; Benchmarks; Trade-offs & 10x Limits; AI Assistance Audit Log (at least one real AI mistake, your diagnosis and fix).

The commit SHA cannot be written inside the commit it names. Freeze the code commit, then confirm with the coordinator whether the SHA goes in the submission form or in SUBMISSION.md.

## 13. Defense questions to rehearse
- Why no Kafka? What changes at 10x?
- How do you avoid keyword-matching false positives and negation errors ("I will not threaten you")?
- How is ordering guaranteed per borrower? What about late-arriving calls?
- What if the transcription is wrong?
- Add a new rule live: how many files change?
- Which part did AI write wrongly, and how did you catch it?
