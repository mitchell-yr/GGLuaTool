param(
    [Parameter(Mandatory = $true)][string]$TargetApk,
    [Parameter(Mandatory = $true)][string]$NativeLibrary,
    [string]$OutputApk = "",
    [string]$SdkRoot = "",
    [string]$JavaHome = "",
    [string]$ApkTool = "$env:USERPROFILE\AppData\Local\apktool\apktool.bat",
    [string]$Keystore = "",
    [string]$StorePass = "android",
    [string]$KeyAlias = "cppplugin",
    [string]$KeyPass = "android",
    [switch]$Install,
    [switch]$GrantOverlay,
    [switch]$Launch,
    [string]$Serial = "",
    [switch]$UseSu
)

# One-command PoC injector for the self-owned GGTool fixture.
# It adds overlay bridge classes2.dex + libggplugin.so + overlay provider and
# SYSTEM_ALERT_WINDOW, then re-packs from the original APK, aligns and signs.

$ErrorActionPreference = "Continue"
$sample = Split-Path -Parent $PSScriptRoot
$build = Join-Path $sample "build"
$outDir = Join-Path $sample "out"
$target = (Resolve-Path -LiteralPath $TargetApk).Path
$native = (Resolve-Path -LiteralPath $NativeLibrary).Path
if (-not $OutputApk) { $OutputApk = Join-Path $outDir "vmp-fixture-overlay-injected.apk" }
$final = [IO.Path]::GetFullPath($OutputApk)
if ([IO.Path]::GetFullPath($target) -eq $final) { throw "OutputApk must not overwrite TargetApk" }
if (-not $SdkRoot) {
    $SdkRoot = $env:ANDROID_HOME
    if (-not $SdkRoot) { $SdkRoot = "$env:LOCALAPPDATA\Android\Sdk" }
}
if (-not $JavaHome) { $JavaHome = $env:JAVA_HOME }
if (-not $JavaHome) { throw "Set JAVA_HOME or pass -JavaHome" }
$JavaHome = $JavaHome -replace "\\bin$", ""
if (-not $Keystore) { $Keystore = Join-Path $sample "test-signing\cpp-plugin-test.keystore" }
$Keystore = (Resolve-Path -LiteralPath $Keystore).Path
if (-not (Test-Path -LiteralPath $ApkTool)) { throw "Apktool not found: $ApkTool" }
$androidJar = Join-Path $SdkRoot "platforms\android-35\android.jar"
$buildTools = Join-Path $SdkRoot "build-tools\35.0.0"
$aapt2 = Join-Path $buildTools "aapt2.exe"
$adb = Join-Path $SdkRoot "platform-tools\adb.exe"

foreach ($dir in @($build, $outDir, "$build\bridge\classes", "$build\bridge\dex")) {
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
}

# 0. Read package and launcher activity from the input APK (also a quick sanity check).
$badging = & $aapt2 dump badging $target
if ($LASTEXITCODE -ne 0) { throw "aapt2 cannot read target APK" }
$badgeText = ($badging -join "`n")
if ($badgeText -notmatch "package: name='([^']+)'") { throw "Cannot read package name from target" }
$packageName = $Matches[1]
if ($badgeText -notmatch "launchable-activity: name='([^']+)'") { throw "Target has no launchable activity" }
$launchActivity = $Matches[1]
Write-Output "target package=$packageName activity=$launchActivity"

# 1. Overlay bridge Java -> classes.dex (will be added as the next classesN.dex).
$javaSources = Get-ChildItem (Join-Path $sample "bridge\java") -Recurse -Filter "*.java" |
    ForEach-Object FullName
& "$JavaHome\bin\javac.exe" -nowarn -encoding UTF-8 -source 8 -target 8 `
    -bootclasspath $androidJar -d "$build\bridge\classes" @javaSources
if ($LASTEXITCODE -ne 0) { throw "overlay bridge javac failed" }
$classFiles = Get-ChildItem "$build\bridge\classes" -Recurse -Filter "*.class" | ForEach-Object FullName
& "$buildTools\d8.bat" --release --lib $androidJar --min-api 29 `
    --output "$build\bridge\dex" @classFiles
