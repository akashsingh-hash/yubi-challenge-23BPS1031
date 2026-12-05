# VoiceGuard Improvement Roadmap

**Purpose:** track prioritized improvements and verified progress for the
complete Problem 4 project. Measurements and remaining work are distinguished
explicitly; this document does not claim production-readiness.

## Progress log

### Baseline validation — 4 Dec 2026

- `mvn clean test`: **70 tests passed**, 0 failures, 0 errors; 10.595 seconds
  Maven-reported total time.
- Local toolchain: Oracle JDK 24, Maven 3.9.12, Windows 11; Maven compiles with
  `maven.compiler.release=21`.
- Docker: version 29.7.2.
- `docker build --no-cache --progress=plain`: succeeded in **131.63 seconds**.
  The Docker Maven step took **116.4 seconds** (Maven reported 1 minute 53
  seconds). The log showed no error, but this run did not separately attribute
  time to dependency resolution versus compilation.
- The built image's default command succeeded with 23 accepted calls, 2
  duplicates, 4 quarantined rows, and 26 verdicts (7 PASS, 9 REVIEW, 10 FAIL).
- Container `verify` passed for 26 records. Container `replay` passed and
  reported 15 changed verdicts.
- Added [`scripts/run.ps1`](../scripts/run.ps1) because `make` is not installed
  in the Windows environment. Its cached one-command invocation printed the
  summary and wrote the expected 26-verdict output. README documents both
  `make run` and the Windows command.
- The Docker build duration is below 180 seconds by itself; the full
  Windows PowerShell one-command clean build plus sample run took **128.48
  seconds**, exit code 0, and produced the expected 26-verdict summary. This is
  below the 180-second target on this machine; it is one measured run, not a
  performance guarantee across hardware or cold network conditions.
- The roadmap is not blocked by adding Redis at this stage. No Redis or other
  new dependency was introduced. A measured 100,000-call/burst benchmark is
  still needed before deciding whether asynchronous/distributed infrastructure
  is warranted.
- At baseline, a source/test/docs search found deterministic shuffled-input
  checks using four fixed seeds and a Hinglish R2 test, but no jqwik
  `@Property` tests. Since then, one fixed-seed jqwik property has been added;
  there is still no accuracy-evaluation harness or separate labeled holdout
  set. The root listing also has no `SUBMISSION.md` yet.
- A new R6 regression test exposed a negation false positive with filler
  words; both policies now include a matching negation fragment. The
  test-first failure and fix are recorded in [`AI_LOG.md`](../AI_LOG.md);
  focused tests pass (5/5).
- The sample CLI end-to-end test now checks the serialized form of every FAIL
  verdict for at least one turn, tool-call, or call-field citation.
- R6 negation now has a fixed-seed property exercising 100 generated
  combinations of casing and whitespace. R1 has boundary tests across the
  2026 New York spring-forward and fall-back transitions.
- Latest `mvn clean test` after the thread-cap change: **75 tests passed**, 0
  failures, 0 errors; 13.774 seconds Maven-reported total time.
- Documented that late arrivals require a full batch re-audit and may change
  prior cross-call verdicts; this implementation has no streaming watermark.
- Added a JDK-only seeded synthetic call generator, tested for byte-identical
  same-seed output and valid, unique, all-PASS records. Generated and audited
  100,000 calls end-to-end through the packaged CLI; the audit chain verified
  all 100,000 records.
- Two native 100,000-call CLI audits took **28.274 seconds** (3,536.8 calls/s)
  and **27.295 seconds** (3,663.6 calls/s). The latter run's audit verification
  took **1,353 ms**. Its verdict/audit outputs totalled 82,200,657 bytes.
- The borrower-level concurrency benchmark later compared 100,000 calls:
  **79.948 seconds** sequential versus **18.895 seconds** with four threads
  (4.23x observed ratio). A preceding paired run measured **54.483 seconds**
  versus **18.240 seconds** (2.99x). Verdicts, summary, and audit were
  byte-identical in both runs, and both chains verified. The sequential time
  varied substantially, so these two runs do not establish a stable speedup.
- Added [`scripts/benchmark.ps1`](../scripts/benchmark.ps1) to reproduce a
  100,000-call run and measure 100 fresh-JVM batches of 1,000 calls. With seed
  20261204, an earlier batch wall-clock nearest-rank measurement was **p50
  1,472.2 ms**, **p95 1,582.3 ms**, **p99 1,809.4 ms**. The latest was **p50
  2,598.7 ms**, **p95 2,899.5 ms**, **p99 3,217.0 ms**. One batch warm-up was
  excluded from each run. These figures include JVM startup, ingestion,
  evaluation, serialization, and audit writing; they are not per-call latency.
  The OS file cache was already warm, and run-to-run variation is substantial.
