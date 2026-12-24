param([switch]$Check, [string]$Sdk = $env:ANDROID_HOME)
$ErrorActionPreference = 'Stop'
if (-not $Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$env:ANDROID_HOME = $Sdk
$root = (Resolve-Path "$PSScriptRoot\..\..\..").Path
$options = @()
$folder = 'practice'
$pkg = 'com.ggtool.authoring.practice'
if ($Check) { $options += '-PpracticeCheck'; $folder += '-check'; $pkg += '.check' }
$out = Join-Path $root "build\cpp-authoring\$folder"
& "$root\gradlew.bat" -p $root -I "$PSScriptRoot\practice.gradle" @options :app:compressDebugAssets --rerun :app:assembleDebug --offline -q
if ($LASTEXITCODE) { throw 'Practice build failed' }
$apk = "$out\outputs\apk\debug\app-debug.apk"
$info = & "$Sdk\build-tools\35.0.0\aapt.exe" dump badging $apk
if (-not $info[0].Contains("name='$pkg'")) { throw 'Unexpected app ID' }
$entries = & "$env:JAVA_HOME\bin\jar.exe" tf $apk
if (($entries -match '^assets/inject/') -or 'assets/cpp_sdk/ggtool.h' -notin $entries -or 'assets/textmate/blueprint.json' -notin $entries) { throw 'Unexpected assets' }
if (-not $Check) {
    $dist = Join-Path $root 'dist\cpp-practice'
    New-Item -ItemType Directory -Force $dist | Out-Null
    $dest = Join-Path $dist 'GGtool-CPP-Practice.apk'
    Copy-Item -LiteralPath $apk -Destination $dest
    Get-FileHash $dest | Format-List
    return
}
$adb = Join-Path $Sdk 'platform-tools\adb.exe'
& $adb install --no-incremental -r -t $apk
if ($LASTEXITCODE) { throw 'Check install failed' }
$studio = 'mituran.gglua.tool.cppstudio'
$process = Start-Process -FilePath $adb -ArgumentList @('shell','am','instrument','-w','-r',"$pkg/$studio.PracticeCheck") -WindowStyle Hidden -PassThru -RedirectStandardOutput "$out\result.txt" -RedirectStandardError "$out\errors.txt"
Start-Sleep -Seconds 2
& $adb shell am start -n "$pkg/$studio.PracticeActivity"
if (-not $process.WaitForExit(180000)) { throw 'Practice check timed out' }
$result = Get-Content "$out\result.txt" -Raw -Encoding utf8
$result
if ($result -notmatch 'PRACTICE PASS' -or $result -notmatch 'INSTRUMENTATION_CODE: -1') { throw 'Practice check failed' }
