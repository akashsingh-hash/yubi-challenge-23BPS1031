# yubi-challenge-23BPS1031
VoiceGuard: safety and invariant auditing for AI voice agents (Yubi Challenge, Problem 4)

For a complete walkthrough of the architecture, rules, data flow, outputs, and
study notes, see the [project study guide](docs/PROJECT_STUDY_GUIDE.md).

## Run with Docker

`make run` builds the image and audits the bundled synthetic sample calls. It writes
`verdicts.jsonl` and `summary.json` to `output/` and prints the batch summary to stdout.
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

The sample dataset contains synthetic calls only.

## Generate a repeatable load workload

The JDK-only generator is separate from the audit rules. It emits unique,
synthetic, policy-compliant calls with two calls per borrower and seeded
disclosure-text variation. This is a throughput workload, not an accuracy
holdout. Run the repeatable 100,000-call benchmark from PowerShell:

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
individual-call latency. Memory is not currently measured. Changing the seed
changes the selected safe disclosure variants; the same seed and count produce
byte-identical input. The generator does not create rule violations or
ground-truth labels.

## R5 daily cap and R6 agent conduct

R5 applies the configured `daily_contact_cap` separately to each
`(borrower_id, lender_id)`, grouped by the date in `borrower_timezone`.
Identical replayed calls are deduplicated and do not consume additional
contacts. Both bundled policies currently set the cap to 2 calls per local
calendar day. This is a project assumption, not a regulatory limit.

R6 checks configured English and Hinglish phrases in AGENT turns for threats,
abuse, and third-party disclosure. Clear configured matches FAIL, ambiguous
phrases go to REVIEW, and configured explicit negations are excluded.
Phrase matching cannot reliably detect unlisted wording, implicit coercion,
sarcasm, vocal tone, or ASR/translation errors, and it cannot establish whether
a named third party actually received information. These phrase rules do not
prove production accuracy.

The expanded synthetic sample has 23 accepted unique calls, 2 duplicate rows,
4 quarantined rows, and 26 verdicts (7 PASS, 9 REVIEW, 10 FAIL). Relative to
the previous 18-verdict sample, eight unique R5/R6 calls were added; one
duplicate row adds no verdict, and the four existing quarantined rows are
unchanged. Without R5/R6, those eight new calls would add eight PASS verdicts.
R5's third contact and three clear R6 violations change four of those to FAIL;
the ambiguous R6 example changes one to REVIEW; the two within-cap calls and
explicit negation remain PASS. This changes outcomes from 4/8/6 to 7/9/10
(PASS/REVIEW/FAIL). R5 has two findings: the over-cap contact and the existing
missing-timezone call, which cannot be assigned a borrower-local date and
remains REVIEW. R6 has four findings (three clear violations and one ambiguous
phrase). Policy replay now reports 15 changed verdicts: the previous 7 plus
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
