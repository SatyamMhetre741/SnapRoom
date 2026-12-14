# Start PostgreSQL with pgvector using OS environment variables
Write-Host "=========================================" -ForegroundColor Cyan
Write-Host "Starting PostgreSQL + pgvector" -ForegroundColor Cyan
Write-Host "=========================================" -ForegroundColor Cyan

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$ProjectRoot = Resolve-Path "$ScriptDir\.."

Set-Location $ProjectRoot

if (-not $env:POSTGRES_USER -or -not $env:POSTGRES_PASSWORD -or -not $env:POSTGRES_DB) {
    Write-Error "POSTGRES_USER, POSTGRES_PASSWORD, and POSTGRES_DB must be set in OS environment."
    exit 1
}

$pgPort = if ($env:POSTGRES_PORT) { $env:POSTGRES_PORT } else { "5433" }

# Start postgres container defined in docker-compose.yaml
docker compose up -d postgres

if ($LASTEXITCODE -eq 0) {
    Write-Host "`nPostgreSQL is running on 127.0.0.1:$pgPort" -ForegroundColor Green
    Write-Host "Database: $env:POSTGRES_DB | User: $env:POSTGRES_USER" -ForegroundColor Green
} else {
    Write-Host "`nFailed to start PostgreSQL with docker compose. Attempting direct docker run..." -ForegroundColor Yellow
    docker run -d `
      --name snaproom-db `
      -p "127.0.0.1:${pgPort}:5432" `
      -e "POSTGRES_USER=$env:POSTGRES_USER" `
      -e "POSTGRES_PASSWORD=$env:POSTGRES_PASSWORD" `
      -e "POSTGRES_DB=$env:POSTGRES_DB" `
      -v snaproom_pgdata:/var/lib/postgresql/data `
      -v "$ProjectRoot/db/init.sql:/docker-entrypoint-initdb.d/01_init.sql:ro" `
      pgvector/pgvector:pg16
}
