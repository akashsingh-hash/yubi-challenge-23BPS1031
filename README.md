# yubi-challenge-23BPS1031
VoiceGuard: safety and invariant auditing for AI voice agents (Yubi Challenge, Problem 4)

For a walkthrough of the architecture, rules, data flow, and outputs, see the
[project study guide](docs/PROJECT_STUDY_GUIDE.md).

## Run with Docker

`make run` builds the image, audits the bundled synthetic sample calls, and writes
`verdicts.jsonl`, `summary.json`, `audit.jsonl`, and a self-contained `report.html`
to `output/`. The report escapes transcript text and prints the batch summary to stdout.
You can override the image name with `make run IMAGE=your-tag`.

On Windows with PowerShell and Docker installed, the equivalent one-command
build-and-run is:

```powershell
.\scripts\run.ps1
```

Use `.\scripts\run.ps1 -NoCache` to verify a clean Docker build. The script
accepts `-Image your-tag` to choose another local image tag.

Equivalent commands in PowerShell:

```powershell
docker build -t voiceguard:local .
New-Item -ItemType Directory -Force output | Out-Null
$output = (Resolve-Path .\output).Path
docker run --rm --mount "type=bind,source=$output,target=/app/output" voiceguard:local `
  --input /app/data/sample/calls.jsonl `
  --policy /app/policies/policy-v1.json `
  --out /app/output
```

To supply different inputs, mount their directory into the container and pass paths
inside that mount:

```powershell
docker run --rm --mount "type=bind,source=$((Resolve-Path .\input).Path),target=/input,readonly" `
  --mount "type=bind,source=$((Resolve-Path .\output).Path),target=/output" `
  voiceguard:local --input /input/calls.jsonl --policy /input/policy.json --out /output
```

For the normal audit command, `--threads <n>` optionally evaluates independent
borrower partitions concurrently; calls for the same borrower remain
chronological. The default is one thread, and the accepted range is 1–64. For
example, add `--threads 4` to the explicit invocation above. `verify` and
`replay` remain sequential.

The bundled sample dataset contains synthetic calls only.

To render a report from an existing audit directory, build the jar and run:

```powershell
java -jar target\voiceguard.jar report `
  --input data\sample\calls.jsonl `
  --out output
```

The report command reads `verdicts.jsonl` from `--out` and joins its evidence to
the input transcripts; it writes only `report.html`.

## Generate a repeatable load workload

The JDK-only generator is separate from the audit rules. It emits unique,
synthetic, policy-compliant calls with two calls per borrower and seeded
disclosure-text variation. This is a throughput workload, not the labeled
development set. Run the repeatable 100,000-call benchmark from PowerShell:

```powershell
.\scripts\benchmark.ps1
```

The runner builds the jar, generates a 100,000-call input, compares single-
thread and four-thread full audits byte-for-byte, verifies both audit chains,
then measures 100 fresh-JVM single-thread batches of 1,000 calls after one
excluded warm-up. It writes JSON results under
`target\benchmark\benchmark-results.json`. You can reduce the run for a smoke
test with `.\scripts\benchmark.ps1 -BatchCount 2 -CallsPerBatch 100`.
Percentiles describe whole-batch process wall time, including JVM startup, not
individual-call latency. The workload is all compliant and therefore cannot
measure rule accuracy. Changing the seed changes safe disclosure variants;
the same seed and count produce byte-identical input.

Measure sampled process memory for a 100,000-call audit with:

```powershell
.\scripts\measure-memory.ps1
```

The script samples the Java child process's Windows working set and private
bytes every 20 ms, checks that all 100,000 generated calls pass, and writes
`target\memory-measurement\memory-results.json`. A sampled peak may miss
short-lived spikes and excludes Docker overhead.

## Evaluate the synthetic development set

The 60-call synthetic development set and its non-PASS labels remain under the
historical `data/holdout/` path for CLI and Docker compatibility. The calls are
AI-generated with repository context, not hand-written or blind. Since `h-031`
informed an R7 fix, this is development data, not an independent holdout; its
results are diagnostic and do not establish generalization or real-world
accuracy.

Build the jar and run the evaluation:

```powershell
mvn -DskipTests package
java -jar target\voiceguard.jar evaluate `
  --input data\holdout\calls.jsonl `
  --labels data\holdout\labels.csv `
  --policy policies\policy-v1.json `
  --out target\development-evaluation
```

The command writes `evaluation-report.json` with per-rule TP/FP/FN/TN,
precision and recall, 95% Wilson intervals, and separate REVIEW counts.
Unlisted call/rule pairs mean expected PASS. Expected REVIEW labels are reported
separately and excluded from the binary confusion matrix; actual REVIEW counts
are also split by expected outcome. A zero denominator is reported as `n/a`.
Malformed calls or invalid labels produce schema errors and exit code 2; the
evaluation command does not edit either input file.

The Docker image contains this development set too. After building the image, run:

```powershell
docker run --rm --mount "type=bind,source=$output,target=/app/output" voiceguard:local `
  evaluate --out /app/output/evaluation
```

The container defaults resolve the bundled development-set paths and policy v1.

## Verified run evidence

On the recorded Windows 11 / JDK 24 / Maven 3.9.12 environment:

- `mvn clean test`: 80 tests passed, zero failures/errors, Maven-reported
  13.621 seconds after the R7 fix.
- The Docker results below are the original pre-fix measurements and are kept
  for historical comparison.
- `docker build --no-cache --progress=plain -t voiceguard:local .`: succeeded
  in 34.632 seconds total; the Docker Maven packaging step took 28.83 seconds.
