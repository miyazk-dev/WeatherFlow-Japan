Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Get-WeatherFlowAndroidSdk {
    param([string]$SdkRoot)
    $candidates = @($SdkRoot, $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)
    if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }
    foreach ($candidate in $candidates) {
        if ($candidate -and (Test-Path -LiteralPath $candidate -PathType Container)) {
            return (Get-Item -LiteralPath $candidate).FullName
        }
    }
    throw 'Android SDK not found. Pass -SdkRoot or set ANDROID_HOME.'
}

function Get-WeatherFlowBuildTool {
    param([string]$SdkRoot, [string]$BuildToolsVersion, [string]$Name)
    $directory = Join-Path (Get-WeatherFlowAndroidSdk $SdkRoot) ('build-tools\' + $BuildToolsVersion)
    $path = Join-Path $directory $Name
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw ('SDK Build-Tools {0}: {1} was not found.' -f $BuildToolsVersion, $Name)
    }
    return $path
}

function Get-WeatherFlowKeyTool {
    if ($env:JAVA_HOME) {
        $candidate = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
    }
    $cmd = Get-Command keytool.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    throw 'JDK keytool not found. Install JDK 17 and set JAVA_HOME.'
}

function Get-WeatherFlowSigningKeyPath {
    param([string]$KeyStorePath)
    $path = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($KeyStorePath)
    $project = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')).TrimEnd('\', '/')
    $directory = Split-Path -Parent $path
    if ($path.StartsWith($project + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Keep the signing key outside the project and Git checkout.'
    }
    # Reject other Git worktrees and directory symlinks/junctions on the key path.
    $current = $directory
    while ($current) {
        if (Test-Path -LiteralPath $current -PathType Container) {
            $item = Get-Item -Force -LiteralPath $current
            if (([int]$item.Attributes -band [int][IO.FileAttributes]::ReparsePoint) -ne 0) {
                throw 'Choose a key folder without a symlink or junction.'
            }
            if (Test-Path -LiteralPath (Join-Path $current '.git')) {
                throw 'The signing key must be outside all Git checkouts.'
            }
        }
        $current = Split-Path -Parent $current
    }
    return $path
}