- An initial coarse working-set sample was implausible and is deliberately not
  reported. Peak memory remains unmeasured. All generated calls passed, so
  these figures are throughput evidence only, not accuracy or adversarial
  coverage.
- Environment for that run: Windows 11 Home Single Language, 12th Gen Intel
  Core i5-1240P, 16 logical processors, Oracle JDK 24, Maven 3.9.12. The
  application targets Java 21; this measurement used the local JDK 24 runtime.

## 1. Challenge and project

VoiceGuard addresses **Problem 4 — AI Voice Agent Safety & Invariant
Verification**. The challenge describes continuously auditing voice agents at
100,000 daily calls. The project currently implements an offline, deterministic
batch auditor over call transcripts, tool-call records, and versioned policy.
It produces `PASS`, `REVIEW`, or `FAIL` with evidence, summary counts, a
hash-chained audit file, and a policy replay diff.

The goal of the next work is not to add fashionable infrastructure. It is to
show, with reproducible tests and measurements, that the existing safety
invariants generalize beyond the small synthetic example and that the batch
design can handle a stated workload.

## 2. Current baseline

The current implementation and its study guide describe:

- Strict JSONL ingestion, validation, canonical content hashing, duplicate
  handling, conflict quarantine, and deterministic ordering.
- Rules R1–R8, including cross-call borrower/lender state for opt-out and
  daily contact limits.
- Evidence-bearing verdicts with `FAIL > REVIEW > PASS` precedence.
- Stable verdict/summary/audit outputs, audit verification, and two-policy
  replay.
- A Java 21 / Maven application, a Docker JDK/JRE 21 multi-stage build, and a
  one-command sample run.
- A synthetic sample with malformed, duplicate, conflicting, and rule-specific
  calls. The latest full suite has 73 passing tests.

These are a useful functional baseline, not empirical proof of production
accuracy or 100,000-call capacity. The baseline was rechecked on 4 Dec 2026;
the exact environment and results are in the progress log above.

## 3. Gaps to close against the challenge

1. **Generalization evidence:** the current sample is small and synthetic.
   A seeded, compliant workload generator now exists for load testing, but the
   challenge still asks for at least 60 hand-written holdout calls and
   rule-level precision, recall, and false-negative reporting. Do not treat
   the throughput fixture as accuracy evidence.
2. **Scale evidence:** sequential/four-thread 100,000-call timing and
   single-thread batch p50/p95/p99 measurements are recorded. Host variability
   is significant; controlled repeated measurements, per-call latency,
   reliable peak-memory data, Java 21 runtime evidence, and container limits
   are still missing.
3. **Concurrency evidence:** normal audit supports opt-in borrower-level Java
   concurrency while preserving chronological evaluation within each
   borrower. Shuffled four-thread output is byte-identical to single-thread
   output. Two 100,000-call paired runs observed 2.99x and 4.23x speed ratios;
   this is not a controlled production capacity claim. No distributed
   concurrency has been added.
4. **Operational boundary:** 100,000 calls/day is a volume statement, not a
   burst-rate or latency SLO. The expected burst profile and freshness
   requirement need to be stated before making a production-scale design claim.
5. **Submission readiness:** prepare and word-count `SUBMISSION.md` against the
   supplied template; report only measured results and actual trade-offs.
6. **Deadline ambiguity:** the supplied challenge text says Sunday at 5:00 PM
   IST, while the repository build specification says Sunday at 2:00 PM IST.
   Confirm the authoritative cutoff with the campus coordinator before
   planning a final freeze or target commit.

## 4. Recommended execution order

### Phase 0 — Confirm constraints and freeze the baseline

**Actions**

- Confirm the official deadline and required target branch/commit process with
  the coordinator.
- Record the current repository state and run the existing clean test suite
  and Docker sample path before feature work.
- Keep the known-good sample outputs and test results as a comparison
  baseline; do not silently change existing R1–R8 behavior while improving
  evaluation or performance.

**Exit checks**

- [ ] Deadline and submission instructions are confirmed.
- [x] Baseline test and container command results are recorded with toolchain
  and environment.
- [x] The current container sample, verification, and replay paths succeed.
- [x] The Windows `.\scripts\run.ps1 -NoCache` build-plus-default-run path took
  128.48 seconds on the recorded environment.
- [x] The cached Windows script printed the batch summary and wrote expected
  output files.
- [ ] Re-run shuffled sample input in the built container if container-level
  reproducibility is required beyond the current Maven E2E test.

### Phase 1 — Strengthen rule and invariant tests

#### Current invariant-to-test map

