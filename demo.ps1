Set-Location $PSScriptRoot

$baseUrl = "http://127.0.0.1:8090"
try {
    $health = Invoke-RestMethod "$baseUrl/api/health" -TimeoutSec 2
    if ($health.status -eq "UP") {
        Start-Process "$baseUrl/"
        Write-Host "Using GovMesh demo already running at $baseUrl/"
        return
    }
} catch {
    # No demo is listening yet; start one below.
}

$mavenCommand = Get-Command mvn.cmd -ErrorAction SilentlyContinue
if (-not $mavenCommand) {
    $mavenCommand = Get-Command mvn -ErrorAction SilentlyContinue
}
if (-not $mavenCommand) {
    Write-Host "Maven is not available on PATH. Install Maven and a Java 21 JDK, then retry."
    exit 1
}

Write-Host "Starting GovMesh demo profile..."
Start-Process -FilePath $mavenCommand.Source -ArgumentList @("spring-boot:run","-Dspring-boot.run.profiles=demo") -WorkingDirectory $PSScriptRoot

$ready = $false
for ($i = 0; $i -lt 60; $i++) {
    try {
        $health = Invoke-RestMethod "$baseUrl/api/health" -TimeoutSec 2
        if ($health.status -eq "UP") {
            $ready = $true
            break
        }
    } catch {
        Start-Sleep -Seconds 1
    }
}

if (-not $ready) {
    Write-Host "GovMesh did not become ready. Check the Maven process output."
    exit 1
}

Start-Process "$baseUrl/"
Write-Host ""
Write-Host "Demo control room: $baseUrl/"
