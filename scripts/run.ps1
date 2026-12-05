param(
    [string]$Image = "voiceguard:local",
    [switch]$NoCache
)

$ErrorActionPreference = "Stop"
$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$outputDirectory = Join-Path $repositoryRoot "output"
New-Item -ItemType Directory -Force -Path $outputDirectory | Out-Null
$resolvedOutputDirectory = (Resolve-Path $outputDirectory).Path

$buildArguments = @("build")
if ($NoCache) {
    $buildArguments += "--no-cache"
}
$buildArguments += @("-t", $Image, $repositoryRoot)

& docker @buildArguments
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

$mount = "type=bind,source=$resolvedOutputDirectory,target=/app/output"
& docker run --rm --mount $mount $Image `
    --input /app/data/sample/calls.jsonl `
    --policy /app/policies/policy-v1.json `
    --out /app/output
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

& docker run --rm --mount $mount --entrypoint java $Image `
    -jar /app/voiceguard.jar report `
    --input /app/data/sample/calls.jsonl `
    --out /app/output
exit $LASTEXITCODE
