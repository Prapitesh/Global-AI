param(
    [string]$BaseUrl = "http://127.0.0.1:8091/api",
    [string[]]$ModelIds = @(),
    [ValidateRange(1,3)][int]$Repetitions = 3,
    [ValidateRange(1,10)][int]$IndependentBatches = 1,
    [ValidateRange(60,7200)][int]$BatchTimeoutSeconds = 1800,
    [string]$RunLabel = "",
    [string]$OutputPath = ""
)

$ErrorActionPreference = "Stop"
$BaseUrl = $BaseUrl.TrimEnd("/")
$baseUri = [Uri]$BaseUrl
if (-not [string]::IsNullOrWhiteSpace($baseUri.UserInfo) -or
    -not [string]::IsNullOrWhiteSpace($baseUri.Query) -or
    -not [string]::IsNullOrWhiteSpace($baseUri.Fragment)) {
    throw "BaseUrl must not contain credentials, query parameters, or a fragment."
}
if ($baseUri.Scheme -ne "https" -and -not $baseUri.IsLoopback) {
    throw "Use HTTPS for non-loopback evaluation servers."
}

$headers = @{}
if (-not [string]::IsNullOrWhiteSpace($env:GOVMESH_API_TOKEN)) {
    $headers.Authorization = "Bearer $env:GOVMESH_API_TOKEN"
}

function Invoke-GovMeshApi {
    param([string]$Path,[string]$Method = "GET",[object]$Body = $null)
    $request = @{
        Uri = "$BaseUrl$Path"
        Method = $Method
        Headers = $headers
        TimeoutSec = 30
    }
    if ($null -ne $Body) {
        $request.ContentType = "application/json"
        $request.Body = $Body | ConvertTo-Json -Depth 10
    }
    Invoke-RestMethod @request
}

$health = Invoke-GovMeshApi -Path "/health"
if ($health.status -ne "UP") {
    throw "GovMesh health check did not return UP."
}

# Pipe through ForEach-Object so Windows PowerShell 5.1 (which does not enumerate JSON arrays) and PowerShell 7 both yield a flat model array.
$models = @(Invoke-GovMeshApi -Path "/models" | ForEach-Object { $_ })
$eligibleModels = @($models | Where-Object { $_.local -and $_.enabled })
if ($ModelIds.Count -eq 0) {
    if ($eligibleModels.Count -lt 2) {
        throw "Two enabled local models are required. Configure/install them, or pass two local model IDs with -ModelIds."
    }
    $ModelIds = @($eligibleModels[0].id,$eligibleModels[1].id)
}
if ($ModelIds.Count -ne 2 -or $ModelIds[0] -eq $ModelIds[1]) {
    throw "Pass exactly two distinct enabled local model IDs."
}
foreach ($modelId in $ModelIds) {
    if (-not ($eligibleModels | Where-Object { $_.id -eq $modelId })) {
        throw "Model '$modelId' is not an enabled local model on this server."
    }
}

if ([string]::IsNullOrWhiteSpace($OutputPath)) {
    $OutputPath = Join-Path $PSScriptRoot ("evaluation-results\govmesh-{0}.json" -f (Get-Date -Format "yyyyMMdd-HHmmss"))
} elseif (-not [IO.Path]::IsPathRooted($OutputPath)) {
    $OutputPath = Join-Path $PSScriptRoot $OutputPath
}
$outputDirectory = Split-Path -Parent $OutputPath
if (-not (Test-Path -LiteralPath $outputDirectory)) {
    New-Item -ItemType Directory -Path $outputDirectory -Force | Out-Null
}

$tasks = @("JAVA_SECOND_LARGEST","JAVA_PALINDROME","JAVA_ARRAY_SUM","JAVA_BALANCED_DELIMITERS","JAVA_ROTATE_RIGHT","JAVA_RUN_LENGTH_ENCODE")
$modes = @("SINGLE_MODEL","REVIEW_ON_FAILURE")
$comparisons = [System.Collections.Generic.List[object]]::new()
$pendingComparison = $null