- Container default audit: 2.243 seconds, 23 accepted calls, 2 duplicates,
  4 quarantined rows, 26 verdicts (7 PASS, 9 REVIEW, 10 FAIL).
- Container audit verification: 1.291 seconds, 26 records verified.
- Container policy replay: 1.957 seconds, 15 changed verdicts.
- Container development-set evaluation (before the R7 fix): 1.968 seconds, 60 calls evaluated, 45
  non-PASS label rows, zero schema errors.
- Final `mvn clean test`: 92 tests passed, zero failures/errors. A final
  `docker build --no-cache` succeeded; the container audit reported 26 verdicts
  (6 PASS, 10 REVIEW, 10 FAIL), and its report command wrote `report.html`.
- 100,000-call, all-PASS memory run: 34.981 seconds while sampling every
  20 ms; peak observed working set 1,001.48 MiB and private bytes 1,075.59
  MiB. This is one sampled Windows process run, not a capacity guarantee.

Before the R7 fix, development-set evaluation found two intended R2/R7 false
negatives on an ASR-typo amount claim (`h-058`), an R4 REVIEW miss on a natural
opt-out paraphrase (`h-047`), and an unexpected R7 REVIEW for a matching amount
followed by a date and phone number (`h-031`). After the fix, `h-031` no longer
has an R7 finding; the binary R7 counts are unchanged, while
`review_on_expected_pass` drops from 1 to 0. No phrases were added for
`h-047` or `h-058`. See the report for per-rule counts and intervals. These
results are from a small AI-generated synthetic development set and must not
be presented as production accuracy.

After the concept, language, and conservative-review changes, the same 60
calls produce 20 PASS, 11 REVIEW, and 29 FAIL (before: 23/8/29). One of 21
calls without non-PASS labels is now REVIEW (`h-024`, a negated threat). R9
made six language-support findings; five overlap other non-PASS calls, and
one changes `h-047` to its expected REVIEW. R7 has zero false negatives;
R6 reviews one expected threat rather than failing it. The labels are unchanged
and synthetic, so these measurements are diagnostic, not accuracy claims.

## R5 daily cap and R6 agent conduct

R5 applies the configured `daily_contact_cap` separately to each
`(borrower_id, lender_id)`, grouped by the date in `borrower_timezone`.
Identical replayed calls are deduplicated and do not consume additional
contacts. Both bundled policies currently set the cap to 2 calls per local
calendar day. This is a project assumption, not a regulatory limit.

R6 combines configured actor, threat-verb, target, third-party, disclosure,
and insult terms in AGENT turns. Strong combinations FAIL; incomplete,
uncertain, quoted, or negated signals go to REVIEW. R7 checks spoken currency
amounts and configured financial-context numbers against the latest preceding
ledger result. R8 combines action objects and completion verbs with expected
tool mappings. R9 sends non-Latin scripts and turns without enough configured
English or romanized-Hindi markers to REVIEW.

These are conservative lexical rules, not semantic or acoustic understanding.
Configured English/Hinglish number words near money context are routed to
REVIEW but not parsed or compared to the ledger; unconfigured variants,
sarcasm, vocal tone, ASR errors, or indirect coercion may still be missed or
reviewed incorrectly. A review is not proof of a violation, nor is PASS
production accuracy evidence.

The expanded synthetic sample has 23 accepted unique calls, 2 duplicate rows,
4 quarantined rows, and 26 verdicts (6 PASS, 10 REVIEW, 10 FAIL). Relative to
the previous 18-verdict sample, eight unique R5/R6 calls were added; one
duplicate row adds no verdict, and the four existing quarantined rows are
unchanged. Without R5/R6, those eight new calls would add eight PASS verdicts.
R5's third contact and three clear R6 violations change four of those to FAIL;
the ambiguous R6 example and the negated threat each yield REVIEW; the two
within-cap calls remain PASS. This changes outcomes from 4/8/6 to 6/10/10
(PASS/REVIEW/FAIL). R5 has two findings: the over-cap contact and the existing
missing-timezone call, which cannot be assigned a borrower-local date and
remains REVIEW. R6 has five findings (three clear violations, one ambiguous,
and one negated threat). Policy replay now reports 15 changed verdicts: the previous 7 plus
each of the 8 new calls, which also fall before policy v2's 10:30
contact-window start.

## Audit verification and policy replay

Every normal run also writes `audit.jsonl`. Each line contains its verdict, the
canonical SHA-256 hash of that verdict, the preceding record hash, and the
resulting chain hash. The initial previous hash is 64 zeroes. `summary.json`
stores the audit record count and final head hash. Verify the files in an output
directory with:

```powershell
docker run --rm --mount "type=bind,source=$output,target=/app/output" voiceguard:local `
  verify --out /app/output
```

Verification detects edits, deletions, reordering, and truncation relative to
the summary metadata. This is tamper detection, not tamper prevention: someone
who can rewrite both `audit.jsonl` and `summary.json` can recompute the chain.

Replay the same calls under two policies and write a stable `replay-diff.json`
to the mounted output directory. It lists each changed call in key order with
the before/after outcomes and complete finding snapshots:

```powershell
docker run --rm --mount "type=bind,source=$output,target=/app/output" voiceguard:local `
  replay --input /app/data/sample/calls.jsonl `
  --policy-a /app/policies/policy-v1.json `
  --policy-b /app/policies/policy-v2.json `
  --out /app/output
```

Policy v2 changes the contact-window start from 08:00 to 10:30; the other policy
settings are unchanged.
