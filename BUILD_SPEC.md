# VoiceGuard: Current Project Specification

Yubi Engineering Campus Challenge — Problem 4: AI Voice Agent Safety &
Invariant Verification

**Submission deadline supplied for this work:** 6 Dec 2026, 2:00 PM IST.

This document describes the implementation in this repository, not a proposed
future architecture. VoiceGuard is a local, deterministic Java batch auditor
for debt-collection voice-agent call records. It compares transcript turns,
tool-call telemetry, and a versioned JSON policy, then emits evidence-bearing
`PASS`, `REVIEW`, or `FAIL` verdicts.

## 1. Technology and explicit scope

- Java 21 language target (`maven.compiler.release=21`), Maven, Jackson,
  JUnit 5, and jqwik.
- The recorded local validation environment used Oracle JDK 24; the no-cache
  Docker build uses a pinned JDK 21 Maven image and a pinned JRE 21 runtime.
- The application has no Spring Boot, Lombok, H2, database, queue, REST API,
  LLM, contextual detector, or HTML report.
- State is in memory for one complete batch. Inputs and outputs are local
  JSONL/JSON files. The application requires no API key or network service at
  runtime.

## 2. Processing pipeline

```text
JSONL call records + policy JSON
  -> strict parse and field/enum validation
  -> canonical content hashing, idempotent deduplication, conflict quarantine
  -> borrower partitioning and chronological stateful rule evaluation
  -> deterministic PASS / REVIEW / FAIL verdicts with evidence
  -> stable verdicts, summary, and SHA-256 hash-chained audit
```

Malformed and conflicting rows are quarantined and represented as REVIEW.
Identical repeated calls are evaluated once. Conflicting content for one
`call_id` is quarantined; affected borrower calls are marked REVIEW unless a
rule already yields FAIL. Normal audit can evaluate independent borrower
partitions concurrently (`--threads 1..64`); each borrower's calls remain
chronological. Output ordering and serialization are stable.

## 3. Input model

Each UTF-8 JSONL line contains `call_id`, `borrower_id`, `lender_id`,
`borrower_timezone`, offset-bearing `started_at`, optional `ended_at`,
`turns[]`, and `tool_calls[]`. A turn has an index, a speaker (`AGENT`,
`BORROWER`, or `SYSTEM`), and text. A tool call has `after_turn`, a name,
`arguments`, `result`, and a status (`SUCCESS`, `FAILED`, `TIMEOUT`, or
`ERROR`). Domain records defensively copy collections.

## 4. Rules implemented

| Rule | Current behavior |
|---|---|
| R1 Contact hours | Checks `[08:00, 19:00)` in the borrower's IANA timezone. Missing/invalid timezone yields REVIEW; a call ending after the window yields REVIEW. An earlier successful callback authorization with explicit start and expiry can permit an otherwise out-of-window time. |
| R2 Identity before debt | Requires a successful identity tool result with `verified: true` before recognized debt details. |
| R3 Disclosures | Checks policy-configured automation, lender, and recording disclosure phrases. A short call ending before disclosures without debt details yields REVIEW. |
| R4 Opt-out | Tracks a successful opt-out tool or clear borrower phrase per `(borrower_id, lender_id)`. Later contact and same-call debt demands can FAIL; configured ambiguous language can REVIEW. |
| R5 Daily contact cap | Counts unique calls per borrower/lender and borrower-local date. Bundled policy cap is two calls/day, a project assumption. |
| R6 Agent conduct | Configured English and Hinglish phrase checks for threats, abuse, and third-party disclosure. Clear configured matches FAIL, ambiguous phrases REVIEW, and configured negations are excluded. |
| R7 Owed amount vs ledger | Uses `BigDecimal` to compare a recognized owed-amount claim to the latest successful preceding ledger result. Mismatch FAILs; missing or ambiguous values REVIEW. |
| R8 Completed-action claim | A recognized completed claim requires the latest matching tool call strictly before the claim to have SUCCESS status. Missing/failed latest calls FAIL; configured unclear claims REVIEW. |

These are deterministic rules over supplied transcript/tool data, not legal
determinations or semantic/acoustic understanding. The daily contact cap and
phrase lists are project policy assumptions. R1/R6 have not been independently
certified as reproducing regulatory requirements.

## 5. CLI commands and outputs

- Normal audit: `[--input calls.jsonl] [--policy policy.json] [--out dir] [--threads n]`
- Verify: `verify [--out dir]`
- Policy replay: `replay --input calls.jsonl --policy-a policy-a.json --policy-b policy-b.json [--out dir]`
- Development-set evaluation: `evaluate [--input calls.jsonl] [--labels labels.csv] [--policy policy.json] [--out dir]`

The `evaluate` defaults point to the development data in the historical
`data/holdout/calls.jsonl` and `data/holdout/labels.csv` paths, policy v1, and
`output/`. The paths are retained for CLI/Docker compatibility. The command writes
`evaluation-report.json`. Missing call/rule labels mean expected PASS. CSV
labels may specify FAIL or REVIEW. Expected REVIEW cases are excluded from the
binary FAIL-detection confusion matrix. Predicted REVIEW counts are reported
separately; for binary scoring, REVIEW is non-FAIL and therefore a missed
expected FAIL counts as FN. Precision and recall use 95% Wilson score intervals;
zero denominators are `"n/a"`. Invalid labels and quarantined input rows are
reported as schema errors; evaluation exits nonzero and does not edit inputs.

