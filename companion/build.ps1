[CmdletBinding()]
param(
    [switch]$Live,
    [string]$ZxingJar,
    [string]$Destination = 'release'
)

$ErrorActionPreference = 'Stop'
$Project = Split-Path -Parent $PSScriptRoot
$Portable = Join-Path $Project '.local\go-tools'
if ($ZxingJar) { $ZxingJar = (Resolve-Path -LiteralPath $ZxingJar).Path }
$Saved = @{}
foreach ($Name in @('Path','GOPATH','GOCACHE','GOWORK','CGO_ENABLED','GOARCH','AGENT_SCREEN_LIVE_TEST','AGENT_SCREEN_ZXING')) {
    $Saved[$Name] = [Environment]::GetEnvironmentVariable($Name, 'Process')
}

function Invoke-ProjectGo {
    & go.exe @args
    if ($LASTEXITCODE -ne 0) { throw "Go command failed ($LASTEXITCODE)" }
}

Push-Location -LiteralPath $PSScriptRoot
try {
    if (-not (Get-Command go.exe -ErrorAction SilentlyContinue)) {
        if (-not (Test-Path -LiteralPath "$Portable\go\bin\go.exe")) {
            throw 'Install Go 1.26 or newer and retry.'
        }
        $env:Path = "$Portable\go\bin;$env:Path"
        $env:GOPATH = "$Portable\workspace"
        $env:GOCACHE = "$Portable\cache"
    }
    $env:GOWORK='off'
    $env:CGO_ENABLED='0'
    $env:GOARCH='amd64'
    $env:AGENT_SCREEN_LIVE_TEST = if ($Live) { '1' } else { '0' }
    $env:AGENT_SCREEN_ZXING = ''
    if ($ZxingJar) {
        $env:AGENT_SCREEN_ZXING = $ZxingJar
        if (-not (Get-Command javac.exe -ErrorAction SilentlyContinue)) {
            $env:Path = "$Project\.local\java\bin;$env:Path"
        }
    }
    Invoke-ProjectGo version
    Invoke-ProjectGo mod download
    Invoke-ProjectGo mod verify
    Invoke-ProjectGo run ./cmd/resources
    Invoke-ProjectGo vet ./...
    Invoke-ProjectGo test -count=1 -v ./...
    $OutDir = Join-Path $Project $Destination
    New-Item -ItemType Directory -Path $OutDir -Force | Out-Null
    $Output = Join-Path $OutDir 'AgentScreen.exe'
    Invoke-ProjectGo build -trimpath -buildvcs=false '-ldflags=-s -w -H=windowsgui' -o $Output .
    Get-FileHash -Algorithm SHA256 -LiteralPath $Output
}
finally {
    Pop-Location
    foreach ($Name in $Saved.Keys) {
        [Environment]::SetEnvironmentVariable($Name,$Saved[$Name],'Process')
    }
}
