param([string]$Sdk = $env:ANDROID_HOME, [switch]$MissingCompiler)
$ErrorActionPreference = 'Stop'
if (-not $Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$env:ANDROID_HOME = $Sdk
$adb = Join-Path $Sdk 'platform-tools\adb.exe'
$root = (Resolve-Path "$PSScriptRoot\..\..\..").Path
$folder = if ($MissingCompiler) { 'missing' } else { 'screen' }
$out = Join-Path $root "build\cpp-authoring\$folder"
$options = @()
if ($MissingCompiler) { $options += '-PmissingCompiler' }
& "$root\gradlew.bat" -p $root -I "$PSScriptRoot\check.gradle" @options :app:compressDebugAssets --rerun :app:compileDebugJavaWithJavac --rerun :app:assembleDebug --offline -q
if ($LASTEXITCODE) { throw 'UI build failed' }
& $adb install --no-incremental -r -t "$out\outputs\apk\debug\app-debug.apk"
if ($LASTEXITCODE) { throw 'Test install failed' }
$pkg = 'com.ggtool.authoring.check'
$studio = 'mituran.gglua.tool.cppstudio'
$process = Start-Process -FilePath $adb -ArgumentList @('shell','am','instrument','-w','-r',"$pkg/$studio.RecipeUiCheck") -WindowStyle Hidden -PassThru -RedirectStandardOutput "$out\result.txt" -RedirectStandardError "$out\errors.txt"
Start-Sleep -Seconds 2
& $adb shell am start -n "$pkg/$studio.CheckLauncher"
if (-not $process.WaitForExit(160000)) { throw 'UI check timed out' }
$result = Get-Content "$out\result.txt" -Raw -Encoding utf8
$result
if ($result -notmatch 'RECIPE UI PASS' -or $result -notmatch 'INSTRUMENTATION_CODE: -1') {
    Get-Content "$out\errors.txt"
    throw 'UI check failed'
}
if ($MissingCompiler -and $result -notmatch 'missing compiler PASS') { throw 'Missing compiler case did not run' }
if (-not $MissingCompiler -and $result -notmatch 'three entries') { throw 'Expected two real plugin compilations' }
