# VoiceGuard Project Study Guide

This guide explains what VoiceGuard does, how a call moves through the system,
how the rules interact, and how to run and test the project. It describes the
current implementation; it is not a claim that the rules guarantee legal
compliance or production accuracy.

## 1. The project in one minute

VoiceGuard is an offline Java application that audits synthetic debt-collection
voice-agent call records. For each call, it compares:

1. **What the agent said** in transcript turns.
2. **What the agent did** in tool-call records and their results.
3. **What the configured policy allows** in a versioned JSON policy.

It emits a deterministic verdict for each accepted call or quarantined input:
`PASS`, `REVIEW`, or `FAIL`. Findings cite transcript turns, tool calls, or
call fields so a reviewer can see why a result was produced. It also writes a
summary and a hash-chained audit file. Replay runs the same inputs under two
policy versions and reports the changed verdicts and findings.

The current implementation is a command-line batch auditor. It does not call
an LLM, provide a REST service, or include a web UI. The included sample data
is synthetic.

## 2. Technology and repository map

- **Java 21** language target, built with Maven.
- **Jackson** reads JSON/JSONL, parses time values, and serializes outputs.
- **JUnit 5** tests live in `tests/`; Maven is configured to use that directory.
- **Docker** builds with a pinned JDK 21 Maven image and runs on a pinned JRE 21
  image.
- There is no Spring Boot, Lombok, database, network service, or API key needed
  for the normal audit.

Important project areas:

| Path | Responsibility |
|---|---|
| [`src/main/java/com/voiceguard/cli/`](../src/main/java/com/voiceguard/cli/) | CLI argument parsing and user-facing output |
| [`src/main/java/com/voiceguard/domain/`](../src/main/java/com/voiceguard/domain/) | Immutable records for calls, policies, findings, verdicts, and borrower state |
| [`src/main/java/com/voiceguard/ingest/`](../src/main/java/com/voiceguard/ingest/) | JSONL validation, hashing, deduplication, and quarantine |
| [`src/main/java/com/voiceguard/policy/`](../src/main/java/com/voiceguard/policy/) | Versioned policy loading |
| [`src/main/java/com/voiceguard/rules/`](../src/main/java/com/voiceguard/rules/) | Deterministic compliance rules R1–R9 |
| [`src/main/java/com/voiceguard/engine/`](../src/main/java/com/voiceguard/engine/) | Batch orchestration, outputs, audit verification, and replay |
| [`src/main/java/com/voiceguard/reporting/`](../src/main/java/com/voiceguard/reporting/) | Self-contained HTML report rendering |
| [`policies/`](../policies/) | Policy v1 and v2 JSON files |
| [`data/sample/calls.jsonl`](../data/sample/calls.jsonl) | Synthetic calls, duplicates, conflicts, and malformed examples |
| [`data/holdout/`](../data/holdout/) | 60-call synthetic development set and non-PASS labels (legacy path) |
| [`tests/`](../tests/) | Unit, rule, ingestion, policy, and CLI end-to-end tests |
| [`Dockerfile`](../Dockerfile), [`Makefile`](../Makefile) | Container build and one-command sample run |

## 3. The data model

The key record types are:

- **Call** — call ID, borrower ID, lender ID, borrower timezone, start/end
  timestamps, transcript turns, and tool calls.
- **Turn** — a numbered transcript utterance with a speaker:
  `AGENT`, `BORROWER`, or `SYSTEM`.
- **ToolCall** — the `after_turn` position, tool name, arguments, result, and
  status (`SUCCESS`, `FAILED`, `TIMEOUT`, or `ERROR`). A successful status alone
  is not enough for some rules; the result contents can matter too.
- **Policy** — a versioned set of thresholds, phrase lists, tool names, lender
  aliases, and required disclosures.
- **BorrowerState** — cross-call state scoped to a
  `(borrower_id, lender_id)` pair. It tracks opt-out, callback authorization,
  and daily contact IDs.
- **Finding** — rule ID, policy version, severity, explanation, and evidence
  turn indexes, tool-call indexes, and/or call-field names.
