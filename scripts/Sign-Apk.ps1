[CmdletBinding()]
param(
    [Parameter(Mandatory)] [string]$UnsignedApk,
    [Parameter(Mandatory)] [string]$OutputApk,
    [string]$KeyStorePath = (Join-Path $env:USERPROFILE '.weatherflow-private\weatherflow-release.p12'),
    [ValidatePattern('^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$')]
    [string]$Alias = 'weatherflow-release',
    [string]$ExpectedSignerSha256,
    [string]$SdkRoot,
    [ValidatePattern('^\d+\.\d+\.\d+$')] [string]$BuildToolsVersion = '35.0.0'
)
. (Join-Path $PSScriptRoot 'SigningCommon.ps1')

$inputApk = (Get-Item -LiteralPath $UnsignedApk -ErrorAction Stop).FullName
$output = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputApk)
if ([IO.Path]::GetExtension($output) -ne '.apk' -or (Test-Path -LiteralPath $output)) {
    throw 'Supply a new output path ending in .apk; existing files are not overwritten.'
}
$keystore = Get-WeatherFlowSigningKeyPath $KeyStorePath
if (-not (Test-Path -LiteralPath $keystore -PathType Leaf)) { throw 'Local signing key was not found.' }
$keyItem = Get-Item -LiteralPath $keystore -Force
if (([int]$keyItem.Attributes -band [int][IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Use the real key file, not a link.' }

$sdk = Get-WeatherFlowAndroidSdk $SdkRoot
$zipalign = Get-WeatherFlowBuildTool $sdk $BuildToolsVersion 'zipalign.exe'
$apksigner = Get-WeatherFlowBuildTool $sdk $BuildToolsVersion 'apksigner.bat'
$parent = Split-Path -Parent $output
if (-not (Test-Path -LiteralPath $parent -PathType Container)) { throw 'Create the output directory first.' }
$id = [Guid]::NewGuid().ToString('N')
$aligned = Join-Path $parent ("wf-aligned-$id.apk")
$signed = Join-Path $parent ("wf-signed-$id.apk")

# A debug APK is signed already. Reject it rather than accidentally resigning it.
$oldPreference = $ErrorActionPreference
try {
    $ErrorActionPreference = 'Continue'
    & $apksigner verify $inputApk 2>&1 | Out-Null
    $inputSignatureCode = $LASTEXITCODE
} finally {
    $ErrorActionPreference = $oldPreference
}
if ($inputSignatureCode -eq 0) { throw 'Input APK is signed already. Choose the unsigned release APK, not debug.' }

try {
    & $zipalign -P 16 4 $inputApk $aligned
    if ($LASTEXITCODE -ne 0) { throw 'zipalign failed; APK was not signed.' }

    # Password is prompted locally; no command-line, environment, or GitHub secret.
    & $apksigner sign --ks $keystore --ks-type PKCS12 --ks-key-alias $Alias --min-sdk-version 26 --v4-signing-enabled false --out $signed $aligned
    if ($LASTEXITCODE -ne 0) { throw 'apksigner failed; no output was published.' }

    & (Join-Path $PSScriptRoot 'Verify-Apk.ps1') -ApkPath $signed -SdkRoot $sdk -BuildToolsVersion $BuildToolsVersion -ExpectedSignerSha256 $ExpectedSignerSha256
    [IO.File]::Move($signed, $output)
    Write-Host ('Signed and verified: ' + $output)
} finally {
    foreach ($p in @($aligned, $signed)) {
        if (Test-Path -LiteralPath $p -PathType Leaf) { Remove-Item -LiteralPath $p -Force }
    }
}

