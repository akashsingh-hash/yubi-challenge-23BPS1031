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