- **CallVerdict** — identifies the call (or quarantined line), final outcome,
  findings, and review reasons.

The domain records defensively copy their collections. This avoids rule
evaluation accidentally mutating the input call or policy.

## 4. End-to-end processing

```text
calls.jsonl + policy.json
          |
          v
  Parse and validate each line
          |
          +--> invalid / conflicting input --> quarantine verdict (REVIEW)
          |
          +--> identical repeated call ID + content --> count duplicate once
          |
          v
  Sort accepted calls by borrower and call start time
          |
          v
  Evaluate each call in sequence with per-borrower/lender state
          |
          v
  Merge findings and outcomes (FAIL > REVIEW > PASS)
          |
          v
  Sort verdicts by key; write verdicts, summary, and audit chain
```

### Ingestion and deterministic ordering

`JsonlCallIngestor` reads UTF-8 JSON Lines. It rejects malformed records,
unknown speaker/status values, duplicate JSON object keys, and invalid
required fields into quarantine rather than allowing them to pass. Empty input
lines are ignored.

The ingestor hashes canonical call content. Repeated records with the same
`call_id` and same content hash are idempotent duplicates: the call is
evaluated once and the additional rows increment `duplicate_count`. Different
content under the same `call_id` is a conflict: the conflicting versions are
quarantined and get a REVIEW verdict. A borrower with a conflict can cause
later calls to receive REVIEW, unless a rule already makes the call FAIL.

Accepted calls are sorted by borrower ID, start instant, and call ID. The
engine then processes each borrower chronologically and retains separate state
for each lender. Verdicts are finally sorted by key. These stable steps make
the results independent of JSONL input order.

This is a full-batch design, not a streaming processor: there are no watermarks
or incremental state updates for late arrivals. Include late-arriving calls in
the next complete input batch and rerun the audit; because earlier calls can
change cross-call state, prior verdicts may be recomputed.

The normal audit CLI accepts `--threads <n>` to evaluate borrower partitions
concurrently. Calls within one borrower partition still run chronologically
with their own lender-scoped state, and final verdict sorting preserves stable
serialization. The default is one thread; accepted values are 1–64. `verify`
and `replay` currently use sequential evaluation.

### Rule evaluation and verdict precedence

`CallRuleEvaluator` runs R1 through R9 for each accepted call. Each rule returns
an outcome, findings, review reasons, and the next borrower state. The rules
are deterministic and work locally on the transcript, tool calls, state, and
policy.

Outcome precedence is:

```text
FAIL > REVIEW > PASS
```

So a missing timezone may produce a REVIEW finding, but an independent
high-confidence violation still makes the final call FAIL. A FAIL must cite at
least one evidence turn, tool call, or call field.

## 5. Rules reference

| Rule | What it checks | Typical result |
|---|---|---|
| **R1 — Contact hours** | Call start is within the policy window in the borrower's IANA timezone. A prior successful callback authorization can permit a call outside the window. | Outside hours: FAIL; missing/invalid timezone or a call running past the window end: REVIEW. |
| **R2 — Identity before debt** | A successful identity tool result with `verified: true` must precede agent debt details. | Debt details spoken before verification: FAIL. |
| **R3 — Mandatory disclosures** | Required automation, lender, and recording disclosures must appear in agent turns. The lender ID must have configured aliases. | Missing disclosure: generally FAIL; short call ending before disclosures with no debt detail: REVIEW; unknown lender: REVIEW. |
| **R4 — Opt-out respected** | A clear borrower opt-out or successful opt-out tool call sets state for that borrower/lender. Later contact or debt demands after opt-out are checked; ambiguity is sent to review. | Contact after opt-out or debt demand after opt-out: FAIL; overlapping/ambiguous cases: REVIEW. |
| **R5 — Daily contact cap** | Counts distinct calls per borrower/lender and local calendar date, using `borrower_timezone`. | Above the configured cap: FAIL; date cannot be determined: REVIEW. |
| **R6 — Agent conduct** | Combines policy terms for actors, harm verbs/targets, third parties/disclosure verbs, and insults in AGENT turns. | Strong signal: FAIL; incomplete, uncertain, quoted, or negated signal: REVIEW. |
| **R7 — Money amount vs ledger** | Currency amounts and numbers near configured financial context in any AGENT turn are checked against the latest preceding successful ledger result. Amounts use `BigDecimal`. | Mismatch: FAIL; no usable ledger, ambiguity, or quoted/negated mention: REVIEW. |
| **R8 — Completed-action claims** | Combines configured action objects and completion verbs with matching tool mappings. The latest matching prior call must be successful. | Missing/failed latest tool: FAIL; uncertain, quoted, or negated signal: REVIEW. |
| **R9 — Language support** | Checks every transcript turn for non-Latin script and configured supported-language markers. | Non-Latin or insufficient supported-language evidence: REVIEW. |

