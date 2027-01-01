param(
    [switch]$Phase33Acceptance
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $repoRoot

$projectName = "workmark-integration-$([guid]::NewGuid().ToString('N').Substring(0, 10))"
$port = if ($env:WORKMARK_TEST_POSTGRES_PORT) { $env:WORKMARK_TEST_POSTGRES_PORT } else { "55432" }
$previousPostgresUrl = $env:WORKMARK_TEST_POSTGRES_URL
$previousPostgresUsername = $env:WORKMARK_TEST_POSTGRES_USERNAME
$previousPostgresPassword = $env:WORKMARK_TEST_POSTGRES_PASSWORD
$composeArgs = @(
    "compose",
    "--project-name", $projectName,
    "--file", "docker-compose.integration.yml"
)

$env:WORKMARK_TEST_POSTGRES_URL = "jdbc:postgresql://127.0.0.1:$port/postgres"
$env:WORKMARK_TEST_POSTGRES_USERNAME = "workmark_test"
$env:WORKMARK_TEST_POSTGRES_PASSWORD = "workmark_test_only"

$exitCode = 0
try {
    & docker @composeArgs up --detach --wait
    if ($LASTEXITCODE -ne 0) {
        throw "Unable to start the isolated PostgreSQL integration service."
    }

    if ($Phase33Acceptance) {
        & .\gradlew.bat phase33ReplicaAcceptance phase33WorkloadAcceptance --no-daemon --console=plain
    } else {
        & .\gradlew.bat clean test bootJar --no-daemon
    }
    $exitCode = $LASTEXITCODE
}
catch {
    Write-Error $_
    $exitCode = 1
}
finally {
    try {
        & docker @composeArgs down --volumes --remove-orphans
        if ($LASTEXITCODE -ne 0) {
            Write-Warning "The isolated integration Compose project did not shut down cleanly."
            if ($exitCode -eq 0) {
                $exitCode = $LASTEXITCODE
            }
        }
    } catch {
        Write-Warning "Unable to remove the isolated integration Compose project: $_"
        if ($exitCode -eq 0) {
            $exitCode = 1
        }
    }

    if ($null -eq $previousPostgresUrl) {
        if (Test-Path Env:WORKMARK_TEST_POSTGRES_URL) {
            Remove-Item Env:WORKMARK_TEST_POSTGRES_URL
        }
    } else {
        $env:WORKMARK_TEST_POSTGRES_URL = $previousPostgresUrl
    }
    if ($null -eq $previousPostgresUsername) {
        if (Test-Path Env:WORKMARK_TEST_POSTGRES_USERNAME) {
            Remove-Item Env:WORKMARK_TEST_POSTGRES_USERNAME
        }
    } else {
        $env:WORKMARK_TEST_POSTGRES_USERNAME = $previousPostgresUsername
    }
    if ($null -eq $previousPostgresPassword) {
        if (Test-Path Env:WORKMARK_TEST_POSTGRES_PASSWORD) {
            Remove-Item Env:WORKMARK_TEST_POSTGRES_PASSWORD
        }
    } else {
        $env:WORKMARK_TEST_POSTGRES_PASSWORD = $previousPostgresPassword
    }
}

exit $exitCode
