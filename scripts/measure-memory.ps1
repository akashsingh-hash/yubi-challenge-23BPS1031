$ErrorActionPreference = "Stop"
$repositoryRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Push-Location $repositoryRoot
try {
    $jarPath = Join-Path $repositoryRoot "target\voiceguard.jar"
    if (-not (Test-Path -LiteralPath $jarPath -PathType Leaf)) {
        throw "Runnable jar not found; run mvn package first."
    }

    $measurementRoot = Join-Path $repositoryRoot "target\memory-measurement"
    $inputPath = Join-Path $measurementRoot "calls.jsonl"
    $outputPath = Join-Path $measurementRoot "output"
    New-Item -ItemType Directory -Force -Path $measurementRoot, $outputPath | Out-Null

    & java -cp $jarPath com.voiceguard.evaluation.SyntheticCallGenerator `
        --count 100000 --seed 20261204 --out $inputPath
    if ($LASTEXITCODE -ne 0) {
        throw "Synthetic input generation failed with exit code $LASTEXITCODE"
    }

    $startInfo = New-Object System.Diagnostics.ProcessStartInfo
    $startInfo.FileName = (Get-Command java).Source
    $startInfo.Arguments = '-jar "' + $jarPath + '" --input "' + $inputPath `
        + '" --policy "policies\policy-v1.json" --out "' + $outputPath + '"'
    $startInfo.WorkingDirectory = $repositoryRoot
    $startInfo.UseShellExecute = $false
    $startInfo.CreateNoWindow = $true
    $startInfo.RedirectStandardOutput = $true
    $startInfo.RedirectStandardError = $true

    $process = New-Object System.Diagnostics.Process
    $process.StartInfo = $startInfo
    $timer = [System.Diagnostics.Stopwatch]::StartNew()
    if (-not $process.Start()) {
        throw "Could not start VoiceGuard"
    }
    $stdoutTask = $process.StandardOutput.ReadToEndAsync()
    $stderrTask = $process.StandardError.ReadToEndAsync()
    $sampleIntervalMilliseconds = 20
    $memoryProcess = $null
    $sampledProcessId = $null
    $sampleCount = 0
    [long]$peakWorkingSetBytes = 0
    [long]$peakPrivateBytes = 0
    do {
        if ($null -eq $memoryProcess) {
            $javaChild = Get-CimInstance Win32_Process `
                -Filter ("ParentProcessId = {0}" -f $process.Id) |
                Where-Object { $_.Name -ieq "java.exe" } |
                Select-Object -First 1
            if ($null -ne $javaChild) {
                $memoryProcess = [System.Diagnostics.Process]::GetProcessById($javaChild.ProcessId)
                $sampledProcessId = $javaChild.ProcessId
            } else {
                $process.Refresh()
                if (-not $process.HasExited) {
                    $memoryProcess = $process
                    $sampledProcessId = $process.Id
                }
            }
        }
        if ($null -ne $memoryProcess) {
            $memoryProcess.Refresh()
            if (-not $memoryProcess.HasExited) {
                $workingSet = $memoryProcess.WorkingSet64
                $privateBytes = $memoryProcess.PrivateMemorySize64
                $sampleCount++
            } else {
                $workingSet = 0
                $privateBytes = 0
            }
            if ($workingSet -gt $peakWorkingSetBytes) {
                $peakWorkingSetBytes = $workingSet
            }
            if ($privateBytes -gt $peakPrivateBytes) {
                $peakPrivateBytes = $privateBytes
            }
        }
        $stillRunning = -not $process.WaitForExit($sampleIntervalMilliseconds)
    } while ($stillRunning)
    $process.Refresh()
    $timer.Stop()
    $stdout = $stdoutTask.Result
    $stderr = $stderrTask.Result
    $exitCode = $process.ExitCode
    $process.Dispose()

    if ($exitCode -ne 0) {
        throw "VoiceGuard failed ($exitCode): $stderr"
    }

    $summaryPath = Join-Path $outputPath "summary.json"
    $summary = Get-Content -LiteralPath $summaryPath -Raw | ConvertFrom-Json
    if ($summary.total_accepted_calls -ne 100000 `
            -or $summary.verdict_counts.PASS -ne 100000 `
            -or $summary.duplicate_count -ne 0 `
            -or $summary.quarantined_count -ne 0) {
        throw "The generated 100,000-call audit produced an unexpected summary"
    }

    $javaVersion = & $env:ComSpec /c "java -version 2>&1"
    $result = [ordered]@{
        workload = [ordered]@{
            calls = 100000
            seed = 20261204
            all_pass = $summary.verdict_counts.PASS -eq 100000
        }
        measurement = [ordered]@{
            method = "Windows Process.WorkingSet64 and PrivateMemorySize64 sampled for the JVM child process (or launcher if no child is created)"
            sample_interval_milliseconds = $sampleIntervalMilliseconds
            sample_count = $sampleCount
            sampled_process_id = $sampledProcessId
            peak_working_set_bytes = $peakWorkingSetBytes
            peak_working_set_mib = [Math]::Round($peakWorkingSetBytes / 1MB, 2)
            peak_private_bytes = $peakPrivateBytes
            peak_private_mib = [Math]::Round($peakPrivateBytes / 1MB, 2)
            audit_wall_seconds = [Math]::Round($timer.Elapsed.TotalSeconds, 3)
            limitation = "Sampled peaks can miss short-lived spikes; values exclude Docker/container overhead."
        }
        environment = [ordered]@{
            os = (Get-CimInstance Win32_OperatingSystem).Caption
            cpu = (Get-CimInstance Win32_Processor | Select-Object -First 1 -ExpandProperty Name)
            logical_processors = [Environment]::ProcessorCount
            java = ($javaVersion | Select-Object -First 1).ToString()
            application_java_release = 21
        }
    }
    $resultPath = Join-Path $measurementRoot "memory-results.json"
    [System.IO.File]::WriteAllText(
        $resultPath,
        ($result | ConvertTo-Json -Depth 6) + [Environment]::NewLine,
        (New-Object System.Text.UTF8Encoding($false))
    )
    Write-Output $stdout.Trim()
    Write-Output ("Peak working set: {0:N2} MiB; peak private bytes: {1:N2} MiB" -f `
        ($peakWorkingSetBytes / 1MB), ($peakPrivateBytes / 1MB))
    Write-Output ("Sampling interval: {0} ms; results: {1}" -f `
        $sampleIntervalMilliseconds, $resultPath)
}
finally {
    Pop-Location
}