if ($LASTEXITCODE -ne 0) { throw "overlay bridge d8 failed" }
$bridgeDex = Join-Path "$build\bridge\dex" "classes.dex"
if (-not (Test-Path -LiteralPath $bridgeDex)) { throw "d8 produced no classes.dex" }
Write-Output ("bridge dex bytes={0}" -f (Get-Item $bridgeDex).Length)

# 2. Apktool decodes the input and lets its Smali/aapt2 pipeline encode a valid
#    binary manifest after we add one permission and one nonexported provider.
$decoded = Join-Path $build "decoded"
if (Test-Path -LiteralPath $decoded) { Remove-Item -LiteralPath $decoded -Recurse -Force }
$env:JAVA_HOME = $JavaHome
& $ApkTool d -f -o $decoded $target
if ($LASTEXITCODE -ne 0) { throw "apktool decode failed" }
$yml = Join-Path $decoded "apktool.yml"
$y = [IO.File]::ReadAllText($yml, [Text.Encoding]::UTF8)
$y = [regex]::Replace($y, "(?m)^(\s*packageId:\s*)0\s*$", '${1}127')
if ($y -notmatch ('(?m)^\s*packageName:\s*' + [regex]::Escape($packageName) + '\s*$')) {
    $y = [regex]::Replace($y, '(?m)^(\s*packageName:).*$', ('${1} ' + $packageName))
}
[IO.File]::WriteAllText($yml, $y, [Text.UTF8Encoding]::new($false))

$manifest = Join-Path $decoded "AndroidManifest.xml"
[xml]$doc = Get-Content -LiteralPath $manifest -Raw -Encoding UTF8
$androidNs = "http://schemas.android.com/apk/res/android"
$application = $doc.manifest.application
$alreadyThere = @($application.ChildNodes | Where-Object {
    $_.LocalName -eq "provider" -and
    $_.GetAttribute("name", $androidNs) -eq "com.ggtool.overlay.OverlayInitProvider"
})
if ($alreadyThere.Count -gt 0) {
    throw "Target manifest already has OverlayInitProvider; use the unmodified original APK"
}
$hasOverlayPerm = $false
foreach ($node in @($doc.manifest.ChildNodes)) {
    if ($node.LocalName -eq "uses-permission" -and
        $node.GetAttribute("name", $androidNs) -eq "android.permission.SYSTEM_ALERT_WINDOW") {
        $hasOverlayPerm = $true
    }
}
if (-not $hasOverlayPerm) {
    $permission = $doc.CreateElement("uses-permission")
    $permission.SetAttribute("name", $androidNs, "android.permission.SYSTEM_ALERT_WINDOW") | Out-Null
    $doc.manifest.InsertBefore($permission, $application) | Out-Null
}
$provider = $doc.CreateElement("provider")
$provider.SetAttribute("name", $androidNs, "com.ggtool.overlay.OverlayInitProvider") | Out-Null
$provider.SetAttribute("authorities", $androidNs, "$packageName.ggtooloverlay") | Out-Null
$provider.SetAttribute("exported", $androidNs, "false") | Out-Null
$application.AppendChild($provider) | Out-Null

$settings = New-Object System.Xml.XmlWriterSettings
$settings.Indent = $true
$settings.Encoding = New-Object System.Text.UTF8Encoding($false)
$writer = [System.Xml.XmlWriter]::Create($manifest, $settings)
$doc.Save($writer)
$writer.Close()
Write-Output "manifest patched: +SYSTEM_ALERT_WINDOW +OverlayInitProvider authority=$packageName.ggtooloverlay"

& $ApkTool b $decoded -o "$build\manifest-with-overlay.apk"
if ($LASTEXITCODE -ne 0) { throw "apktool manifest build failed" }

# 3. Do not use Apktool's ZIP as the deliverable: rebuild a clean ZIP from the
#    original, replacing only AndroidManifest and appending our two entries.
$repackOut = & python (Join-Path $PSScriptRoot "RepackOverlayApk.py") `
    --original $target --manifest-from "$build\manifest-with-overlay.apk" `
    --bridge-dex $bridgeDex --native-library $native --output "$build\injected-unsigned.apk"
if ($LASTEXITCODE -ne 0) { throw "clean ZIP repack failed" }
$repackOut | Set-Content -LiteralPath "$build\repack-summary.json" -Encoding utf8
Write-Output "repack: $repackOut"