function Save-EvidenceSnapshot {
    param([bool]$Complete,[object[]]$Aggregates = @())
    $evidence = [pscustomobject]@{
        schemaVersion = 2
        generatedAtUtc = [DateTime]::UtcNow.ToString("o")
        runLabel = $RunLabel
        baseUrl = $BaseUrl
        repetitionsPerTaskAndMode = $Repetitions
        independentBatchesPerTaskAndMode = $IndependentBatches
        models = @($models | Where-Object { $ModelIds -contains $_.id })
        tasks = $tasks
        modes = $modes
        complete = $Complete
        pendingComparison = $pendingComparison
        aggregates = @($Aggregates)
        comparisons = @($comparisons)
    }
    $evidence | ConvertTo-Json -Depth 30 | Set-Content -LiteralPath $OutputPath -Encoding UTF8
}

foreach ($taskType in $tasks) {
    foreach ($mode in $modes) {
      for ($batchRound = 1; $batchRound -le $IndependentBatches; $batchRound++) {
        $requestBody = @{
            taskType = $taskType
            modelIds = $ModelIds
            repetitions = $Repetitions
            orchestrationMode = $mode
        }
        $created = Invoke-GovMeshApi -Path "/benchmarks/comparisons" -Method "POST" -Body $requestBody
        $comparisonId = $created.id
        if ([string]::IsNullOrWhiteSpace($comparisonId)) {
            throw "Benchmark submission did not return a comparison ID."
        }
        $pendingComparison = [pscustomobject]@{
            taskType = $taskType
            orchestrationMode = $mode
            batchRound = $batchRound
            comparisonId = $comparisonId
        }
        Save-EvidenceSnapshot -Complete $false

        Write-Host "Running $taskType / $mode / independent batch $batchRound of $IndependentBatches ($comparisonId)"
        $deadline = [DateTime]::UtcNow.AddSeconds($BatchTimeoutSeconds)
        $result = $null
        do {
            Start-Sleep -Seconds 2
            $result = Invoke-GovMeshApi -Path "/benchmarks/comparisons/$comparisonId"
            if ($result.complete) { break }
        } while ([DateTime]::UtcNow -lt $deadline)

        if (-not $result.complete) {
            throw "Benchmark $comparisonId timed out; inspect its API result before retrying."
        }
        if ($result.simulated) {
            $pendingComparison | Add-Member -NotePropertyName result -NotePropertyValue $result
            Save-EvidenceSnapshot -Complete $false
            throw "The server returned simulated fixture results. No model-quality evaluation was recorded."
        }
        $comparisons.Add([pscustomobject]@{
            taskType = $taskType
            orchestrationMode = $mode
            batchRound = $batchRound
            comparisonId = $comparisonId
            result = $result
        })
        $pendingComparison = $null
        Save-EvidenceSnapshot -Complete $false
      }
    }
}

function Get-Wilson95 {
    param([int]$Successes,[int]$Samples)
    if ($Samples -le 0) { return $null }
    $z = 1.96
    $p = $Successes / [double]$Samples
    $denominator = 1 + ($z * $z / $Samples)
    $center = ($p + ($z * $z / (2 * $Samples))) / $denominator
    $margin = ($z * [Math]::Sqrt(($p * (1 - $p) / $Samples) + ($z * $z / (4 * $Samples * $Samples)))) / $denominator
    [pscustomobject]@{
        lower = [Math]::Round([Math]::Max(0,$center-$margin),4)
        upper = [Math]::Round([Math]::Min(1,$center+$margin),4)
        method = "Wilson score, 95%; trial-level descriptive interval, not a population-wide generalization claim"
    }
}

function Get-NearestRank {
    param([System.Collections.Generic.List[long]]$Values,[double]$Percentile)
    if ($Values.Count -eq 0) { return $null }
    $sorted = @($Values | Sort-Object)
    $rank = [int][Math]::Ceiling($Percentile * $sorted.Count)
    return $sorted[[Math]::Max(0,$rank-1)]
}

