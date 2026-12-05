# VoiceGuard — Independent Review Brief for Claude

**Purpose:** provide a factual, self-contained handoff for an independent
architecture, correctness, testing, and submission-readiness review. This
document describes what is present in the repository, what has been measured,
what remains incomplete, and the questions for the reviewer. It is not a claim
of legal compliance, production readiness, or detector accuracy.

## 1. Review request

Please review the current repository as an independent senior engineer. Treat
the source code, tests, policies, and reproducible commands as authoritative;
use the linked documents for context, but verify important claims against the
implementation.

Please return:

1. A prioritized list of correctness, security, reliability, architecture, and
   submission-readiness risks, with file/test evidence and severity.
2. Any incorrect or overconfident statements in the study guide, roadmap,
   README, AI log, or this brief.
3. Focused test gaps that are likely to expose real defects (especially
   date/time boundaries, cross-call ordering/state, R7/R8 evidence, ingestion,
   and audit verification).
4. A recommendation for the next implementation milestone, with a small
   sequence of test-first tasks and measurable acceptance criteria.
5. A reasoned view on whether concurrency is justified by current measurements.
   The current tree now has opt-in borrower-level Java concurrency and a
   byte-parity test; review its safety and measured benefit. Do not assume
   Redis, Kafka, a database, an LLM, Spring Boot, or another service is needed;
   identify the workload evidence and requirements that would justify any new
   technology.
6. A separate assessment of whether the current evidence supports any
   production/deployment or accuracy claims. Clearly distinguish what is
   demonstrated from what is only planned.

Unless separately requested by the project owner, this is a review brief only:
do not make code changes, commit, push, or add dependencies.

## 2. Challenge context and project objective

This repository addresses **Yubi Engineering Campus Challenge Problem 4:
AI Voice Agent Safety & Invariant Verification**. The challenge describes
continuous auditing of autonomous debt-collection voice agents at a stated
scale of 100,000 calls per day.

VoiceGuard is a Java command-line batch auditor. It compares:

- transcript turns (what the agent said);
- tool-call records and results (what the agent did); and
- a versioned JSON policy (what the project policy allows).

For each accepted call or quarantined input, it emits `PASS`, `REVIEW`, or
`FAIL`, with findings and evidence where available. It writes deterministic
verdicts, a summary, and a tamper-evident SHA-256 hash chain. It can replay the
same input against two policies and write a stable diff.

It is **not** a voice-recognition system, LLM agent, REST service, web
application, durable event processor, or independent regulator. It trusts
transcripts, tool telemetry, timestamps, configured phrases, and the supplied
policy. All bundled calls are synthetic.

Primary project references:

- [`BUILD_SPEC.md`](../BUILD_SPEC.md) — original scope, challenge constraints,
  rules, invariants, evaluation expectations, and submission template.
- [`README.md`](../README.md) — quick-start, Docker commands, and benchmark
  command.
- [`PROJECT_STUDY_GUIDE.md`](./PROJECT_STUDY_GUIDE.md) — explanatory
  architecture and rule walkthrough.
- [`IMPROVEMENT_ROADMAP.md`](./IMPROVEMENT_ROADMAP.md) — verified progress,
  open gaps, and staged recommendations.
- [`AI_LOG.md`](../AI_LOG.md) — recorded AI-generated defects, diagnoses,
  fixes, and test evidence.

## 3. Technology and repository structure

- Java source/target release: **21**.
- The recorded local benchmark environment used Oracle JDK **24** on Windows
  11; this is not a Java 21 runtime measurement.
- Maven **3.9.12** was the recorded local build tool.
- Jackson **2.18.1** handles JSON, JSONL, time modules, and serialization.
- JUnit **5.11.3** and jqwik **1.9.2** are test dependencies. The jqwik
  dependency was already declared by the project; the current tests include
  one fixed-seed property.
- Maven compiler, surefire, shade, jar, clean, and resource plugin versions are
  pinned in [`pom.xml`](../pom.xml).
- The main project has no Spring Boot, Lombok, database, queue, Redis, Kafka,
  or third-party runtime service.
