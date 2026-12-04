# yubi-challenge-23BPS1031
VoiceGuard: safety and invariant auditing for AI voice agents (Yubi Challenge, Problem 4)

## Run with Docker

`make run` builds the image and audits the bundled synthetic sample calls. It writes
`verdicts.jsonl` and `summary.json` to `output/` and prints the batch summary to stdout.
You can override the image name with `make run IMAGE=your-tag`.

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

The sample dataset contains synthetic calls only.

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