# 4. Align and sign. Same test key as the existing PoC bridge lets this update
#    the already-installed fixture without an uninstall.
& "$buildTools\zipalign.exe" -f -P 16 4 "$build\injected-unsigned.apk" "$build\injected-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }
& "$buildTools\zipalign.exe" -c -P 16 4 "$build\injected-aligned.apk" | Out-Null
if ($LASTEXITCODE -ne 0) { throw "zipalign verification failed" }
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $final) | Out-Null
& "$buildTools\apksigner.bat" sign --ks $Keystore --ks-key-alias $KeyAlias `
    --ks-pass "pass:$StorePass" --key-pass "pass:$KeyPass" --v4-signing-enabled false `
    --out $final "$build\injected-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }
$verifyText = & "$buildTools\apksigner.bat" verify --verbose --print-certs $final
if ($LASTEXITCODE -ne 0) { throw "apksigner verification failed" }
$verifyText | Set-Content -LiteralPath "$build\signature-verify.txt" -Encoding utf8

$result = [ordered]@{
    package = $packageName
    activity = $launchActivity
    targetSha256 = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLower()
    nativeSha256 = (Get-FileHash -LiteralPath $native -Algorithm SHA256).Hash.ToLower()
    nativeBytes = (Get-Item -LiteralPath $native).Length
    output = $final
    outputSha256 = (Get-FileHash -LiteralPath $final -Algorithm SHA256).Hash.ToLower()
    outputBytes = (Get-Item -LiteralPath $final).Length
    bridgeDexSha256 = (Get-FileHash -LiteralPath $bridgeDex -Algorithm SHA256).Hash.ToLower()
}
$result | ConvertTo-Json | Set-Content -LiteralPath "$build\inject-result.json" -Encoding utf8
Write-Output ("INJECT_OK package={0} bytes={1} sha256={2}" -f $packageName, $result.outputBytes, $result.outputSha256)

if ($Install -or $GrantOverlay -or $Launch) {
    if (-not (Test-Path -LiteralPath $adb)) { throw "adb not found: $adb" }
    $serialArgs = @()
    if ($Serial) { $serialArgs = @("-s", $Serial) }
    if ($Install) {
        $remote = "/data/local/tmp/ggtool-overlay-injected.apk"
        & $adb @serialArgs push $final $remote 2>&1 | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "adb push failed" }
        if ($UseSu) {
            $installText = & $adb @serialArgs shell "su -c 'pm install -r $remote'" 2>&1
        } else {
            $installText = & $adb @serialArgs install -r $remote 2>&1
        }
        $installText | ForEach-Object { Write-Output $_ }
        if ($LASTEXITCODE -ne 0 -or ($installText -join "`n") -notmatch "Success") { throw "install failed" }
        & $adb @serialArgs shell "rm -f $remote" | Out-Null
        Write-Output "INSTALL_OK $packageName"
    }
    if ($GrantOverlay) {
        # On AOSP the normal shell can set the package mode. On the MIUI test
        # phone that package mode was reset to ignore at launch; the persistent
        # UID mode shown by `appops get --uid ...` requires the root helper.
        & $adb @serialArgs shell "appops set $packageName SYSTEM_ALERT_WINDOW allow" | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "grant SYSTEM_ALERT_WINDOW failed" }
        if ($UseSu) {
            & $adb @serialArgs shell "su -c 'appops set --uid $packageName SYSTEM_ALERT_WINDOW allow'" | Out-Null
            if ($LASTEXITCODE -ne 0) { throw "grant UID SYSTEM_ALERT_WINDOW failed" }
        }
        $opState = (& $adb @serialArgs shell "appops get --uid $packageName SYSTEM_ALERT_WINDOW") -join "`n"
        if ($opState -notmatch "SYSTEM_ALERT_WINDOW:\s*allow") {
            throw "SYSTEM_ALERT_WINDOW was not granted: $opState"
        }
        Write-Output "OVERLAY_GRANTED $packageName"
    }
    if ($Launch) {
        & $adb @serialArgs shell "am force-stop $packageName" | Out-Null
        & $adb @serialArgs shell "am start -W -n $packageName/$launchActivity"
        if ($LASTEXITCODE -ne 0) { throw "launch failed" }
    }
}