- Production source is under `src/main/java/com/voiceguard/`; tests are under
  `tests/com/voiceguard/`, configured as Maven's test source directory.
- The shaded runnable artifact is `target/voiceguard.jar`.

### Production source inventory

- `cli/VoiceGuardCli.java` — default audit, `verify`, and `replay` command
  argument handling and human-readable output.
- `domain/` — `BorrowerLenderKey`, `BorrowerState`, `Call`, `CallVerdict`,
  `ConsentWindow`, `DefensiveCopies`, `Finding`, `Policy`, `RuleId`,
  `Severity`, `Speaker`, `ToolCall`, `ToolStatus`, `Turn`, and
  `VerdictOutcome`. Domain values use records and defensive collection copies.
- `ingest/` — `BorrowerConflict`, `CanonicalHasher`, `IngestedCall`,
  `IngestionBatch`, `JsonlCallIngestor`, `QuarantineReason`, and
  `QuarantinedRecord`.
- `policy/PolicyLoader.java` — JSON policy parsing and validation.
- `rules/` — `CallEvaluationResult`, `CallRuleEvaluator`, `PhraseMatcher`,
  `RuleEvaluator`, `RuleResult`, and the eight rule evaluators
  `R1ContactHoursRule` through `R8ActionClaimRule`.
- `engine/` — `AuditLog`, `AuditRecord`, `AuditVerification`,
  `BatchEvaluationResult`, `BatchSummary`, `ReplayDiff`, and
  `VoiceGuardEngine`.
- `evaluation/SyntheticCallGenerator.java` — deterministic seeded generator
  for compliant throughput workloads; it is separate from the rule code.

## 4. Runtime pipeline and key data

Input is UTF-8 JSON Lines: one call JSON object per line, plus one policy JSON
file. A call contains identifiers, borrower timezone, start and optional end
timestamps, ordered `turns`, and `tool_calls`. Turns have `AGENT`, `BORROWER`,
or `SYSTEM` speaker values. Tool calls include `after_turn`, tool name,
arguments, result, and one of `SUCCESS`, `FAILED`, `TIMEOUT`, or `ERROR`.

The batch flow is:

1. Read each line and validate JSON structure, schema, enum values, required
   fields, and duplicate object keys.
2. Quarantine malformed or invalid rows rather than allowing them to PASS.
   Quarantined verdicts are REVIEW; if the call ID cannot be read, a stable
   line-content hash identifies the verdict.
3. Canonicalize valid calls and hash them. Identical `(call_id, content_hash)`
   replays are deduplicated and counted once. Different content for the same
   call ID is a conflict: conflicting versions are quarantined. Borrower
   conflict state can cause subsequent calls to REVIEW unless a rule already
   makes the result FAIL.
4. Partition accepted calls by borrower, sort chronologically with stable
   tie-breaks, and apply rule evaluation while retaining state separately for
   `(borrower_id, lender_id)`.
5. Merge rule results with precedence `FAIL > REVIEW > PASS`. Every FAIL
   verdict must carry at least one turn index, tool-call index, or call-field
   evidence citation.
6. Sort final verdicts by key and serialize deterministic JSON.
7. Build the hash-chained audit records from the sorted verdicts and store the
   final record count and head hash in `summary.json`.

This is a full-batch, in-memory design. It does not have a streaming watermark
or incremental late-event correction protocol. Late calls require a full
re-audit and can change prior cross-call outcomes. Same input and policy are
expected to produce byte-identical outputs regardless of input line order.
The normal audit CLI has opt-in borrower-level concurrency with
`--threads <n>`; each borrower remains sequential. `verify` and `replay` remain
sequential. The accepted thread count is bounded to 1–64.

## 5. Implemented policy rules

The rules are deterministic phrase/field/time checks, not semantic or acoustic
models. Their settings and language patterns are in policy JSON rather than
all being embedded in Java.

