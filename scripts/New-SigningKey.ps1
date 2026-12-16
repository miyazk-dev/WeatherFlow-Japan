[CmdletBinding()]
param(
    [string]$KeyStorePath = (Join-Path $env:USERPROFILE '.weatherflow-private\weatherflow-release.p12'),
    [ValidatePattern('^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$')]
    [string]$Alias = 'weatherflow-release'
)
. (Join-Path $PSScriptRoot 'SigningCommon.ps1')

$path = Get-WeatherFlowSigningKeyPath $KeyStorePath
if (Test-Path -LiteralPath $path) { throw 'Key file already exists; it will not be replaced.' }

$keytool = Get-WeatherFlowKeyTool
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $path) | Out-Null

# keytool prompts on the local console; no password is passed in command arguments.
& $keytool -genkeypair -keystore $path -storetype PKCS12 -alias $Alias -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -validity 10950 -dname 'CN=WeatherFlow Japan Android Release'
if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $path -PathType Leaf)) {
    throw 'Key generation failed. Do not reuse a partially created file without inspecting it.'
}
Write-Host 'Key generated locally. Back it up securely offline. Never add the key or password to GitHub.'