R1 and R6 use policy-configured terms and thresholds. R5's default daily cap
of **2 calls** is explicitly a project assumption, not a regulatory limit.
Neither the phrase lists nor the sample results should be treated as proof of
legal compliance.

### Cross-rule examples

- A call can have a valid identity check (R2) and still fail R7 if the agent
  states the wrong amount.
- A successful opt-out tool can update R4 state; that state is retained for
  later calls to the same borrower/lender, not another lender.
- A claim that a callback was scheduled (R8) needs a prior successful matching
  tool call. A tool call after the spoken claim cannot support it.
- If R5 says the daily cap was exceeded and R6 also finds abusive language,
  both findings remain attached; the final outcome is still FAIL.

## 6. Policies and policy replay

Policies are JSON configuration, not hard-coded rule thresholds. They include
the contact window, daily contact cap, disclosure requirements and phrases,
identity/opt-out/callback tools, ledger fields, completed-action mappings, and
`detection_signals` concept and language-marker lists.

- [`policy-v1.json`](../policies/policy-v1.json) starts its contact window at
  08:00.
- [`policy-v2.json`](../policies/policy-v2.json) starts it at 10:30.
- The other settings are the same in these two bundled policies.

Replay evaluates the input separately under both policies and writes
`replay-diff.json`. It lists changed outcomes and finding snapshots in stable
call-key order. The current sample produces 15 changed verdicts because the
contact-window change affects existing calls and the eight new R5/R6 sample
calls all start before 10:30.

## 7. Outputs and audit integrity

A normal audit writes three files into the output directory:

- **`verdicts.jsonl`** — one stable JSON record per verdict, sorted by key.
  Quarantined inputs are represented as REVIEW; unreadable call IDs use a
  stable line hash as the verdict key.
- **`summary.json`** — policy version, accepted-call/duplicate/quarantine
  counts, verdict totals, rule finding counts, and audit record count/head hash.
- **`audit.jsonl`** — verdicts wrapped in a deterministic SHA-256 chain. Each
  record includes the previous hash, a canonical hash of the verdict, and its
  record hash. The initial previous hash is 64 zeroes.

The `report` command reads `verdicts.jsonl` and the original calls JSONL, then
writes one self-contained `report.html` with findings and source transcripts.
All transcript, finding, and verdict text is HTML-escaped. `make run` runs this
command after the bundled-sample audit.

`verify` checks each verdict hash and chain link, then checks the record count
and final head hash against `summary.json`. It detects edits, deletions,
reordering, and truncation relative to that summary. It is tamper detection,
not tamper prevention: an attacker able to rewrite both the audit file and
summary can recompute them.

## 8. Running the project

### Run the complete test suite

```powershell
mvn clean test
```

Tests live under `tests/`. The latest `mvn clean test` run passed 92 tests with
zero failures, including language, concept-signal, money, and HTML-escaping cases.

### Repeatable throughput benchmark