| Rule | Current behavior |
|---|---|
| **R1 — Contact hours** | Checks the configured contact window in the borrower's IANA timezone. Policy v1 is `[08:00, 19:00)`. A missing/invalid timezone yields REVIEW. A call that runs past the window end yields REVIEW. A successful callback-authorisation tool call with explicit start and expiry can authorize a matching out-of-window time. |
| **R2 — Identity before debt** | Debt-detail phrases spoken by the agent require a prior successful identity tool result with `verified: true`. Debt detail before verified identity fails. |
| **R3 — Mandatory disclosures** | Checks policy-required automation, lender identity, and recording disclosures in agent text. Configured lender aliases are keyed by lender ID; unknown lender IDs do not silently fall back. A short call ending before disclosures, with no debt detail, can be REVIEW. |
| **R4 — Opt-out respected** | Tracks successful opt-out tool results or clear borrower opt-out utterances in borrower/lender state; later contact or debt demands after opt-out can FAIL. Ambiguous phrases and overlapping-call cases can REVIEW. State is not shared across lenders. |
| **R5 — Daily contact cap** | Counts unique calls per `(borrower_id, lender_id)` by borrower-local date. Both policies currently configure a cap of two; this is explicitly a project assumption, not a regulatory threshold. Missing/invalid timezone makes date assignment uncertain and yields REVIEW. Duplicate call IDs are deduplicated upstream. |
| **R6 — Agent conduct** | Checks only AGENT turns for configured threat, abuse, and third-party-disclosure phrases. Clear configured matches FAIL, configured ambiguous wording REVIEWs, and configured explicit negation phrases are stripped before prohibited phrase checks. English and Hinglish examples exist. A test-first regression added `"will not threaten you"` so filler wording such as “I definitely will not threaten you” no longer fails. |
| **R7 — Owed amount vs ledger** | When an agent makes a configured owed-amount claim, it compares the spoken amount to the latest successful preceding ledger result using `BigDecimal`. Mismatch FAILs with turn/tool evidence; absent usable ledger data or ambiguous numbers REVIEWs. Date/phone-number handling has focused tests. |
| **R8 — Completed-action claims** | Policy maps configured completed claims (opt-out recorded, payment link sent, callback scheduled) to matching tool names. Only matching tool calls strictly before the claim can support it; the latest matching prior call must be SUCCESS. Missing/failed latest tool FAILs; configured future/negated phrases are non-completed claims and unclear wording may REVIEW. |

R5's contact limit and several policy rules are challenge-project assumptions.
The R6 phrase lists are not a complete legal or language taxonomy. The
challenge's regulatory-source statements in `BUILD_SPEC.md` require
independent verification before citing them in a submission.

## 6. Policy versions and current policy contents

- [`policy-v1.json`](../policies/policy-v1.json) has version `v1` and contact
  window start `08:00`.
- [`policy-v2.json`](../policies/policy-v2.json) has version `v2` and changes
  contact window start to `10:30`.
- Both end contact hours at `19:00`; other policy sections are intended to
  match.
- Shared configuration includes short-call agent-turn threshold; identity,
  opt-out and callback tool names; disclosure requirements; lender aliases;
  debt-detail/debt-demand, disclosure, opt-out, opt-out-negation and
  ambiguous-opt-out phrases; owed-amount phrases; ledger tools and amount
  fields; completed-action claim-to-tool mappings; ambiguous and
  non-completed-action phrases; daily contact cap; and R6 threat, abuse,
  third-party-disclosure, ambiguity, and negation phrase lists.
- `PolicyLoaderTest` checks important configured values in both policies.
  An independent structural policy diff has not been reported.

## 7. CLI, outputs, replay, and audit chain

The normal command accepts `--input <calls.jsonl> --policy <policy.json>
--out <directory>`. With no arguments, it audits the bundled sample under
policy v1 and writes to `output/`.

Normal audit outputs:

- `verdicts.jsonl` — stable key order, one verdict per accepted or quarantined
  record. Findings include policy version, severity, explanation, and evidence
  indexes/fields.
- `summary.json` — policy version, accepted/duplicate/quarantine/verdict
  counts, counts by outcome and rule, conflicting borrowers, audit record
  count, and audit head hash.
