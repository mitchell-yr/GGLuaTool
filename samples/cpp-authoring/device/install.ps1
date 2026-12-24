# Install only the self-targeted SDK check APK through MIUI's visible confirmation.
# Never selects "do not ask again" and never changes security settings.
param([string]$Apk = '', [string]$Package = 'com.ggtool.authoring.check', [string]$ExpectedName = 'GGtool SDK Check')
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
if (-not $Apk) { $Apk = Join-Path $root 'build\cpp-authoring\device\authoring-check.apk' }
$apkItem = Get-Item -LiteralPath $Apk
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
if (-not (Test-Path -LiteralPath $adb)) { $adb = (Get-Command adb -ErrorAction Stop).Source }
$out = Join-Path $apkItem.DirectoryName 'install-approved-stdout.txt'
$err = Join-Path $apkItem.DirectoryName 'install-approved-stderr.txt'
$process = Start-Process -FilePath $adb -ArgumentList @(
    'install', '--no-incremental', '-r', '-t', '-g', $apkItem.FullName
) -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError $err -PassThru
Start-Sleep -Seconds 1
& $adb shell uiautomator dump /data/local/tmp/ggtool-install-approve.xml | Out-Null
$xml = (& $adb shell cat /data/local/tmp/ggtool-install-approve.xml) -join ''
if ($xml -notmatch 'package="com.miui.securitycenter"' -or
        $xml -notmatch 'text="USB安装提示"' -or
        -not $xml.Contains('text="' + $ExpectedName + '"') -or
        $xml -notmatch 'text="继续安装"') {
    Wait-Process -Id $process.Id -Timeout 15 -ErrorAction SilentlyContinue
    $completed = (Get-Content $out, $err -ErrorAction SilentlyContinue) -join "`n"
    $installed = & $adb shell pm path $Package
    if ($completed -match 'Success' -and $installed -match '^package:') {
        $completed
        $installed
        return
    }
    throw ("Expected MIUI confirmation for " + $ExpectedName + " was not found; no tap sent.")
}
$button = [regex]::Match($xml,
    'text="继续安装"[^>]*resource-id="android:id/button2"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
if (-not $button.Success) {
    $button = [regex]::Match($xml,
        'resource-id="android:id/button2"[^>]*text="继续安装"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
}
if (-not $button.Success) { throw 'Continue button bounds missing; no tap sent.' }
$x = [int](([int]$button.Groups[1].Value + [int]$button.Groups[3].Value) / 2)
$y = [int](([int]$button.Groups[2].Value + [int]$button.Groups[4].Value) / 2)
& $adb shell input tap $x $y
Wait-Process -Id $process.Id -Timeout 30 -ErrorAction SilentlyContinue
Get-Content $out, $err -ErrorAction SilentlyContinue
$path = & $adb shell pm path $Package
if (-not ($path -match '^package:')) { throw 'The test package is not installed.' }
$path
