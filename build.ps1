param(
    [Parameter(Mandatory)][string] $Jdk,
    [Parameter(Mandatory)][string] $PlatformJar,
    [Parameter(Mandatory)][string] $BuildTools,
    [Parameter(Mandatory)][string] $SigningStore,
    [Parameter(Mandatory)][string] $Output
)
$ErrorActionPreference = 'Stop'
$Jdk = (Resolve-Path -LiteralPath $Jdk).Path
$PlatformJar = (Resolve-Path -LiteralPath $PlatformJar).Path
$BuildTools = (Resolve-Path -LiteralPath $BuildTools).Path
$SigningStore = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($SigningStore)
$Output = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Output)
$env:JAVA_HOME = $Jdk
if (!$env:PB40_STORE_PASS) { throw 'Set PB40_STORE_PASS before building.' }
$work = Join-Path ([IO.Path]::GetTempPath()) ('pb40-build-' + [guid]::NewGuid())
New-Item -ItemType Directory $work | Out-Null
New-Item -ItemType Directory "$work/generated", "$work/classes", "$work/dex" | Out-Null

function Run([string] $Executable, [string[]] $Arguments) {
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Executable failed with exit code $LASTEXITCODE." }
}

try {
    Run "$BuildTools/aapt2.exe" @('compile', '--dir', "$PSScriptRoot/res", '-o', "$work/resources.zip")
    Run "$BuildTools/aapt2.exe" @('link', '-I', $PlatformJar, '--manifest', "$PSScriptRoot/AndroidManifest.xml",
        '--java', "$work/generated", '-o', "$work/resources.apk", "$work/resources.zip")
    $sources = Get-ChildItem "$PSScriptRoot/src", "$work/generated" -Filter '*.java' -Recurse |
        ForEach-Object { $_.FullName }
    Run "$Jdk/bin/javac.exe" (@('--release', '11', '-encoding', 'UTF-8', '-cp', $PlatformJar,
        '-d', "$work/classes") + $sources)
    Run "$Jdk/bin/jar.exe" @('--create', '--file', "$work/classes.jar", '-C', "$work/classes", '.')
    Run "$Jdk/bin/java.exe" @('-cp', "$BuildTools/lib/d8.jar", 'com.android.tools.r8.D8',
        '--min-api', '31', '--lib', $PlatformJar, '--output', "$work/dex", "$work/classes.jar")
    Run "$Jdk/bin/jar.exe" @('--update', '--file', "$work/resources.apk", '-C', "$work/dex", 'classes.dex')
    Run "$BuildTools/zipalign.exe" @('-f', '4', "$work/resources.apk", "$work/aligned.apk")
    if (!(Test-Path -LiteralPath $SigningStore)) {
        New-Item -ItemType Directory -Force (Split-Path -Parent $SigningStore) | Out-Null
        Run "$Jdk/bin/keytool.exe" @('-genkeypair', '-storetype', 'PKCS12', '-keystore', $SigningStore,
            '-storepass:env', 'PB40_STORE_PASS', '-alias', 'pb40-test', '-keyalg', 'RSA', '-keysize', '3072',
            '-validity', '10000', '-dname', 'CN=PB40 Print Service Test Build')
    }
    New-Item -ItemType Directory -Force (Split-Path -Parent $Output) | Out-Null
    Run "$BuildTools/apksigner.bat" @('sign', '--ks', $SigningStore, '--ks-pass', 'env:PB40_STORE_PASS',
        '--ks-key-alias', 'pb40-test', '--out', $Output, "$work/aligned.apk")
    Run "$BuildTools/apksigner.bat" @('verify', '--verbose', $Output)
    Run "$BuildTools/zipalign.exe" @('-c', '4', $Output)
} finally {
    $resolved = (Resolve-Path -LiteralPath $work).Path
    $temp = [IO.Path]::GetTempPath().TrimEnd('\') + '\'
    if ($resolved.StartsWith($temp, [StringComparison]::OrdinalIgnoreCase) -and
            (Split-Path -Leaf $resolved) -match '^pb40-build-[0-9a-f-]{36}$') {
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