$aggregateByKey = @{}
foreach ($comparison in $comparisons) {
    foreach ($run in $comparison.result.runs) {
        $key = "$($comparison.taskType)|$($comparison.orchestrationMode)|$($run.modelId)"
        if (-not $aggregateByKey.ContainsKey($key)) {
            $aggregateByKey[$key] = @{
                taskType = $comparison.taskType
                modelId = $run.modelId
                orchestrationMode = $comparison.orchestrationMode
                scheduled = 0
                passed = 0
                failed = 0
                inconclusive = 0
                generationTokensKnown = 0
                generationTokenUnknownRuns = 0
                generationLatencyMsKnown = 0
                generationLatencyUnknownRuns = 0
                generationLatencies = [System.Collections.Generic.List[long]]::new()
                inputTokensKnown = 0
                inputTokenUnknownRuns = 0
                outputTokensKnown = 0
                outputTokenUnknownRuns = 0
                generationCostUsdKnown = [decimal]0
                generationCostUnknownRuns = 0
                pricingDates = [System.Collections.Generic.List[string]]::new()
                reviewerCalls = 0
                reviewerTokensKnown = 0
                reviewerTokenUnknownRuns = 0
                reviewerLatencyMsKnown = 0
                reviewerLatencyUnknownRuns = 0
                reviewerLatencies = [System.Collections.Generic.List[long]]::new()
                reviewerCostUsdKnown = [decimal]0
                reviewerCostUnknownRuns = 0
                reviewerAssistedRuns = 0
                reviewerAssistedPasses = 0
                reviewerAssistedDefinitiveFailures = 0
                reviewerAssistedInconclusive = 0
            }
        }
        $aggregate = $aggregateByKey[$key]
        $aggregate.scheduled++
        if ($run.status -in @("COMPLETED","FAILED","PARTIAL","CANCELLED","INTERRUPTED")) {
            if ($run.status -eq "COMPLETED" -and $run.outcome -eq "PASS") {
                $aggregate.passed++
            } elseif ($run.outcome -eq "FAIL") {
                $aggregate.failed++
            } else {
                $aggregate.inconclusive++
            }
        }
        if ($null -eq $run.tokens) { $aggregate.generationTokenUnknownRuns++ }
        else { $aggregate.generationTokensKnown += [int]$run.tokens }
        if ($null -eq $run.latencyMs) { $aggregate.generationLatencyUnknownRuns++ }
        else {
            $aggregate.generationLatencyMsKnown += [long]$run.latencyMs
            $aggregate.generationLatencies.Add([long]$run.latencyMs)
        }
        if ($null -eq $run.inputTokens) { $aggregate.inputTokenUnknownRuns++ }
        else { $aggregate.inputTokensKnown += [int]$run.inputTokens }
        if ($null -eq $run.outputTokens) { $aggregate.outputTokenUnknownRuns++ }
        else { $aggregate.outputTokensKnown += [int]$run.outputTokens }
        if ($null -eq $run.estimatedCostUsd) { $aggregate.generationCostUnknownRuns++ }
        else {
            $aggregate.generationCostUsdKnown += [decimal]$run.estimatedCostUsd
            if ($run.pricingAsOf -and -not $aggregate.pricingDates.Contains([string]$run.pricingAsOf)) {
                $aggregate.pricingDates.Add([string]$run.pricingAsOf)
            }
        }

        $aggregate.reviewerCalls += [int]$run.reviewerCalls
        if ($run.reviewerCalls -gt 0) {
            if ($null -eq $run.reviewerTokens) { $aggregate.reviewerTokenUnknownRuns++ }
            else { $aggregate.reviewerTokensKnown += [int]$run.reviewerTokens }
            if ($null -eq $run.reviewerLatencyMs) { $aggregate.reviewerLatencyUnknownRuns++ }
            else {
                $aggregate.reviewerLatencyMsKnown += [long]$run.reviewerLatencyMs
                $aggregate.reviewerLatencies.Add([long]$run.reviewerLatencyMs)
            }
            if ($null -eq $run.reviewerEstimatedCostUsd) { $aggregate.reviewerCostUnknownRuns++ }
            else { $aggregate.reviewerCostUsdKnown += [decimal]$run.reviewerEstimatedCostUsd }
            if ($run.initialOutcome -eq "FAIL") {
                $aggregate.reviewerAssistedRuns++
                if ($run.status -eq "COMPLETED" -and $run.outcome -eq "PASS") {
                    $aggregate.reviewerAssistedPasses++
                } elseif ($run.outcome -eq "FAIL") {
                    $aggregate.reviewerAssistedDefinitiveFailures++
                } else {
                    $aggregate.reviewerAssistedInconclusive++
                }
            }
        }
    }
}

