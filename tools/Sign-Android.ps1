# Sign a local release APK with a reusable development identity protected by Windows DPAPI.
[CmdletBinding()]
param(
    [string]$KeyHome = (Join-Path $env:LOCALAPPDATA 'AgentScreenBuild\signing'),
    [string]$BuildTools = '35.0.0',
    [string]$Destination = 'release'
)
$ErrorActionPreference = 'Stop'
$Project = Split-Path -Parent $PSScriptRoot
$InputApk = Join-Path $Project 'app\build\outputs\apk\release\app-release-unsigned.apk'
if (!(Test-Path -LiteralPath $InputApk)) { throw 'Build the release APK first.' }
$Sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $Project '.local\sdk' }
$ToolDir = Join-Path $Sdk "build-tools\$BuildTools"
$KeyTool = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\keytool.exe' } else { 'keytool.exe' }
$Dist = Join-Path $Project $Destination
New-Item -ItemType Directory -Force -Path $Dist, $KeyHome | Out-Null
$OutApk = Join-Path $Dist 'AgentScreen.apk'
$Key = Join-Path $KeyHome 'local-release.p12'
$Protected = Join-Path $KeyHome 'local-release.dpapi'
if ((Test-Path -LiteralPath $Key) -ne (Test-Path -LiteralPath $Protected)) {
    throw 'Signing files incomplete. Restore the original local-release files before rebuilding.'
}
$oldPass = $env:AGENT_SCREEN_SIGNING_PASSWORD
try {
    if (!(Test-Path -LiteralPath $Key)) {
        $bytes = New-Object byte[] 32
        $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $generator.GetBytes($bytes) } finally { $generator.Dispose() }
        $env:AGENT_SCREEN_SIGNING_PASSWORD = [Convert]::ToBase64String($bytes)
        $Secure = ConvertTo-SecureString -AsPlainText -Force -String $env:AGENT_SCREEN_SIGNING_PASSWORD
        ConvertFrom-SecureString $Secure | Set-Content -LiteralPath $Protected -Encoding ASCII
        & $KeyTool -genkeypair -alias screen -keystore $Key -storetype PKCS12 -keyalg RSA -keysize 3072 -validity 10000 -storepass:env AGENT_SCREEN_SIGNING_PASSWORD -keypass:env AGENT_SCREEN_SIGNING_PASSWORD -dname 'CN=Agent Screen Local Build'
        if ($LASTEXITCODE) { throw 'Failed to generate local Android signing key.' }
    }
    $Secure = Get-Content -LiteralPath $Protected | ConvertTo-SecureString
    $env:AGENT_SCREEN_SIGNING_PASSWORD = ([System.Net.NetworkCredential]::new('screen',$Secure)).Password
    & "$ToolDir\zipalign.exe" -c -P 16 4 $InputApk
    if ($LASTEXITCODE) { throw 'Input APK is not aligned.' }
    & "$ToolDir\apksigner.bat" sign --ks $Key --ks-key-alias screen --ks-pass env:AGENT_SCREEN_SIGNING_PASSWORD --v4-signing-enabled false --out $OutApk $InputApk
    if ($LASTEXITCODE) { throw 'Signing failed.' }
    & "$ToolDir\apksigner.bat" verify --verbose --print-certs $OutApk
    if ($LASTEXITCODE) { throw 'Signature verification failed.' }
    Get-FileHash -Algorithm SHA256 -LiteralPath $OutApk
} finally {
    $env:AGENT_SCREEN_SIGNING_PASSWORD = $oldPass
}