| BUILD_SPEC invariant | Existing evidence | Status / remaining gap |
|---|---|---|
| Deterministic output for same input/policy and shuffled input, at one/N threads | [`VoiceGuardCliEndToEndTest`](../tests/com/voiceguard/cli/VoiceGuardCliEndToEndTest.java) compares single-thread and shuffled four-thread verdict/summary/audit bytes; [`JsonlCallIngestorTest`](../tests/com/voiceguard/ingest/JsonlCallIngestorTest.java) shuffles ingestion input | Sample parity covered; benchmark runner includes full-batch parity checks. Test larger stateful workloads and measure speedup before claiming production concurrency benefit. |
| Duplicate/replayed events do not multiply findings | `JsonlCallIngestorTest.deduplicatesIdempotentReplaysUsingCanonicalSortedKeyHash`; `R5DailyContactCapRuleTest.replayingACallIdDoesNotConsumeAnotherDailyContact` | Covered for ingestion and R5 call counting; duplicate finding parity across every rule is not independently asserted. |
| Conflicting call IDs quarantine all versions independent of order; later borrower calls are REVIEW unless already FAIL | `JsonlCallIngestorTest.conflictingHashesQuarantineAllVersionsAndRecordBorrowerConflict`; `mixedValidAndMalformedForSameCallIdQuarantinesBothOrderIndependently`; `CallRuleEvaluatorTest` conflict-cutoff cases | Covered by focused ingestion/evaluator tests. |
| Contextual detector may only increase severity | No contextual detector interface or runtime path found | Not applicable to the current implementation; must be tested if such a detector is introduced. |
| Invalid/unverifiable input never PASS; quarantined rows are REVIEW; unknown enum values quarantine | `JsonlCallIngestorTest` malformed JSON, unknown values, schema and duplicate-key tests; CLI E2E sample assertions | Covered by tests; continue checking keyed output and malformed-input permutations in E2E. |
| FAIL takes precedence over REVIEW and PASS | `CallRuleEvaluatorTest.enforcesFailOverReviewPrecedenceAcrossRulesAndConflicts`; `DomainRecordTest.verdictPrecedenceIsFailOverReviewOverPass` | Covered. |
| Audit edits break verification; rewriting both chain and summary is not prevented | `VoiceGuardCliEndToEndTest.writesHashChainedAuditAndVerifyDetectsTampering` | Edit/delete/reorder/truncation are covered; rewrite-both limitation is documented. |
| Every FAIL includes turn, tool, or call-field evidence | `DomainRecordTest.failVerdictRequiresAtLeastOneEvidenceItem`; CLI E2E now checks every serialized sample FAIL; rule tests assert selected evidence | Covered at model and sample-output levels; add generated/adversarial coverage with the evaluation set. |
| R1/R2/R3/R4 rule boundaries and state transitions | `R1ContactHoursRuleTest`, `R2IdentityBeforeDebtRuleTest`, `R3MandatoryDisclosureRuleTest`, `R4OptOutRespectedRuleTest` | Focused boundaries exist; R1 now tests DST transitions. Calls are evaluated as a sorted batch, not a streaming arrival sequence; full re-audit semantics are documented in the study guide. |
| R5/R6/R7/R8 policy and evidence behaviors | Corresponding `R5...RuleTest` through `R8...RuleTest`; policy checks in `PolicyLoaderTest` | Core cases covered; R6 filler-word negation regression and property pass. ASR typo robustness is still unmeasured. |

This map is an inventory, not a claim that every stated gap is already closed.
Prioritize gaps that affect existing behavior before adding new capabilities.

**Actions**

- Keep the invariant-to-test map above current and resolve or explicitly defer
  each gap with a reason.
- Expand metamorphic tests for shuffled input, harmless casing/spacing changes,
  split turns, filler words, Hinglish phrasing, and representative ASR typos.
- Add edge cases for time-zone date boundaries, daylight-saving transitions,
  equal timestamps, late-arriving calls, conflicting IDs, missing tool
  telemetry, and duplicate replay.
- Test that every FAIL has evidence and every quarantined record is REVIEW.
- Compare serialized verdicts, summaries, and audit chains across repeated
  runs and input permutations.

**Exit checks**

- The invariant-to-test map has no unexplained gaps.
- Each new test would fail if its target behavior were removed.
- All current and new tests pass without weakening existing assertions.

### Phase 2 — Build an honest evaluation set and report

**Actions**

- [x] Implement a seeded, JDK-only compliant load generator kept separate from
  rule code. Its 100,000-call run is documented above.
- Implement a distinct seeded generator for labeled adversarial examples;
  record seed, generation parameters, and labels separately from detector code.
- Create at least 60 manually authored holdout calls. Keep the labels and
  holdout directory out of rule tuning and generator output.
