# yubi-challenge-23BPS1031

VoiceGuard audits AI voice-agent calls for safety and policy invariants
(Yubi Challenge, Problem 4).

## Execution flow

```text
JSONL calls + versioned policy
          |
          v
Strict parse -> validate -> deduplicate / quarantine
          |
          v
Chronological borrower partitions
          |
          v
R1-R9 turn, tool-call, and borrower-state invariants
          |
          v
PASS / REVIEW / FAIL + evidence
          |
          +--> verdicts.jsonl + summary.json + hash-chained audit.jsonl
          |
          +--> report.html (source transcript joined to verdict evidence)
```

The rules are deterministic policy checks, not a language model. The pipeline
keeps calls for each borrower chronological; independent borrower partitions
can be evaluated concurrently.

## Test

Run the complete Maven suite with one command:

```powershell
mvn clean test
```

The final measured run took 10.277 seconds on the machine listed in
`SUBMISSION.md`, under three minutes.

## Run with Docker

`make run` builds the image, audits the bundled synthetic sample, and writes
the verdicts, summary, audit chain, and self-contained HTML report to `output/`.
On Windows, use the equivalent PowerShell workflow:

```powershell
.\scripts\run.ps1
```

Pass `-NoCache` to rebuild without Docker layer cache, or `-Image your-tag` to
choose a different image name. The script runs both the audit and report
commands.

For a custom input directory, mount the files and pass container paths:

```powershell
docker run --rm `
  --mount "type=bind,source=$((Resolve-Path .\input).Path),target=/input,readonly" `
  --mount "type=bind,source=$((Resolve-Path .\output).Path),target=/output" `
  voiceguard:local --input /input/calls.jsonl --policy /input/policy.json --out /output
```

The normal audit command accepts `--threads <n>` to evaluate independent
borrower partitions concurrently. Verification and policy replay remain
sequential.

## Report, verification, and replay

To render a report from an existing audit directory:

```powershell
java -jar target\voiceguard.jar report `
  --input data\sample\calls.jsonl `
  --out output
```

Use the `verify` command to check the audit chain. Use `replay` to compare
outcomes under the bundled versioned policies. The hash chain detects edits,
deletions, reordering, and truncation relative to summary metadata; it does not
prevent a party able to rewrite both files from recomputing the chain.

## Benchmark and synthetic development data

Run the repeatable synthetic load test from PowerShell:

```powershell
.\scripts\benchmark.ps1
```

It compares single-thread and four-thread full batches, verifies output
identity, and reports whole-batch process latency percentiles. The workload is
policy-compliant synthetic traffic and is for throughput, not accuracy.
`scripts\measure-memory.ps1` samples the JVM process while auditing a
100,000-call synthetic workload; sampled peaks may miss brief spikes.

The 60-call labeled dataset in `data\holdout\` is synthetic development data,
not blind or independent validation. Run `evaluate` to get per-rule metrics;
do not interpret them as production accuracy. The rules are lexical: there is
no PII rule and no semantic or acoustic understanding. Amount words outside
the supported English/Hinglish number vocabulary, transcript errors, indirect
coercion, and context-dependent benign language can still be missed or
over-reviewed.

See [docs/PROJECT_STUDY_GUIDE.md](docs/PROJECT_STUDY_GUIDE.md) for a longer
overview of the existing architecture and outputs.
