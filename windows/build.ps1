param([string]$OutDir = (Join-Path $PSScriptRoot 'out'))
$ErrorActionPreference = 'Stop'
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (-not (Test-Path -LiteralPath $csc)) {
    $csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework\v4.0.30319\csc.exe'
}
New-Item -ItemType Directory -Path $OutDir -Force | Out-Null
$output = Join-Path $OutDir 'RimeNasSync.exe'
& $csc /nologo /target:winexe /platform:anycpu /debug- /optimize+ /codepage:65001 "/out:$output" /r:System.Windows.Forms.dll /r:System.Drawing.dll /r:System.Security.dll /r:System.Web.Extensions.dll /r:Microsoft.CSharp.dll (Join-Path $PSScriptRoot 'Sync.cs') (Join-Path $PSScriptRoot 'App.cs')
if ($LASTEXITCODE -ne 0) { throw 'Windows build failed' }
Get-FileHash -Algorithm SHA256 -LiteralPath $output