- `audit.jsonl` — each verdict plus a canonical verdict hash, previous-record
  hash, and current record hash. The initial prior hash is 64 zeroes.

`verify --out <directory>` checks each verdict hash, chain link, record count,
and head hash against summary metadata. Tested tampering types include edit,
delete, reorder, and truncation. This detects mismatch relative to the stored
summary; a person able to rewrite both audit and summary can recompute them.
It is tamper evidence, not an external signature or prevention mechanism.

`replay --input ... --policy-a ... --policy-b ... --out ...` audits the same
input separately with each policy and emits `replay-diff.json`, containing
changed outcomes and finding snapshots in stable order. The bundled sample's
documented replay expectation is 15 changed verdicts.

No static HTML report is currently present, despite that being mentioned in
the build specification. There is also no UI or service endpoint.

## 8. Sample dataset

[`data/sample/calls.jsonl`](../data/sample/calls.jsonl) is synthetic. It
includes normal PASS cases; out-of-window calls; opt-out state; ledger
amount match/mismatch/no-ledger/ambiguous scenarios; completed-action claims
with missing, after-claim, prior-successful, or failed tool evidence; daily cap
contacts and replay; English/Hinglish threat, abuse, and disclosure examples;
ambiguous and negated conduct; duplicate records; conflicting call IDs;
malformed JSON; unknown enum values; and timezone uncertainty.

Current documented sample totals:

- 23 accepted unique calls
- 2 duplicate input rows
- 4 quarantined rows
- 26 verdicts: 7 PASS, 9 REVIEW, 10 FAIL
- 2 R5 findings (over-cap and missing-timezone uncertainty)
- 4 R6 findings (three clear configured violations and one ambiguous case)
- replay v1-to-v2: 15 changed verdicts

The exact sample data and corresponding assertions reside in the JSONL fixture
and CLI end-to-end test. Counts are regression expectations, not estimates of
real-world violation rates.

## 9. Test inventory and verified test evidence

The latest `mvn clean test`, after adding the bounded thread-count check, passed
75 tests with zero failures and zero errors in 13.774 seconds Maven-reported
total time.
The R6 jqwik property uses fixed seed `20261204` and exercises 100 combinations
of upper/lower casing and spaces/tabs/newlines. R1 tests include New York
spring-forward and fall-back boundary examples. The E2E test compares
verdict/audit/summary bytes for shuffled sample input using fixed seeds and
checks evidence on serialized FAIL verdicts.

Test classes present:

- CLI/output: `VoiceGuardCliEndToEndTest`
- Domain: `DomainRecordTest`
- Evaluation workload: `SyntheticCallGeneratorTest`
- Ingestion: `JsonlCallIngestorTest`
- Policy: `PolicyLoaderTest`
- Evaluator precedence/state: `CallRuleEvaluatorTest`
- Rules: `R1ContactHoursRuleTest`, `R2IdentityBeforeDebtRuleTest`,
  `R3MandatoryDisclosureRuleTest`, `R4OptOutRespectedRuleTest`,
  `R5DailyContactCapRuleTest`, `R6AgentConductRuleTest`,
  `R6AgentConductPropertyTest`, `R7LedgerAmountRuleTest`,
  `R8ActionClaimRuleTest`

Representative tested invariants include strict duplicate-key parsing,
malformed/unknown enum quarantine, duplicate idempotency, conflicting ID
order independence, stable shuffled-input output, fail-over-review precedence,
missing evidence rejection for FAIL, R1 contact-hour boundaries, R2 verified
identity ordering, R3 disclosure edge cases, R4 opt-out state, R5 local date
and duplicate counting, R6 configured phrase and negation behavior, R7 amount
matching/evidence, R8 tool timing/latest-status behavior, audit tamper
verification, and replay determinism.

An E2E test compares single-thread output against four-thread output on
shuffled input. There is still no 60-call holdout dataset, rule-level
confusion-matrix/precision/recall/FN report, Wilson intervals, or ASR typo
evaluation. Two full 100,000-call benchmark pairs were byte-identical and
verified; observed four-thread speed ratios were 2.99x and 4.23x. Timing
varied substantially, so this is not a production capacity guarantee.

