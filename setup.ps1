<#
.SYNOPSIS
    AT Home Assistant (Bot: AT) - Beginner-Friendly Windows Setup Script.
    Author: Aaryan Tyagi
    Run this in PowerShell (or double-click setup.bat) to build/install AT,
    configure Android permissions, push the offline Vosk wake-word model,
    set your free Gemini API key, and optionally configure SIP calls / Home Assistant.
#>
param(
    [string]$ApkPath = "",
    [string]$Serial = "",
    [string]$GeminiKey = "",
    [string]$ModelDir = "",
    [string]$HaUrl = "",
    [string]$HaToken = "",
    [string]$SipAccount = "",
    [string]$Contact = "",
    [switch]$SkipBuild,
    [switch]$OptimizeEcho
)

$ErrorActionPreference = "Stop"
$RepoRoot = $PSScriptRoot
$Pkg = "dev.at.robot"
$VoskUrl = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
$VoskName = "vosk-model-small-en-us-0.15"

function Step($msg) {
    Write-Host ""
    Write-Host "=== $msg ===" -ForegroundColor Cyan
}

function Ok($msg) {
    Write-Host "[OK] $msg" -ForegroundColor Green
}

function Warn($msg) {
    Write-Host "[!] $msg" -ForegroundColor Yellow
}

function Find-ToolPath([string]$ExeName, [string[]]$Candidates) {
    $cmd = Get-Command $ExeName -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    foreach ($c in $Candidates) {
        if ($c -and (Test-Path $c)) { return $c }
    }
    return $null
}

Step "1/7 Checking Windows prerequisites (ADB, JDK 17, Android SDK)"

$sdkCandidates = @(
    $env:ANDROID_HOME,
    $env:ANDROID_SDK_ROOT,
    (Join-Path $env:LOCALAPPDATA "Android\Sdk"),
    "C:\Android\Sdk"
) | Where-Object { $_ -and (Test-Path $_) }

$detectedSdk = $sdkCandidates | Select-Object -First 1
if ($detectedSdk -and -not $env:ANDROID_HOME) {
    $env:ANDROID_HOME = $detectedSdk
}

