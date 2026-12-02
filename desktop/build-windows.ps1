$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$release = Join-Path $root 'output/desktop'
$app = Join-Path $release 'Paperwork-Windows-x64'
$cache = Join-Path $root 'output/desktop-cache'
New-Item -ItemType Directory -Force -Path $app, $cache | Out-Null

$version = '1.0.4370.26'
$package = Join-Path $cache "microsoft.web.webview2.$version.nupkg"
$expected = '1C0DACAC84B70109B3FD42F90C53A0BA942ABC3A87590D7A4E0CCD86E4A06CF4'
if (!(Test-Path -LiteralPath $package)) {
    Invoke-WebRequest -UseBasicParsing -Uri "https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/$version/microsoft.web.webview2.$version.nupkg" -OutFile $package
}
if ((Get-FileHash -Algorithm SHA256 -LiteralPath $package).Hash -ne $expected) {
    throw "Microsoft WebView2 SDK package verification failed: $package"
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$files = [ordered]@{
    'lib/net462/Microsoft.Web.WebView2.Core.dll' = 'Microsoft.Web.WebView2.Core.dll'
    'lib/net462/Microsoft.Web.WebView2.WinForms.dll' = 'Microsoft.Web.WebView2.WinForms.dll'
    'runtimes/win-x64/native/WebView2Loader.dll' = 'WebView2Loader.dll'
    'LICENSE.txt' = 'WebView2-LICENSE.txt'
    'NOTICE.txt' = 'WebView2-NOTICE.txt'
}
$zip = [IO.Compression.ZipFile]::OpenRead($package)
try {
    foreach ($entry in $files.GetEnumerator()) {
        [IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry($entry.Key), (Join-Path $app $entry.Value), $true)
    }
} finally { $zip.Dispose() }

$compiler = Join-Path $env:WINDIR 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
$executable = Join-Path $app 'Paperwork.exe'
$core = Join-Path $app 'Microsoft.Web.WebView2.Core.dll'
$winforms = Join-Path $app 'Microsoft.Web.WebView2.WinForms.dll'
$source = Join-Path $PSScriptRoot 'windows/Paperwork.cs'
& $compiler /nologo /optimize+ /codepage:65001 /target:winexe /platform:x64 "/out:$executable" /reference:System.Windows.Forms.dll /reference:System.Drawing.dll "/reference:$core" "/reference:$winforms" $source
if ($LASTEXITCODE -ne 0) { throw 'Windows desktop build failed' }

Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'README.md') -Destination (Join-Path $app '使用说明.md')
$archive = Join-Path $release 'Paperwork-Windows-x64.zip'
Compress-Archive -Path (Join-Path $app '*') -DestinationPath $archive -Force
$verified = Get-FileHash -Algorithm SHA256 -LiteralPath $archive
Set-Content -Encoding ascii -LiteralPath ($archive + '.sha256') -Value ($verified.Hash + '  Paperwork-Windows-x64.zip')
Write-Output "Windows desktop ZIP: $archive"