$aggregateRows = foreach ($aggregate in $aggregateByKey.Values) {
    $scheduledOutcomes = $aggregate.passed + $aggregate.failed + $aggregate.inconclusive
    $definitiveOutcomes = $aggregate.passed + $aggregate.failed
    [pscustomobject]@{
        taskType = $aggregate.taskType
        modelId = $aggregate.modelId
        orchestrationMode = $aggregate.orchestrationMode
        scheduled = $aggregate.scheduled
        passed = $aggregate.passed
        failed = $aggregate.failed
        inconclusive = $aggregate.inconclusive
        passRateIncludingInconclusive = if ($scheduledOutcomes -gt 0) { [Math]::Round($aggregate.passed / $scheduledOutcomes,4) } else { $null }
        passRateAmongDefinitive = if ($definitiveOutcomes -gt 0) { [Math]::Round($aggregate.passed / $definitiveOutcomes,4) } else { $null }
        definitivePassRateWilson95 = Get-Wilson95 -Successes $aggregate.passed -Samples $definitiveOutcomes
        totalGenerationTokens = if ($aggregate.generationTokenUnknownRuns -eq 0) { $aggregate.generationTokensKnown } else { $null }
        generationTokenUnknownRuns = $aggregate.generationTokenUnknownRuns
        totalInputTokens = if ($aggregate.inputTokenUnknownRuns -eq 0) { $aggregate.inputTokensKnown } else { $null }
        inputTokenUnknownRuns = $aggregate.inputTokenUnknownRuns
        totalOutputTokens = if ($aggregate.outputTokenUnknownRuns -eq 0) { $aggregate.outputTokensKnown } else { $null }
        outputTokenUnknownRuns = $aggregate.outputTokenUnknownRuns
        totalGenerationLatencyMs = if ($aggregate.generationLatencyUnknownRuns -eq 0) { $aggregate.generationLatencyMsKnown } else { $null }
        generationLatencyUnknownRuns = $aggregate.generationLatencyUnknownRuns
        generationLatencyP50Ms = Get-NearestRank -Values $aggregate.generationLatencies -Percentile 0.50
        generationLatencyP95Ms = Get-NearestRank -Values $aggregate.generationLatencies -Percentile 0.95
        totalEstimatedGenerationCostUsd = if ($aggregate.generationCostUnknownRuns -eq 0) { $aggregate.generationCostUsdKnown } else { $null }
        generationCostUnknownRuns = $aggregate.generationCostUnknownRuns
        pricingAsOf = if ($aggregate.pricingDates.Count -eq 1) { $aggregate.pricingDates[0] } else { $null }
        reviewerCalls = $aggregate.reviewerCalls
        totalReviewerTokens = if ($aggregate.reviewerCalls -gt 0 -and $aggregate.reviewerTokenUnknownRuns -eq 0) { $aggregate.reviewerTokensKnown } else { $null }
        reviewerTokenUnknownRuns = $aggregate.reviewerTokenUnknownRuns
        totalReviewerLatencyMs = if ($aggregate.reviewerCalls -gt 0 -and $aggregate.reviewerLatencyUnknownRuns -eq 0) { $aggregate.reviewerLatencyMsKnown } else { $null }
        reviewerLatencyUnknownRuns = $aggregate.reviewerLatencyUnknownRuns
        reviewerLatencyP50Ms = Get-NearestRank -Values $aggregate.reviewerLatencies -Percentile 0.50
        reviewerLatencyP95Ms = Get-NearestRank -Values $aggregate.reviewerLatencies -Percentile 0.95
        totalEstimatedReviewerCostUsd = if ($aggregate.reviewerCalls -gt 0 -and $aggregate.reviewerCostUnknownRuns -eq 0) { $aggregate.reviewerCostUsdKnown } else { $null }
        reviewerCostUnknownRuns = $aggregate.reviewerCostUnknownRuns
        reviewerAssistedRuns = $aggregate.reviewerAssistedRuns
        reviewerAssistedPasses = $aggregate.reviewerAssistedPasses
        reviewerAssistedDefinitiveFailures = $aggregate.reviewerAssistedDefinitiveFailures
        reviewerAssistedInconclusive = $aggregate.reviewerAssistedInconclusive
    }
}

Save-EvidenceSnapshot -Complete $true -Aggregates @($aggregateRows)

$verifierOutcomes = 0
foreach ($aggregate in $aggregateByKey.Values) {
    $verifierOutcomes += [int]$aggregate.passed + [int]$aggregate.failed
}
Write-Host "Evidence saved: $OutputPath"
$aggregateRows | Format-Table taskType,modelId,orchestrationMode,scheduled,passed,failed,inconclusive,passRateIncludingInconclusive,passRateAmongDefinitive,reviewerCalls,reviewerAssistedPasses -AutoSize
if ($verifierOutcomes -eq 0) {
    throw "No definitive verifier PASS/FAIL outcomes were returned. The raw run evidence was saved but cannot support a quality claim."
}
