param(
    [string]$JdkHome = (Join-Path $PSScriptRoot '../jdk-17.0.21.1+2'),
    [string]$SdkRoot = (Join-Path $PSScriptRoot '../android-sdk')
)

$ErrorActionPreference = 'Stop'
$JdkHome = (Resolve-Path -LiteralPath $JdkHome).Path
$SdkRoot = (Resolve-Path -LiteralPath $SdkRoot).Path
$tools = Join-Path $SdkRoot 'build-tools/36.0.0'
$android = Join-Path $SdkRoot 'platforms/android-36/android.jar'
$build = Join-Path $PSScriptRoot 'build'
$run = Join-Path $build ([Guid]::NewGuid().ToString('N'))
$dist = Join-Path $PSScriptRoot 'dist'
$dependencies = Join-Path $build 'dependencies'
$shizukuVersion = '13.1.5'
$shizukuChecksums = [ordered]@{
    api = '4DEF9BDE498EF8626614C2FC5DB9AF4749C86F16F6C33E3F5658D35E70BAB59B'
    provider = 'B0F18CD9812464EC171C53CAC93A819FE411718A3965C311F01EB4DE265381B3'
    aidl = '33FE7191CDD69FCB66D649264F3B0C47ACB2F3D6343AFC05B98DBBFF6F221963'
    shared = '4659642C9339BE0A26E9C65BB8648F7AD6D8F4A465F557993CCBC78802381635'
}

function Invoke-BuildTool([string]$Tool, [string[]]$Arguments) {
    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build tool failed ($LASTEXITCODE): $Tool" }
}

function Get-Dependency([string]$File, [string]$Url, [string]$Sha256) {
    $cached = Join-Path $dependencies $File
    if ((Test-Path -LiteralPath $cached) -and (Get-FileHash -LiteralPath $cached).Hash -eq $Sha256) {
        return $cached
    }
    $download = Join-Path $run $File
    Invoke-BuildTool 'curl.exe' @('--fail', '--silent', '--show-error', '--location', '--output', $download, $Url)
    if ((Get-FileHash -LiteralPath $download).Hash -ne $Sha256) {
        throw "Unexpected SHA-256 for $File"
    }
    Move-Item -LiteralPath $download -Destination $cached -Force
    return $cached
}

$oldJava = $env:JAVA_HOME
try {
    $env:JAVA_HOME = $JdkHome
    New-Item -ItemType Directory -Force -Path $run, "$run/classes", "$run/dex", "$run/generated", $dist, $dependencies | Out-Null
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $shizuku = @()
    foreach ($library in $shizukuChecksums.Keys) {
        $file = "$library-$shizukuVersion.aar"
        $archivePath = Get-Dependency $file "https://repo.maven.apache.org/maven2/dev/rikka/shizuku/$library/$shizukuVersion/$file" $shizukuChecksums[$library]
        $archive = [IO.Compression.ZipFile]::OpenRead($archivePath)
        try {
            $classes = Join-Path $run "$library-$shizukuVersion.jar"
            [IO.Compression.ZipFileExtensions]::ExtractToFile($archive.GetEntry('classes.jar'), $classes)
            $shizuku += $classes
        } finally {
            $archive.Dispose()
        }
    }
    $annotations = Get-Dependency 'annotation-1.3.0.jar' 'https://dl.google.com/dl/android/maven2/androidx/annotation/annotation/1.3.0/annotation-1.3.0.jar' '97DC45AFEFE3A1E421DA42B8B6E9F90491477C45FC6178203E3A5E8A05EE8553'
    Invoke-BuildTool "$tools/aapt2.exe" @('compile', '--dir', "$PSScriptRoot/res", '-o', "$run/resources.zip")
    Invoke-BuildTool "$tools/aapt2.exe" @('link', '-o', "$run/app.apk", '--manifest', "$PSScriptRoot/AndroidManifest.xml", '-I', $android, '--java', "$run/generated", "$run/resources.zip")
    $aidlRoot = Join-Path $PSScriptRoot 'aidl'
    $aidlSource = Join-Path $aidlRoot 'dev/codex/wasdoplus/IWasdoInputService.aidl'
    Invoke-BuildTool "$tools/aidl.exe" @('--lang=java', '--min_sdk_version=30', '-I', $aidlRoot, '-p', "$SdkRoot/platforms/android-36/framework.aidl", '-o', "$run/generated", $aidlSource)

    $sources = @(Get-ChildItem -LiteralPath "$PSScriptRoot/src", "$run/generated" -Recurse -Filter '*.java' | ForEach-Object FullName)
    $classpath = (@($android, $annotations) + $shizuku) -join [IO.Path]::PathSeparator
    Invoke-BuildTool "$JdkHome/bin/javac.exe" (@('--release', '11', '-encoding', 'UTF-8', '-classpath', $classpath, '-d', "$run/classes") + $sources)
    Invoke-BuildTool "$JdkHome/bin/jar.exe" @('cf', "$run/classes.jar", '-C', "$run/classes", '.')
    Invoke-BuildTool "$tools/d8.bat" (@('--min-api', '30', '--lib', $android, '--lib', $annotations, '--output', "$run/dex", "$run/classes.jar") + $shizuku)
    $dex = @(Get-ChildItem -LiteralPath "$run/dex" -Filter '*.dex' | ForEach-Object { '-C'; "$run/dex"; $_.Name })
    Invoke-BuildTool "$JdkHome/bin/jar.exe" (@('uf', "$run/app.apk") + $dex)
    if (Test-Path -LiteralPath "$PSScriptRoot/assets") {
        Invoke-BuildTool "$JdkHome/bin/jar.exe" @('uf', "$run/app.apk", '-C', $PSScriptRoot, 'assets')
    }
    Invoke-BuildTool "$tools/zipalign.exe" @('-f', '4', "$run/app.apk", "$run/aligned.apk")

    $keystore = Join-Path $build 'debug.keystore'
    if (-not (Test-Path -LiteralPath $keystore)) {
        Invoke-BuildTool "$JdkHome/bin/keytool.exe" @('-genkeypair', '-keystore', $keystore, '-storepass', 'android', '-alias', 'androiddebugkey', '-keypass', 'android', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000', '-dname', 'CN=Key Mapping Plus Local Debug')
    }
    $apk = Join-Path $dist 'wasdo-plus.apk'
    $signed = Join-Path $run 'signed.apk'
    Invoke-BuildTool "$tools/apksigner.bat" @('sign', '--ks', $keystore, '--ks-pass', 'pass:android', '--key-pass', 'pass:android', '--out', $signed, "$run/aligned.apk")
    Invoke-BuildTool "$tools/apksigner.bat" @('verify', '--verbose', $signed)
    Invoke-BuildTool "$tools/zipalign.exe" @('-c', '4', $signed)
    if (Test-Path -LiteralPath $apk) {
        [IO.File]::Replace($signed, $apk, (Join-Path $run 'previous.apk'))
    } else {
        [IO.File]::Move($signed, $apk)
    }
    Write-Output $apk
} finally {
    $env:JAVA_HOME = $oldJava
    if ((Split-Path -Parent $run) -eq $build -and (Test-Path -LiteralPath $run)) {
        Remove-Item -LiteralPath $run -Recurse -Force
    }
}
