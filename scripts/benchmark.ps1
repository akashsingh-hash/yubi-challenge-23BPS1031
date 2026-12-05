[CmdletBinding()]
param(
    [ValidateRange(1, 1000)]
    [int]$BatchCount = 100,
    [ValidateRange(2, 100000)]
    [int]$CallsPerBatch = 1000,
    [ValidateRange(1, 64)]
    [int]$ParallelThreadCount = 4,
    [long]$Seed = 20261204
)

$ErrorActionPreference = "Stop"
if (($CallsPerBatch % 2) -ne 0) {
    throw "CallsPerBatch must be even so borrower call pairs stay in one batch."
}

$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Push-Location $repositoryRoot
try {
    $totalCalls = $BatchCount * $CallsPerBatch
    $benchmarkRoot = Join-Path $repositoryRoot "target\benchmark"
    $inputPath = Join-Path $benchmarkRoot "calls.jsonl"
    $fullOutputPath = Join-Path $benchmarkRoot "full-output"
    $parallelOutputPath = Join-Path $benchmarkRoot "parallel-output"
    $batchInputRoot = Join-Path $benchmarkRoot "batches"
    $batchOutputPath = Join-Path $benchmarkRoot "batch-output"
    $jarPath = Join-Path $repositoryRoot "target\voiceguard.jar"
    New-Item -ItemType Directory -Force -Path $benchmarkRoot | Out-Null

    & mvn -DskipTests package
    if ($LASTEXITCODE -ne 0) {
        throw "Maven package failed with exit code $LASTEXITCODE"
    }

    & java -cp $jarPath com.voiceguard.evaluation.SyntheticCallGenerator `
        --count $totalCalls --seed $Seed --out $inputPath
    if ($LASTEXITCODE -ne 0) {
        throw "Synthetic call generation failed with exit code $LASTEXITCODE"
    }

    function Invoke-VoiceGuard {
        param([string]$Arguments)

        $startInfo = New-Object System.Diagnostics.ProcessStartInfo
        $startInfo.FileName = (Get-Command java).Source
        $startInfo.Arguments = $Arguments
        $startInfo.WorkingDirectory = $repositoryRoot
        $startInfo.UseShellExecute = $false
        $startInfo.CreateNoWindow = $true
        $startInfo.RedirectStandardOutput = $true
        $startInfo.RedirectStandardError = $true

        $process = New-Object System.Diagnostics.Process
        $process.StartInfo = $startInfo
        $timer = [System.Diagnostics.Stopwatch]::StartNew()
        if (-not $process.Start()) {
            throw "Could not start Java process"
        }
        $stdoutTask = $process.StandardOutput.ReadToEndAsync()
        $stderrTask = $process.StandardError.ReadToEndAsync()
        $process.WaitForExit()
        $timer.Stop()
        $stdout = $stdoutTask.Result
        $stderr = $stderrTask.Result
        $exitCode = $process.ExitCode
        $process.Dispose()

        if ($exitCode -ne 0) {
            throw "VoiceGuard failed ($exitCode): $stderr"
        }
        return [pscustomobject]@{
            ElapsedMilliseconds = $timer.Elapsed.TotalMilliseconds
            Stdout = $stdout
        }
    }

    function Get-NearestRank {
        param(
            [double[]]$Values,
            [double]$Percentile
        )
        $ordered = @($Values | Sort-Object)
        $rank = [Math]::Max(1, [Math]::Ceiling($Percentile * $ordered.Count))
        return [double]$ordered[$rank - 1]
    }

    New-Item -ItemType Directory -Force -Path $fullOutputPath | Out-Null
    $fullArguments = '-jar "' + $jarPath + '" --input "' + $inputPath `
        + '" --policy "policies\policy-v1.json" --out "' + $fullOutputPath + '"'
    $fullRun = Invoke-VoiceGuard -Arguments $fullArguments
    $fullSummaryPath = Join-Path $fullOutputPath "summary.json"
    $fullSummary = Get-Content $fullSummaryPath -Raw | ConvertFrom-Json
    if ($fullSummary.total_accepted_calls -ne $totalCalls `
            -or $fullSummary.duplicate_count -ne 0 `
            -or $fullSummary.quarantined_count -ne 0) {
        throw "Full workload summary does not match the generated input"
    }
    if ($fullSummary.verdict_counts.PASS -ne $totalCalls) {
        throw "The compliant load workload did not produce all PASS verdicts"
    }

    $verifyArguments = '-jar "' + $jarPath + '" verify --out "' + $fullOutputPath + '"'
    $verifyRun = Invoke-VoiceGuard -Arguments $verifyArguments

    New-Item -ItemType Directory -Force -Path $parallelOutputPath | Out-Null
    $parallelArguments = '-jar "' + $jarPath + '" --input "' + $inputPath `
        + '" --policy "policies\policy-v1.json" --out "' + $parallelOutputPath `
        + '" --threads ' + $ParallelThreadCount
    $parallelRun = Invoke-VoiceGuard -Arguments $parallelArguments
    $parallelSummary = Get-Content (Join-Path $parallelOutputPath "summary.json") -Raw |
        ConvertFrom-Json
    if ($parallelSummary.total_accepted_calls -ne $totalCalls `
            -or $parallelSummary.verdict_counts.PASS -ne $totalCalls `
            -or $parallelSummary.duplicate_count -ne 0 `
            -or $parallelSummary.quarantined_count -ne 0) {
        throw "Parallel workload summary does not match the generated input"
    }
    foreach ($file in @("verdicts.jsonl", "summary.json", "audit.jsonl")) {
        $singleHash = (Get-FileHash (Join-Path $fullOutputPath $file) -Algorithm SHA256).Hash
        $parallelHash = (Get-FileHash (Join-Path $parallelOutputPath $file) -Algorithm SHA256).Hash
        if ($singleHash -ne $parallelHash) {
            throw "Parallel output differs from single-thread output: $file"
        }
    }
    $parallelVerifyArguments = '-jar "' + $jarPath + '" verify --out "' + $parallelOutputPath + '"'
    $parallelVerifyRun = Invoke-VoiceGuard -Arguments $parallelVerifyArguments

    if (Test-Path $batchInputRoot) {
        Remove-Item -LiteralPath $batchInputRoot -Recurse -Force
    }
    New-Item -ItemType Directory -Force -Path $batchInputRoot, $batchOutputPath | Out-Null

    $reader = New-Object System.IO.StreamReader($inputPath)
    try {
        for ($batch = 0; $batch -lt $BatchCount; $batch++) {
            $batchPath = Join-Path $batchInputRoot ("batch-{0:D4}.jsonl" -f $batch)
            $writer = New-Object System.IO.StreamWriter(
                $batchPath, $false, (New-Object System.Text.UTF8Encoding($false)))
            try {
                for ($lineNumber = 0; $lineNumber -lt $CallsPerBatch; $lineNumber++) {
                    $line = $reader.ReadLine()
                    if ($null -eq $line) {
                        throw "Generated input ended before all batches were split"
                    }
                    $writer.WriteLine($line)
                }
            }
            finally {
                $writer.Dispose()
            }
        }
        if ($null -ne $reader.ReadLine()) {
            throw "Generated input contains more calls than the batch configuration"
        }
    }
    finally {
        $reader.Dispose()
    }

    $firstBatch = Join-Path $batchInputRoot "batch-0000.jsonl"
    $warmupArguments = '-jar "' + $jarPath + '" --input "' + $firstBatch `
        + '" --policy "policies\policy-v1.json" --out "' + $batchOutputPath + '"'
    $null = Invoke-VoiceGuard -Arguments $warmupArguments

    $batchDurations = New-Object 'System.Collections.Generic.List[double]'
    for ($batch = 0; $batch -lt $BatchCount; $batch++) {
        $batchPath = Join-Path $batchInputRoot ("batch-{0:D4}.jsonl" -f $batch)
        $arguments = '-jar "' + $jarPath + '" --input "' + $batchPath `
            + '" --policy "policies\policy-v1.json" --out "' + $batchOutputPath + '"'
        $run = Invoke-VoiceGuard -Arguments $arguments
        $summaryPath = Join-Path $batchOutputPath "summary.json"
        $summary = Get-Content $summaryPath -Raw | ConvertFrom-Json
        if ($summary.total_accepted_calls -ne $CallsPerBatch `
                -or $summary.verdict_counts.PASS -ne $CallsPerBatch `
                -or $summary.duplicate_count -ne 0 `
                -or $summary.quarantined_count -ne 0) {
            throw "Batch $batch produced an unexpected summary"
        }
        $batchDurations.Add($run.ElapsedMilliseconds)
    }

    $p50 = Get-NearestRank -Values $batchDurations.ToArray() -Percentile 0.50
    $p95 = Get-NearestRank -Values $batchDurations.ToArray() -Percentile 0.95
    $p99 = Get-NearestRank -Values $batchDurations.ToArray() -Percentile 0.99
    $sortedDurations = @($batchDurations | Sort-Object)
    $fullSeconds = $fullRun.ElapsedMilliseconds / 1000.0
    $javaVersion = & $env:ComSpec /c "java -version 2>&1"
    $mavenVersion = & $env:ComSpec /c "mvn -version 2>&1"
    $result = [ordered]@{
        workload = [ordered]@{
            seed = $Seed
            calls = $totalCalls
            batch_count = $BatchCount
            calls_per_batch = $CallsPerBatch
            calls_are_synthetic_and_policy_compliant = $true
        }
        environment = [ordered]@{
            os = (Get-CimInstance Win32_OperatingSystem).Caption
            cpu = (Get-CimInstance Win32_Processor | Select-Object -First 1 -ExpandProperty Name)
            logical_processors = [Environment]::ProcessorCount
            java = ($javaVersion | Select-Object -First 1).ToString()
            maven = ($mavenVersion | Select-Object -First 1).ToString()
            application_java_release = 21
        }
        full_batch = [ordered]@{
            elapsed_seconds = [Math]::Round($fullSeconds, 3)
            accepted_calls_per_second = [Math]::Round($totalCalls / $fullSeconds, 1)
            pass = $fullSummary.verdict_counts.PASS
            verify_elapsed_milliseconds = [Math]::Round($verifyRun.ElapsedMilliseconds, 1)
            audit_records = $fullSummary.audit_record_count
        }
        parallel_batch = [ordered]@{
            threads = $ParallelThreadCount
            elapsed_seconds = [Math]::Round($parallelRun.ElapsedMilliseconds / 1000.0, 3)
            accepted_calls_per_second = [Math]::Round(
                $totalCalls / ($parallelRun.ElapsedMilliseconds / 1000.0), 1)
            verify_elapsed_milliseconds = [Math]::Round(
                $parallelVerifyRun.ElapsedMilliseconds, 1)
            byte_identical_to_single_thread = $true
        }
        cold_process_batch_latency_milliseconds = [ordered]@{
            sample_count = $batchDurations.Count
            warmup_runs_excluded = 1
            includes = "JVM startup, ingestion, evaluation, serialization, and audit writing"
            percentile_method = "nearest rank"
            p50 = [Math]::Round($p50, 1)
            p95 = [Math]::Round($p95, 1)
            p99 = [Math]::Round($p99, 1)
            minimum = [Math]::Round($sortedDurations[0], 1)
            maximum = [Math]::Round($sortedDurations[$sortedDurations.Count - 1], 1)
        }
        peak_memory = "not measured"
        accuracy_metrics = "not measured; this workload contains only compliant calls"
    }

    $resultPath = Join-Path $benchmarkRoot "benchmark-results.json"
    $json = $result | ConvertTo-Json -Depth 6
    [System.IO.File]::WriteAllText(
        $resultPath,
        $json + [Environment]::NewLine,
        (New-Object System.Text.UTF8Encoding($false))
    )
    Write-Output ("Single-thread full batch: {0:N3}s, {1:N1} accepted calls/s, audit verified" -f `
        $fullSeconds, ($totalCalls / $fullSeconds))
    Write-Output ("{0}-thread full batch: {1:N3}s, {2:N1} accepted calls/s; output byte-identical" -f `
        $ParallelThreadCount,
        ($parallelRun.ElapsedMilliseconds / 1000.0),
        ($totalCalls / ($parallelRun.ElapsedMilliseconds / 1000.0)))
    Write-Output ("{0} batches x {1}: p50={2:N1}ms p95={3:N1}ms p99={4:N1}ms" -f `
        $BatchCount, $CallsPerBatch, $p50, $p95, $p99)
    Write-Output ("Results: " + $resultPath)
}
finally {
    Pop-Location
}