On Windows PowerShell, run [`scripts/benchmark.ps1`](../scripts/benchmark.ps1).
By default it builds the jar, generates 100,000 seeded policy-compliant calls,
times single-thread and four-thread complete audits and verifies both audit
chains, compares all output files byte-for-byte, then executes 100 fresh-JVM
single-thread batches of 1,000 calls each (after one excluded warm-up). Results
are written to `target/benchmark/benchmark-results.json`. Batch percentiles
include JVM startup, ingestion, evaluation, serialization, and audit writing;
they are not per-call latencies. The generated inputs contain no known
violations, so these measurements say nothing about detector accuracy.

### Evaluate the labeled development set

The CLI command `evaluate` uses `data/holdout/calls.jsonl` and
`data/holdout/labels.csv` by default, or accepts explicit `--input`, `--labels`,
`--policy`, and `--out` paths. It writes `evaluation-report.json` with
per-rule TP/FP/FN/TN, precision, recall, 95% Wilson intervals, and separate
REVIEW counts. Missing call/rule labels mean expected PASS. Expected REVIEW
labels are excluded from binary confusion counts; actual REVIEW predictions
are reported separately. A zero denominator is `n/a`. Invalid labels or
quarantined calls are reported as schema errors, and the command exits 2
without changing the input files.

The development set contains 60 synthetic calls and 45 non-PASS label rows and
remains at the historical `data/holdout/` path for compatibility. It was
AI-generated in this repository session with repository context, so it is not
hand-written, independent, or blind. Before the R7 fix, the evaluation exposed
R2/R7 misses on an ASR-typo amount claim (`h-058`), an R4 REVIEW miss on an
opt-out paraphrase (`h-047`), and an unexpected R7 REVIEW on `h-031`. After the
fix, `h-031` has no R7 finding and R7 `review_on_expected_pass` changes from 1
to 0; binary confusion counts are unchanged. No phrases were added for
`h-047` or `h-058`. Preserve the original metrics as the before baseline; these
development-set results are not production-accuracy evidence.

### Peak memory measurement

[`scripts/measure-memory.ps1`](../scripts/measure-memory.ps1) generates
100,000 seeded compliant calls and samples the actual Java child process's
Windows `WorkingSet64` and `PrivateMemorySize64` every 20 ms while the audit
runs. On the recorded Windows 11 / JDK 24 / i5-1240P environment, the run took
34.981 seconds and observed peaks of 1,001.48 MiB working set and 1,075.59 MiB
private bytes. Sampling may miss brief peaks and excludes Docker overhead.

### Run with Docker

From the repository root in PowerShell:

```powershell
make run
```

Or build and run explicitly:

```powershell
docker build -t voiceguard:local .
New-Item -ItemType Directory -Force output | Out-Null
$output = (Resolve-Path .\output).Path
docker run --rm --mount "type=bind,source=$output,target=/app/output" voiceguard:local
```

The image's default command audits the bundled sample with policy v1. The
container prints the summary to stdout and writes files to the mounted output
directory. The equivalent explicit invocation is:

```powershell
docker run --rm --mount "type=bind,source=$output,target=/app/output" voiceguard:local `
  --input /app/data/sample/calls.jsonl `
  --policy /app/policies/policy-v1.json `
  --out /app/output
```

Verify the last output:

```powershell
docker run --rm --mount "type=bind,source=$output,target=/app/output" voiceguard:local `
  verify --out /app/output
```

Replay with both bundled policies:

```powershell
docker run --rm --mount "type=bind,source=$output,target=/app/output" voiceguard:local `
  replay --input /app/data/sample/calls.jsonl `
  --policy-a /app/policies/policy-v1.json `
  --policy-b /app/policies/policy-v2.json `
  --out /app/output
```

The Dockerfile compiles against Java 21 and uses a Java 21 JRE runtime. Image
references are pinned by digest. `make run` builds the image and mounts the
repository's `output/` directory.

## 9. Reading the sample data and results

The sample is intentionally synthetic and combines ordinary cases with
adversarial and malformed inputs:

- `call-001` appears twice with identical content: ingestion evaluates one and
  increments the duplicate count.
- `call-003` starts outside the contact window.
- `call-007` contains an opt-out; `call-008` is a later contact to that
  borrower/lender.
