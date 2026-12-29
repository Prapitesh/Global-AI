Set-Location $PSScriptRoot
$env:DB_URL='jdbc:postgresql://localhost:5432/global'
$env:DB_USER='postgres'
if (!(Test-Path 'config/db-local.properties') -and !$env:DB_PASSWORD) {
    $secure=Read-Host 'Enter PostgreSQL password (hidden)' -AsSecureString
    $env:DB_PASSWORD=[System.Net.NetworkCredential]::new('', $secure).Password
}
try { mvn spring-boot:run "-Dspring-boot.run.profiles=live" } finally { Remove-Item Env:DB_PASSWORD -ErrorAction SilentlyContinue }