- Define annotation guidance for PASS/FAIL/REVIEW and rule-level ground truth
  before scoring; retain ambiguous cases rather than forcing labels.
- Compute per-rule confusion counts, precision, recall, false negatives, and
  Wilson confidence intervals. Report sample sizes and label limitations.
- Include both clean and adversarial examples; do not present synthetic
  metrics as production accuracy.

**Exit checks**

- A clean checkout can regenerate the synthetic evaluation set from its seed.
- Holdout labels are not consumed by rule logic or training/tuning.
- The report includes denominators, uncertainty intervals, and known detector
  limits for every rule with usable labels.

### Phase 3 — Measure performance before adding infrastructure

**Actions**

- [x] Add a reproducible 100,000-call end-to-end benchmark and batch latency
  runner. Separate ingestion, rule evaluation, and serialization timings
  remain to be instrumented.
- Record CPU, memory, OS, JDK/Maven versions, container limits, call size
  distribution, concurrency, warm-up, and benchmark repetitions.
- [x] Report throughput plus p50/p95/p99 batch latency.
- Measure per-call latency and peak memory using reliable instrumentation.
- Include a one-command sample execution check under the challenge's
  three-minute limit, separate from the large benchmark.
- [x] Test one-thread and shuffled four-thread runs for byte-identical
  verdicts, summary, and audit output on the sample fixture.
- [x] Run the default 100,000-call benchmark with one and four threads and
  report actual speed ratios; do not assume these single-machine figures
  generalize.
- Preserve chronological state evaluation per borrower/lender. If calls are
  parallelized, partition only at safe borrower boundaries and keep each
  borrower's ordered state transition sequential.

**Exit checks**

- Benchmark input and environment are reproducible; measured timings vary
  materially between invocations. Controlled repeated runs are still needed
  to characterize variability.
- 100,000-call measurements are published as measurements, not inferred from
  average daily volume.
- One-thread and multi-thread output comparisons pass; benchmark results
  justify whether the parallel path should remain an exposed option.
- Any optimization is justified by a measured bottleneck and passes regression
  tests.

**Scale interpretation**

100,000 calls over 24 hours is about 1.16 calls/second on average, but this
average says nothing about campaign bursts, queueing delay, or required
decision latency. Do not claim production readiness until burst rate, freshness
SLO, and deployment resources are known and tested.

### Phase 4 — Clarify reliability and operating boundaries

**Actions**

- Document late-arrival handling, replay/idempotency boundaries, and how a
  re-audit under a new policy is distinguished from a duplicate ingestion.
- Threat-model audit storage and explicitly retain the limitation that a user
  able to rewrite both audit and summary can recompute the chain.
- Validate policy files at startup with actionable field-specific errors.
- Keep fail-safe outcomes visible: invalid input is quarantined, uncertainty
  is REVIEW, and no broad fallback should turn missing evidence into PASS.
- Decide from benchmark and product requirements whether the batch, in-memory
  design is sufficient. Consider durable queues/state or distributed
  partitioning only when measured burst/retention needs require them.

**Exit checks**

- Operational assumptions and failure behavior are documented.
- No added persistence, queue, service, or ML dependency lacks a stated need
  and measured/design justification.

### Phase 5 — Submission and defense

**Actions**

- Write `SUBMISSION.md` within the 800-word limit using the requested headings.
- Include the actual architecture, use case, invariant evidence, benchmark
  environment/results, trade-offs, 10x bottleneck analysis, and AI mistake/fix
  history.
- Leave candidate information and target SHA accurate; coordinate how the
  frozen SHA is supplied because it cannot identify a commit created after it.
- Make the README's one-command run and test commands easy to find.
- Rehearse defense answers on ordering, late arrivals, transcription errors,
  false positives/negatives, concurrency, measured limits, and why extra
  infrastructure was or was not chosen.

**Exit checks**

- `SUBMISSION.md` is under 800 words and contains no invented metrics or
  placeholder results.
- The exact submitted SHA is built and tested before the confirmed cutoff.
- No post-cutoff commit is pushed to the submitted branch.

## 5. Priority recommendation

Proceed in this order:

1. Confirm deadline and baseline.
2. Close invariant and metamorphic test gaps.
3. Build the independent holdout/evaluation report.
4. Benchmark 100,000 calls and establish the real bottleneck.
5. Make only evidence-supported optimizations.
6. Complete the submission write-up and defense preparation.

This order prioritizes correctness and credible evidence over speculative
rewrites. It also avoids adding infrastructure before the workload profile
shows it is needed.

## 6. Scope of this document

This change adds a roadmap only. It does not modify Java code, policies,
fixtures, test expectations, Docker configuration, dependencies, or the
submission branch. Implementation should begin only after agreeing on this
priority and resolving the deadline discrepancy.
