# Ship a directly usable folder. Never repackage or overwrite the v1 dist folder.
[CmdletBinding()]
param()
$ErrorActionPreference = 'Stop'
$Root = (Resolve-Path -LiteralPath (Split-Path -Parent $PSScriptRoot)).Path
$Release = Join-Path $Root 'release'
$Assets = Join-Path $Release 'assets'
$Guide = -join ([char[]](0x4f7f,0x7528,0x8bf4,0x660e))
$Text = [Text.UTF8Encoding]::new($false)
$Checks = @()
foreach ($Name in @('AgentScreen.exe','AgentScreen.apk')) {
    $Path = Join-Path $Release $Name
    if (!(Test-Path -LiteralPath $Path -PathType Leaf)) {throw "Missing artifact: $Name"}
    $Checks += (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()+'  '+$Name
}
New-Item -ItemType Directory -Path $Assets -Force | Out-Null
$Page = [IO.File]::ReadAllText((Join-Path $Root 'docs\guide.html'))
foreach ($File in @('themes.png','widget-demo.mp4','widget-wide.png','windows-link.png')) {
    $Source = Join-Path $Root "docs\$File"
    $Target = Join-Path $Assets $File
    Copy-Item -LiteralPath $Source -Destination $Target -Force
    if ((Get-FileHash -LiteralPath $Source).Hash -ne (Get-FileHash -LiteralPath $Target).Hash) {throw "Failed to copy $File"}
    $Page = $Page.Replace('"'+$File+'"','"assets/'+$File+'"')
}
$Licenses = @('LICENSE','companion\THIRD_PARTY_NOTICES.txt','app\src\main\assets\DM-Sans-OFL.txt','app\src\main\assets\ZXing-LICENSE.txt')
$All = foreach ($Path in $Licenses) { [IO.File]::ReadAllText((Join-Path $Root $Path)) }
[IO.File]::WriteAllText((Join-Path $Assets 'LICENSES.txt'),($All -join ([Environment]::NewLine*3)),$Text)
$Page = $Page.Replace('"../LICENSE"','"assets/LICENSES.txt"')
[IO.File]::WriteAllLines((Join-Path $Assets 'SHA256SUMS.txt'),[string[]]$Checks,[Text.Encoding]::ASCII)
[IO.File]::WriteAllText((Join-Path $Release "$Guide.html"),$Page,$Text)
foreach ($Ref in [regex]::Matches($Page,'(?:src|href)="(assets/[^"]+)"')) {
    if (!(Test-Path -LiteralPath (Join-Path $Release $Ref.Groups[1].Value) -PathType Leaf)){throw "Missing local reference $Ref"}
}
if (Get-ChildItem -LiteralPath $Release -Recurse -File -Filter '*.zip'){throw 'Unexpected archive in release'}
Write-Output "Verified unpacked files in $Release"