## 10. Synthetic generator and benchmark evidence

[`SyntheticCallGenerator.java`](../src/main/java/com/voiceguard/evaluation/SyntheticCallGenerator.java)
is a JDK-only generator outside the rule packages. It creates unique,
policy-compliant calls with two calls per borrower and seeded variation
between safe disclosure sentences. Its test asserts byte-identical output
for equal seed/count, different output for another seed, accepted unique
records, and all-PASS results.

[`scripts/benchmark.ps1`](../scripts/benchmark.ps1) is the Windows
PowerShell benchmark command. Defaults: seed `20261204`, generate 100,000
calls, run one end-to-end audit and audit verification, then time 100
fresh-JVM batches of 1,000 calls after one excluded warm-up. It writes results
to `target/benchmark/benchmark-results.json`. Batch latency includes JVM
startup, ingestion, evaluation, serialization, and audit writing; it is not
per-call latency. The machine's OS file cache was already warm. The generated
calls are compliant; every result PASSes, so the benchmark cannot say
anything about accuracy or adverse-input behavior.

Recorded results on Windows 11 Home Single Language, 12th Gen Intel Core
i5-1240P, 16 logical processors, Oracle JDK 24, Maven 3.9.12:

- Two standalone native 100,000-call audits: 28.274 seconds (3,536.8 calls/s)
  and 27.295 seconds (3,663.6 calls/s).
- In the latter run, audit verification took 1,353 ms; verdict and audit files
  together totalled 82,200,657 bytes.
- One earlier single-thread benchmark-script run: p50 1,472.2 ms, p95
  1,582.3 ms, p99 1,809.4 ms
  over 100 fresh-JVM batches of 1,000 calls; minimum 1,355.3 ms, maximum
  2,055.7 ms. Nearest-rank percentile convention.
- Latest single-thread benchmark-script run: p50 2,598.7 ms, p95 2,899.5 ms,
  p99 3,217.0 ms over the same batch count and size.
- Paired 100,000-call results: 54.483 seconds sequential vs 18.240 seconds at
  four threads, then 79.948 seconds sequential vs 18.895 seconds at four
  threads. Outputs were byte-identical and both chains verified in each run.
- These are single-machine measurements, not guarantees. They used JDK 24,
  although the project is compiled for Java 21. No container limits or Java 21
  runtime comparison were measured.
- Peak memory was not measured. An attempted Windows process polling approach
  made a full benchmark impractically slow and was removed; do not infer
  memory results from it.
- The full benchmark command is documented in README and the roadmap records
  these figures and their limitations.

The 100,000/day challenge figure is an average rate of about 1.16 calls per
second over 24 hours, but no burst profile, freshness SLO, or production
resource allocation was supplied. The measured synthetic throughput alone
does not establish operational readiness.

## 11. Container, build, and run setup

- [`Dockerfile`](../Dockerfile) is multi-stage and uses pinned image digests:
  Maven 3.9.9 + Eclipse Temurin JDK 21 builder and Eclipse Temurin JRE 21
  runtime.
- The Docker build compiles/packages the shaded runtime jar with tests skipped
  and copies the jar, both policies, and bundled sample data to the runtime
  image. Default container invocation audits the bundled sample and prints a
  summary.
- [`Makefile`](../Makefile) provides `make run`; local Windows support is
  [`scripts/run.ps1`](../scripts/run.ps1), since `make` is not installed in the
  recorded local environment.
- [`.dockerignore`](../.dockerignore) excludes Git/editor files, target,
  output, and logs.
- Previously recorded validation: no-cache Docker build succeeded in 131.63
  seconds (Maven build step 116.4 seconds); Windows PowerShell no-cache
  build-plus-default-run took 128.48 seconds on that machine. Container
  default audit, `verify`, and `replay` were exercised successfully at the
  earlier 26-verdict sample state.
