param([Parameter(Mandatory=$true)][string]$SchemaZip, [string]$OutDir = (Join-Path $PSScriptRoot 'out'))
$ErrorActionPreference = 'Stop'
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (-not (Test-Path -LiteralPath $csc)) {
    $csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework\v4.0.30319\csc.exe'
}
New-Item -ItemType Directory -Path $OutDir -Force | Out-Null
$output = Join-Path $OutDir 'Install.exe'
$manifest = Join-Path $PSScriptRoot 'install.manifest'
$resource = Join-Path $OutDir ('schema-' + [Guid]::NewGuid().ToString('N') + '.bin')
$schema = (Get-Item -LiteralPath $SchemaZip).FullName
$digest = [System.Security.Cryptography.SHA256]::Create()
try {
    $stream = [System.IO.File]::OpenRead($schema)
    try { [System.IO.File]::WriteAllBytes($resource, $digest.ComputeHash($stream)) } finally { $stream.Dispose() }
    & $csc /nologo /target:winexe /platform:anycpu /debug- /optimize+ /codepage:65001 "/out:$output" "/win32manifest:$manifest" "/resource:$resource,schema.sha256" /r:System.Windows.Forms.dll /r:System.Security.dll /r:System.IO.Compression.dll (Join-Path $PSScriptRoot 'Install.cs')
    if ($LASTEXITCODE -ne 0) { throw 'Installer build failed' }
} finally {
    $digest.Dispose()
    if (Test-Path -LiteralPath $resource) { Remove-Item -LiteralPath $resource -Force }
}
Get-FileHash -Algorithm SHA256 -LiteralPath $output
