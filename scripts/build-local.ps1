param(
    [switch]$Install,
    [switch]$SkipTests,
    [string]$SdkPath = "D:\Android\Sdk",
    [string]$JavaPath = "D:\DevEco Studio\jbr",
    [string]$GradleHome = "D:\Android\gradle_cache"
)

$ErrorActionPreference = "Stop"
$projectDir = Split-Path -Parent $PSScriptRoot

$env:JAVA_HOME = $JavaPath
$env:ANDROID_HOME = $SdkPath
$env:ANDROID_SDK_ROOT = $SdkPath
$env:GRADLE_USER_HOME = $GradleHome
$env:PATH = "$JavaPath\bin;$SdkPath\platform-tools;$env:PATH"

$tasks = if ($SkipTests) {
    @(":app:assembleDebug")
} else {
    @(":app:testDebugUnitTest", ":app:testReleaseUnitTest", ":app:assembleDebug", ":app:lintDebug")
}

Push-Location $projectDir
try {
    & ".\gradlew.bat" --no-daemon --console=plain -g $GradleHome @tasks
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    $apk = Join-Path $projectDir "app\build\outputs\apk\debug\app-debug.apk"
    Write-Host "APK ready: $apk" -ForegroundColor Green
    if ($Install) {
        & (Join-Path $SdkPath "platform-tools\adb.exe") install -r $apk
    }
} finally {
    Pop-Location
}
