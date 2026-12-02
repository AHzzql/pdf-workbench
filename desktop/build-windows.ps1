$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$release = Join-Path $root 'output/desktop'
$source = Join-Path $PSScriptRoot 'windows/Paperwork.cs'
$match = [regex]::Match([IO.File]::ReadAllText($source), 'AssemblyVersion\("([0-9.]+)"\)')
if (!$match.Success) { throw 'Desktop version was not found in Paperwork.cs' }
$version = ([version]$match.Groups[1].Value).ToString(3)
$stem = "Paperwork-Windows-x64-$version"
$app = Join-Path $release $stem
New-Item -ItemType Directory -Force -Path $app | Out-Null

$compiler = Join-Path $env:WINDIR 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
$executable = Join-Path $app 'Paperwork.exe'
& $compiler /nologo /optimize+ /codepage:65001 /target:winexe /platform:x64 "/out:$executable" /reference:System.Windows.Forms.dll /reference:System.Drawing.dll /reference:System.Net.Http.dll $source
if ($LASTEXITCODE -ne 0) { throw 'Windows desktop build failed' }

$readme = Join-Path $app '使用说明.md'
Copy-Item -Force -LiteralPath (Join-Path $PSScriptRoot 'README.md') -Destination $readme
$standalone = Join-Path $release "$stem.exe"
Copy-Item -Force -LiteralPath $executable -Destination $standalone
$archive = Join-Path $release "$stem.zip"
Compress-Archive -LiteralPath $executable, $readme -DestinationPath $archive -Force
foreach ($file in @($standalone, $archive)) {
    $checksum = Get-FileHash -Algorithm SHA256 -LiteralPath $file
    Set-Content -Encoding ascii -LiteralPath ($file + '.sha256') -Value ($checksum.Hash + '  ' + (Split-Path -Leaf $file))
}
Write-Output "Windows desktop EXE: $standalone"
Write-Output "Windows desktop ZIP: $archive"

$edge = Join-Path ${env:ProgramFiles(x86)} 'Microsoft\Edge\Application\msedge.exe'
if (Test-Path -LiteralPath $edge) {
    $profile = Join-Path $release 'Paperwork-Local-Data\EdgeApp'
    $link = Join-Path $release 'Paperwork-Desktop.lnk'
    $shell = New-Object -ComObject WScript.Shell
    $shortcut = $shell.CreateShortcut($link)
    $shortcut.TargetPath = $edge
    $shortcut.Arguments = '--app="http://127.0.0.1:5182/#/text" --user-data-dir="' + $profile + '" --no-first-run --no-default-browser-check'
    $shortcut.WorkingDirectory = $release
    $shortcut.IconLocation = "$edge,0"
    $shortcut.Description = 'Paperwork 本机桌面入口 · 新版 5182'
    $shortcut.Save()
    Write-Output "Windows desktop shortcut: $link"
}
