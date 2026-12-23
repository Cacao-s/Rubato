# Rubato - the Windows counterpart of the Makefile: same targets, same commands.
#
#   .\make.ps1 setup                    check for the JDK and the Android SDK
#   .\make.ps1 run                      install the debug build on the connected device and launch it
#   .\make.ps1 check                    everything CI gates on; run before push or tag
#   .\make.ps1 release -Version x.y.z   signed AAB for Google Play
#
# JAVA_HOME and ANDROID_HOME win when set; otherwise both come from -AndroidTools,
# like tools/scripts/store-screenshots.py. Written for Windows PowerShell 5.1.

param(
    [Parameter(Position = 0)][string]$Target = 'help',
    [string]$Version = '',
    [string]$AndroidTools = 'D:\git\Android'
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

if (-not $env:JAVA_HOME) { $env:JAVA_HOME = Join-Path $AndroidTools 'jdk17' }
if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = Join-Path $AndroidTools 'sdk' }

$Targets = [ordered]@{
    'help'        = 'Show this help'
    'setup'       = 'Check for the JDK and the Android SDK'
    'generate'    = 'Regenerate the strings.xml files from shared/i18n/strings.json'
    'build'       = 'Debug APK'
    'run'         = 'Install the debug build on the connected device and launch it'
    'test'        = 'Unit tests'
    'test-device' = 'Instrumented tests on the connected device, as a side-by-side .perf app'
    'check'       = 'Everything CI gates on (translations, unit tests, debug and release builds, no INTERNET permission)'
    'clean'       = 'Remove build output'
    'release'     = 'Signed AAB for Google Play; needs -Version x.y.z'
}

# Native commands do not throw on failure; stop on the first non-zero exit like make.
function Step {
    $exe, $rest = $args
    & $exe @rest
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

function Fail([string]$Message, [int]$Code) {
    [Console]::Error.WriteLine($Message)
    exit $Code
}

function Gradle {
    Push-Location (Join-Path $PSScriptRoot 'android')
    try { Step (Join-Path $PSScriptRoot 'android\gradlew.bat') '--console=plain' @args } finally { Pop-Location }
}

# The bash that ships with Git: a bare `bash` can be WSL's, which sees neither the JDK nor the SDK.
function Do-Check {
    $bash = Join-Path (git --exec-path) '..\..\..\bin\bash.exe'
    if (-not (Test-Path $bash)) { Fail "No Git for Windows bash at $bash" 1 }
    Step $bash tools/ci/android.sh
}

switch ($Target) {
    'help' {
        foreach ($k in $Targets.Keys) { Write-Host ('  {0,-12} {1}' -f $k, $Targets[$k]) }
    }
    'setup' {
        if (-not (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { Fail "No JDK at $env:JAVA_HOME; set JAVA_HOME" 1 }
        if (-not (Test-Path (Join-Path $env:ANDROID_HOME 'platform-tools'))) { Fail "No Android SDK at $env:ANDROID_HOME; set ANDROID_HOME" 1 }
    }
    'generate' { Step python -I tools/codegen/i18n.py }
    'build'    { Gradle ':app:assembleDebug' }
    'run' {
        Gradle ':app:installDebug'
        Step (Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe') shell am start -W -n com.ruru.rubato/.MainActivity
    }
    'test'        { Gradle ':core:test' ':app:testDebugUnitTest' }
    'test-device' { Gradle '--init-script' '..\tools\android\side-by-side.init.gradle' ':app:connectedDebugAndroidTest' }
    'check'       { Do-Check }
    'clean'       { Gradle clean }
    'release' {
        if (-not $Version) { Fail 'Version is required: .\make.ps1 release -Version x.y.z' 2 }
        $app = (Select-String -Path 'android\app\build.gradle.kts' -Pattern '^\s*versionName = "(.*)"').Matches[0].Groups[1].Value
        if ($app -ne $Version) { Fail "versionName is $app, not $Version" 1 }
        if (-not (Test-Path 'android\keystore.properties')) { Fail 'android\keystore.properties is missing; the AAB would be debug-signed' 1 }
        Do-Check
        Gradle ':app:bundleRelease'
        Write-Host 'Built android\app\build\outputs\bundle\release\app-release.aab'
    }
    default { Fail "Unknown target '$Target'. Run .\make.ps1 help" 2 }
}