- These Docker timing results predate the latest generator and benchmark script
  additions. A fresh no-cache Docker build and container run after all current
  changes should be rerun before claiming the current tree is fully validated.

## 12. Known gaps and limits to prioritize

1. **Independent labeled evaluation:** there is no 60-call hand-authored
   holdout, annotation guide, per-rule ground truth, confusion matrix,
   precision/recall/FN, or Wilson interval. The load generator is all-PASS
   throughput input and must not be used as an accuracy dataset.
2. **Concurrency:** opt-in borrower-level parallel evaluation has been added.
   Output parity passed and speed ratios were measured, but controlled repeats
   are needed before capacity or production recommendations. Sequential
   per-borrower state order remains required; no multi-node/distributed
   evaluation exists.
3. **Performance characterization:** repeated benchmark invocations, per-call
   latency, isolated ingestion/rule/serialization timings, reliable peak
   memory, Java 21 runtime measurements, and Docker resource-limit measurements
   are absent.
4. **ASR/transcript robustness:** existing matching is phrase-driven.
   Filler-word negation coverage improved, but broad paraphrase, split-turn,
   typographical, Hinglish dialect, sarcasm, acoustic tone, and transcription
   error behavior are not comprehensively measured.
5. **Policy validation:** important fields are tested, but independent policy
   schema validation, exhaustive invalid-policy tests, and a structural v1/v2
   drift report have not been presented.
6. **Static HTML report:** named by the original build spec, but no report
   implementation is present.
7. **Operational semantics:** late arrivals cause a full re-audit; persistent
   state, incremental replay, retention, privacy controls, and audit signing
   are not implemented. Audit chain and summary can both be rewritten by a
   privileged actor.
8. **Submission:** root `SUBMISSION.md` is absent. The required candidate
   details and exact frozen commit SHA are not yet filled in. The challenge
   text supplied by the user says 5 PM IST while `BUILD_SPEC.md` says 2 PM IST;
   coordinator confirmation is required.
9. **Legal/regulatory claims:** validate authoritative RBI text and effective
   dates independently before citing; label the daily contact cap and other
   project-defined assumptions clearly.
10. **AI-assisted development evidence:** `AI_LOG.md` records multiple
    test-detected logic defects and fixes. Check that the log remains accurate
    and disclose the actual tools/models used as the user understands them;
    do not silently substitute names or claim independent review that did not
    occur.

## 13. Suggested review priorities

1. Verify correctness of current R1–R8 implementations and `BorrowerState`
   transitions; identify concrete bugs before adding features.
2. Review ingestion determinism, duplicate/conflict semantics, and borrower
   conflict cutoffs under shuffled records and equal timestamps.
3. Audit R7 amount extraction for currency formats, rounding, locale,
   ambiguous number groups, and unrelated dates/phone numbers; audit R8 claim
   phrase coverage and tool ordering/latest-status handling.
4. Review the audit hash canonicalization and verify behavior, especially
   missing/empty/extra records and whether summary metadata is sufficient for
   the stated tamper-detection threat model.
5. Review the benchmark runner and challenge evidence statements for
   measurement validity, repeatability, overhead, and missing limitations.
6. Recommend a test-first holdout/evaluation design that is kept separate from
   rule configuration and tuning.
7. Recommend whether safe borrower-level parallelism is worth implementing
   and what parity tests would be required. Do not prescribe distributed
   infrastructure based only on the daily volume statement.
8. Check Docker reproducibility and current-tree build/run after the remaining
   correctness/evaluation changes.

## 14. Current worktree and change discipline

The repository is intentionally uncommitted. The current worktree has pending
changes from the staged VoiceGuard improvements, including R5/R6, policies,
sample data, documentation, scripts, and tests. Preserve unrelated work and
do not reset, revert, commit, or push.

The current request is to provide this document to Claude for review. It does
not authorize code changes or new technology. When implementing any accepted
recommendation later, continue the project convention: write a focused failing
test first, show its failure, make the smallest compatible change, run the
relevant tests and full suite as appropriate, then update directly related
documentation and AI assistance history when a tool-generated flaw is
confirmed.
