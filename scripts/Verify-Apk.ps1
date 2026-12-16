[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string]$ApkPath,
    [string]$ExpectedSignerSha256,
    [string]$SdkRoot,
    [ValidatePattern('^\d+\.\d+\.\d+$')] [string]$BuildToolsVersion = '35.0.0'
)
. (Join-Path $PSScriptRoot 'SigningCommon.ps1')

$apk = (Get-Item -LiteralPath $ApkPath -ErrorAction Stop).FullName
$zipalign = Get-WeatherFlowBuildTool $SdkRoot $BuildToolsVersion 'zipalign.exe'
$apksigner = Get-WeatherFlowBuildTool $SdkRoot $BuildToolsVersion 'apksigner.bat'

& $zipalign -c -P 16 4 $apk
if ($LASTEXITCODE -ne 0) { throw 'APK alignment verification failed.' }
$result = & $apksigner verify --min-sdk-version 26 --verbose --print-certs $apk
if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }

$certs = @([regex]::Matches(($result -join [Environment]::NewLine), '(?im)^\s*Signer #\d+ certificate SHA-256 digest:\s*([A-Fa-f0-9]{64})\s*$') | ForEach-Object { $_.Groups[1].Value.ToUpperInvariant() })
if ($certs.Count -ne 1) { throw 'Expected exactly one signer certificate.' }
if ($ExpectedSignerSha256) {
    $expected = ($ExpectedSignerSha256 -replace '[:\s]', '').ToUpperInvariant()
    if ($expected -notmatch '^[0-9A-F]{64}$' -or $expected -ne $certs[0]) { throw 'APK signer does not match the expected SHA-256 fingerprint.' }
}
Write-Output ('Signer SHA-256: ' + $certs[0])
Write-Output ('APK SHA-256:    ' + (Get-FileHash -Algorithm SHA256 -LiteralPath $apk).Hash)