$adbCandidates = @()
if ($env:ANDROID_HOME) { $adbCandidates += (Join-Path $env:ANDROID_HOME "platform-tools\adb.exe") }
$adbCandidates += @(
    (Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"),
    "C:\platform-tools\adb.exe"
)
$Adb = Find-ToolPath "adb.exe" $adbCandidates
if (-not $Adb) {
    Write-Host "ADB (Android Platform Tools) was not found." -ForegroundColor Red
    Write-Host "Install it in PowerShell with:"
    Write-Host "  winget install Google.PlatformTools" -ForegroundColor Yellow
    Write-Host "Then reopen PowerShell and run setup.bat again."
    exit 1
}
Ok "Using ADB: $Adb"

if (-not $ApkPath -and -not $SkipBuild) {
    $jdkCandidates = @()
    if ($env:JAVA_HOME) { $jdkCandidates += (Join-Path $env:JAVA_HOME "bin\java.exe") }
    $jdkCandidates += @(
        "C:\Program Files\Android\Android Studio\jbr\bin\java.exe"
    )
    Get-ChildItem "C:\Program Files\Eclipse Adoptium\jdk-17*" -ErrorAction SilentlyContinue | ForEach-Object {
        $jdkCandidates += (Join-Path $_.FullName "bin\java.exe")
    }
    Get-ChildItem "C:\Program Files\Microsoft\jdk-17*" -ErrorAction SilentlyContinue | ForEach-Object {
        $jdkCandidates += (Join-Path $_.FullName "bin\java.exe")
    }

    $javaExe = Find-ToolPath "java.exe" $jdkCandidates
    if ($javaExe -and -not $env:JAVA_HOME) {
        $env:JAVA_HOME = Split-Path (Split-Path $javaExe -Parent) -Parent
    }

    $prebuilt = Join-Path $RepoRoot "app\build\outputs\apk\debug\app-debug.apk"
    if ((-not $javaExe -or -not $env:ANDROID_HOME) -and (Test-Path $prebuilt)) {
        Warn "JDK 17 or Android SDK not detected; using existing prebuilt APK instead."
        $ApkPath = $prebuilt
    } elseif (-not $javaExe -or -not $env:ANDROID_HOME) {
        Write-Host "To build from source, install JDK 17 and Android SDK first:" -ForegroundColor Red
        if (-not $javaExe) { Write-Host "  winget install EclipseAdoptium.Temurin.17.JDK" -ForegroundColor Yellow }
        if (-not $env:ANDROID_HOME) { Write-Host "  winget install Google.AndroidStudio   (run once to install Android SDK)" -ForegroundColor Yellow }
        Write-Host "Or download a prebuilt APK and run: .\setup.ps1 -ApkPath path\to\app-debug.apk"
        exit 1
    } else {
        Ok "Using JDK: $env:JAVA_HOME"
        Ok "Using SDK: $env:ANDROID_HOME"
        $localProps = Join-Path $RepoRoot "local.properties"
        if (-not (Test-Path $localProps)) {
            $escapedSdk = $env:ANDROID_HOME -replace '\\', '\\\\'
            "sdk.dir=$escapedSdk" | Out-File -FilePath $localProps -Encoding ascii
            Ok "Created local.properties"
        }
    }
}

Step "2/7 Checking connected Android / Echo Show 5 device"
$rawDevices = & $Adb devices | Select-String -Pattern "\tdevice$"
if (-not $rawDevices) {
    Write-Host "No authorized ADB device found." -ForegroundColor Red
    Write-Host "On your Echo Show 5 / Android device:"
    Write-Host "  1. Enable Settings -> System -> Developer options -> USB debugging"
    Write-Host "  2. Plug in USB and accept the 'Allow USB debugging' popup on screen"
    exit 1
}

$serialList = @($rawDevices | ForEach-Object { ($_ -split "\s+")[0] })
if (-not $Serial) {
    if ($serialList.Count -eq 1) {
        $Serial = $serialList[0]
    } else {
        Write-Host "Multiple ADB devices detected:"
        for ($i = 0; $i -lt $serialList.Count; $i++) {
            Write-Host "  [$($i + 1)] $($serialList[$i])"
        }
        $pick = [int](Read-Host "Enter device number") - 1
        $Serial = $serialList[$pick]
    }
}
$AdbArgs = @("-s", $Serial)
Ok "Target device: $Serial"

Step "3/7 Building and installing AT APK"
if ($ApkPath) {
    if (-not (Test-Path $ApkPath)) { throw "APK not found at $ApkPath" }
} elseif (-not $SkipBuild) {
    Push-Location $RepoRoot
    try {
        $gradlew = Join-Path $RepoRoot "gradlew.bat"
        & $gradlew assembleDebug --console=plain
        if ($LASTEXITCODE -ne 0) { throw "Gradle build failed (exit $LASTEXITCODE)" }
        $ApkPath = Join-Path $RepoRoot "app\build\outputs\apk\debug\app-debug.apk"
    } finally {
        Pop-Location
    }
} else {
    $ApkPath = Join-Path $RepoRoot "app\build\outputs\apk\debug\app-debug.apk"
    if (-not (Test-Path $ApkPath)) { throw "No APK found at $ApkPath (run without -SkipBuild)" }
}

& $Adb @AdbArgs install -r $ApkPath
if ($LASTEXITCODE -ne 0) { throw "ADB install failed (exit $LASTEXITCODE)" }
Ok "APK installed"

Step "4/7 Granting Android runtime permissions and system appops"
$cmds = @(
    "pm grant $Pkg android.permission.RECORD_AUDIO",
    "pm grant $Pkg android.permission.CAMERA",
    "pm grant $Pkg android.permission.ACCESS_COARSE_LOCATION",
    "appops set $Pkg SYSTEM_ALERT_WINDOW allow",
    "appops set $Pkg WRITE_SETTINGS allow",
    "appops set $Pkg PROJECT_MEDIA allow",
    "cmd notification allow_listener $Pkg/$Pkg.MediaListener",
    "dumpsys deviceidle whitelist +$Pkg"
)
foreach ($c in $cmds) {
    & $Adb @AdbArgs shell $c | Out-Null
}
Ok "All mic, camera, location, overlay, brightness, media, and battery permissions granted"

$doOpt = $OptimizeEcho.IsPresent
if (-not $OptimizeEcho.IsPresent) {
    $ans = Read-Host "Apply Echo Show 5 24/7 display tweaks (disable lockscreen, 30m screen timeout, free unused RAM)? [Y/n]"
    $doOpt = ($ans -eq "" -or $ans -match "^[Yy]")
}
if ($doOpt) {
    & $Adb @AdbArgs shell "locksettings set-disabled true" | Out-Null
    & $Adb @AdbArgs shell "settings put system screen_off_timeout 1800000" | Out-Null
    foreach ($bloat in @("com.google.android.googlequicksearchbox", "com.google.android.tts", "org.lineageos.eleven", "org.lineageos.audiofx")) {
        & $Adb @AdbArgs shell "pm disable-user --user 0 $bloat" 2>$null | Out-Null
    }
    Ok "Echo 24/7 display & RAM tweaks applied (reversible via pm enable)"
}

Step "5/7 Installing offline Vosk wake-word model"
$existingModel = (& $Adb @AdbArgs shell "ls /sdcard/Android/data/$Pkg/files/model/am/final.mdl 2>/dev/null").Trim()
if ($existingModel) {
    Ok "Wake-word model already exists on device"
} else {
    $tempWork = $null
    if (-not $ModelDir) {
        $tempWork = Join-Path $env:TEMP ("at-vosk-" + [guid]::NewGuid().ToString("N").Substring(0, 8))
        New-Item -ItemType Directory -Path $tempWork -Force | Out-Null
        $zipFile = Join-Path $tempWork "$VoskName.zip"
        Write-Host "Downloading $VoskName (~40 MB) from alphacephei.com..."
        Invoke-WebRequest -Uri $VoskUrl -OutFile $zipFile -UseBasicParsing
        Expand-Archive -Path $zipFile -DestinationPath $tempWork -Force
        $ModelDir = Join-Path $tempWork $VoskName
    }
    if (-not (Test-Path (Join-Path $ModelDir "am\final.mdl"))) {
        throw "Invalid Vosk model folder '$ModelDir' (expected am\final.mdl inside)"
    }
    & $Adb @AdbArgs shell "mkdir -p /sdcard/Android/data/$Pkg/files/model"
    Get-ChildItem $ModelDir | ForEach-Object {
        & $Adb @AdbArgs push $_.FullName "/sdcard/Android/data/$Pkg/files/model/" | Out-Null
    }
    if ($tempWork -and (Test-Path $tempWork)) {
        Remove-Item $tempWork -Recurse -Force -ErrorAction SilentlyContinue
    }
    Ok "Offline wake-word model pushed to device"
}

Step "6/7 Configuring Gemini API key and optional features"
if (-not $GeminiKey) {
    Write-Host "Get a free Gemini API key at: https://aistudio.google.com/apikey" -ForegroundColor Gray
    $GeminiKey = Read-Host "Paste your Gemini API key (or press Enter to skip and add later)"
}
if ($GeminiKey) {
    & $Adb @AdbArgs shell am start -n "$Pkg/.MainActivity" --es gemini_key "$GeminiKey" | Out-Null
    Ok "Gemini key saved privately on device"
} else {
    Warn "Skipped Gemini key (voice answers won't work until added)"
}

if (-not $HaUrl) {
    $HaUrl = Read-Host "Optional - Home Assistant URL (e.g. http://192.168.1.50:8123, Enter to skip)"
}
if ($HaUrl) {
    if (-not $HaToken) {
        $HaToken = Read-Host "Paste Home Assistant Long-Lived Access Token"
    }
    if ($HaToken) {
        & $Adb @AdbArgs shell am start -n "$Pkg/.MainActivity" --es ha_url "$HaUrl" --es ha_token "$HaToken" | Out-Null
        Ok "Home Assistant URL & token saved on device"
    }
}

if ($SipAccount) {
    & $Adb @AdbArgs shell am start -n "$Pkg/.MainActivity" --es set_sip "$SipAccount" | Out-Null
    Ok "Linphone SIP account saved on device"
}
if ($Contact) {
    & $Adb @AdbArgs shell am start -n "$Pkg/.MainActivity" --es add_contact "$Contact" | Out-Null
    Ok "SIP contact added"
}

Step "7/7 Launching AT on device"
& $Adb @AdbArgs shell "am force-stop $Pkg; am start -n $Pkg/.MainActivity" | Out-Null
Start-Sleep -Seconds 3
$appPid = (& $Adb @AdbArgs shell "pidof $Pkg").Trim()
if ($appPid) {
    Ok "AT is running on device (PID $appPid)"
} else {
    Warn "App launched; check screen to confirm it opened cleanly"
}

Write-Host ""
Write-Host "Setup complete!" -ForegroundColor Green
Write-Host "Next on your device:"
Write-Host "  1. Press Home once (swipe up or Home button) and set AT as your default Home app."
Write-Host "  2. Say 'Hey AT' or tap the Talk button to test your assistant!"
Write-Host "  3. Tap the bottom-right Gear icon anytime for Settings, Games, Voice Training, or Calls."