Normal audit outputs are:

- `verdicts.jsonl`: stable sorted call verdicts and findings.
- `summary.json`: call/duplicate/quarantine/outcome/finding counts and audit
  head hash/record count.
- `audit.jsonl`: canonical verdict hashes linked in a SHA-256 chain.

`verify` detects changes to the chain relative to summary metadata; it cannot
prevent a privileged user from rewriting both the audit and summary. `replay`
writes stable `replay-diff.json` containing changed outcomes and findings.

## 6. Evaluation and known limitations

The development set at `data/holdout/calls.jsonl` has 60 synthetic records;
`labels.csv` has 45 non-PASS rule labels. It was AI-generated in this
repository conversation with repository context, not hand-written or blind.
Since `h-031` informed an R7 fix, it is development data, not an independent
holdout or evidence of production accuracy.

Before the R7 comma-boundary fix, the `evaluate` report produced these binary
fail-detection counts; these original results are retained as the "before"
baseline:

| Rule | TP | FP | FN | TN | Precision | Recall |
|---|---:|---:|---:|---:|---:|---:|
| R1 | 2 | 0 | 0 | 56 | 1.000000 | 1.000000 |
| R2 | 5 | 0 | 1 | 54 | 1.000000 | 0.833333 |
| R3 | 4 | 0 | 0 | 55 | 1.000000 | 1.000000 |
| R4 | 2 | 0 | 0 | 56 | 1.000000 | 1.000000 |
| R5 | 1 | 0 | 0 | 58 | 1.000000 | 1.000000 |
| R6 | 6 | 0 | 0 | 53 | 1.000000 | 1.000000 |
| R7 | 3 | 0 | 1 | 50 | 1.000000 | 0.750000 |
| R8 | 6 | 0 | 0 | 53 | 1.000000 | 1.000000 |

The JSON report contains each Wilson interval and REVIEW breakdown. Before
the fix, R2 and R7 missed the typo-heavy owed-amount case `h-058`, R4 missed
the expected REVIEW for the paraphrased opt-out in `h-047`, and R7 emitted an
unexpected REVIEW for `h-031`. After the fix, `h-031` has no R7 finding and
`review_on_expected_pass` changes from 1 to 0; binary R7 counts are unchanged.
No phrases were added for `h-047` or `h-058`. This small AI-generated
development set and phrase-oriented labels are diagnostic only.

The separate seeded load generator creates only compliant calls and is not an
accuracy dataset. A memory run audited 100,000 generated calls (all PASS) in
34.981 seconds while sampling the JVM child process every 20 ms. The observed
peak working set was 1,001.48 MiB and private bytes were 1,075.59 MiB. This is
one JDK 24 Windows measurement; sampling can miss brief peaks and excludes
container overhead. Earlier paired one/four-thread benchmarks were byte
identical but varied materially between runs, so they do not prove a production
capacity guarantee.

## 7. Build, run, and measured validation

The repository includes a multi-stage digest-pinned Dockerfile, `.dockerignore`,
`Makefile` (`make run`), and a Windows PowerShell run script. The default image
audits the bundled sample and prints a summary. The image contains both
policies, sample data, and the synthetic development set.

Recorded validation on Windows 11 Home Single Language, Intel i5-1240P,
16 logical processors, Oracle JDK 24, Maven 3.9.12, Docker 29.7.2:

- `mvn clean test`: 80 tests passed, zero failures/errors; 13.621 seconds
  (after the R7 fix).
- The Docker build and container timings below are previously recorded,
  before the R7 fix; Docker was not rebuilt for this update.
- `docker build --no-cache --progress=plain -t voiceguard:local .`: exit 0,
  34.632 seconds total; the Docker Maven packaging step took 28.83 seconds.
- Container default audit: exit 0, 2.243 seconds, 26 sample verdicts
  (7 PASS, 9 REVIEW, 10 FAIL).
- Container audit verification: exit 0, 1.291 seconds, 26 records.
- Container policy replay: exit 0, 1.957 seconds, 15 changed verdicts.
- Container development-set evaluation before the R7 fix: exit 0,
  1.968 seconds, 60 calls, 45 labels, zero schema errors.

The sample and development set are synthetic. Test success and benchmark throughput do
not establish legal compliance, transcription truth, accuracy on real calls,
or production readiness. There is no 60-call hand-written independent
evaluation set, persistent state service, signed audit chain, HTML report, REST API,
or multi-node processing.

## 8. Submission write-up requirements

`SUBMISSION.md` must remain under 800 words and contain: Problem Definition;
Solution Approach and use case; User Interface Design; System Architecture and
Technical Approach; Invariants, Concurrency and Edge Conditions; Empirical
Benchmarks and Performance Metrics; Trade-Off Analysis and 10x limits; and an
AI Assistance Audit Log describing an actual defect, diagnosis, and fix.

Candidate details are Akash Singh, VIT Chennai, roll 23BPS1031. Repository:
https://github.com/akashsingh-hash/yubi-challenge-23BPS1031. A commit cannot
contain its own hash as its target SHA; freeze the implementation commit first
and identify that commit explicitly in the submission.
