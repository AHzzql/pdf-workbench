$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$version = (Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'package.json') | ConvertFrom-Json).version
$release = Join-Path $root "output/desktop/$version"
$buildTemp = Join-Path $root 'output/desktop-build-cache/tmp'

& npm --prefix (Join-Path $root 'frontend') run build
if ($LASTEXITCODE -ne 0) { throw 'Workbench build failed' }

Push-Location -LiteralPath $PSScriptRoot
$previousTemp = $env:TEMP
$previousTmp = $env:TMP
try {
    New-Item -ItemType Directory -Force -Path $buildTemp | Out-Null
    $env:TEMP = $buildTemp
    $env:TMP = $buildTemp
    & npm run package:windows
    if ($LASTEXITCODE -ne 0) { throw 'Windows desktop build failed' }
} finally {
    $env:TEMP = $previousTemp
    $env:TMP = $previousTmp
    Pop-Location
}

foreach ($name in @("Paperwork-Windows-x64-$version-Setup.exe", "Paperwork-Windows-x64-$version.zip")) {
    $file = Join-Path $release $name
    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $file).Hash
    Set-Content -Encoding ascii -LiteralPath ($file + '.sha256') -Value "$hash  $name"
    Write-Output $file
}