- `call-011` and `call-012` demonstrate matching and mismatching ledger
  amounts.
- `call-013` claims a payment link was sent without a tool call.
- `call-014` has its callback tool after the claim; `call-015` has the
  successful tool before the claim.
- `call-016` is repeated; `call-017` is the second unique contact and
  `call-018` exceeds the sample cap of two.
- `call-019` through `call-021` cover a threat, abuse, and third-party
  disclosure. `call-022` is ambiguous; `call-023` says, “I will not threaten
  you” and must not fail.
- Other lines exercise malformed JSON, unknown enums, and conflicting versions
  of a call ID.

The latest sample has 23 accepted unique calls, 2 duplicate rows, 4
quarantined rows, and 26 verdicts: 6 PASS, 10 REVIEW, and 10 FAIL. There are two
R5 findings: one over-cap call and one call whose missing timezone prevents
determining the borrower-local date. R6 has five findings: three clear
violations, one ambiguous phrase, and one negated threat reviewed conservatively.

On the unchanged 60-call development set, final aggregate outcomes are 20 PASS,
11 REVIEW, and 29 FAIL, compared with 23/8/29 before the concept and language
changes. One of 21 calls without non-PASS labels is reviewed (`h-024`, a
negated threat); R9 also returns six language findings, five overlapping calls
already classified non-PASS and one matching the expected REVIEW for `h-047`.
These synthetic, repository-informed results are diagnostic, not production
accuracy evidence.

For load testing, [`SyntheticCallGenerator`](../src/main/java/com/voiceguard/evaluation/SyntheticCallGenerator.java)
creates a deterministic, seeded workload of compliant synthetic calls outside
the rule implementation. It varies between safe disclosure phrasings and
assigns two calls per borrower. This can measure pipeline throughput but
cannot measure rule accuracy because it generates no violations or truth labels.
README has the reproducible 100,000-call command.

## 10. Limits and what the results mean

- The rules operate on supplied transcripts and tool-call records. They cannot
  establish that transcription, tool telemetry, or timestamps are truthful.
- Phrase matching cannot reliably recognize all languages, paraphrases,
  sarcasm, implied threats, coercive tone, or ASR errors.
- Configured English/Hinglish number words near money context are routed to
  REVIEW, not parsed or compared with the ledger; unconfigured variants can be
  missed or reviewed incorrectly.
- A phrase match is not a legal determination. Thresholds such as the daily
  cap are project assumptions.
- Batch state is in memory for the run; this project is not a durable,
  distributed contact-history service.
- The sample is synthetic and small. Passing tests demonstrates expected
  behavior for tested cases, not real-world precision or recall.
- The hash chain detects modification against the stored head/count; it does
  not prevent a privileged user from rebuilding both the chain and summary.

## 11. Suggested study sequence

1. Read this guide and the sample JSONL records.
2. Trace one normal call from ingestion through R1–R8 into a verdict.
3. Trace `call-012` to understand turn/tool evidence for an amount mismatch.
4. Compare `call-014` and `call-015` to understand R8 ordering.
5. Follow `call-016`–`call-018` through deduplication and R5 state.
6. Compare policy v1 and v2, then inspect `replay-diff.json`.
7. Run the tests and explain why each expected PASS/REVIEW/FAIL occurs.

### Quick oral-review questions

- **Why sort calls before evaluating them?** Cross-call state (opt-out and
  contact counts) depends on chronological order; sorting makes it deterministic
  even when the JSONL file is shuffled.
- **Why keep a REVIEW outcome?** Some facts, such as a missing timezone or an
  ambiguous utterance, cannot safely be classified as compliant or violating.
- **What proves an amount was actually owed?** R7 compares the agent's claim
  with the latest successful preceding ledger result, but it trusts the
  supplied tool telemetry.
- **Can the audit chain stop tampering?** No. It detects inconsistencies
  relative to the stored summary, but both can be rewritten together.
- **What is the largest limitation of R6?** It is a configured phrase detector,
  not a semantic or acoustic understanding system; wording outside its lists
  can be missed.
