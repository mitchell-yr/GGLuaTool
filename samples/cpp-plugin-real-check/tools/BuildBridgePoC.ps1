param(
    [string]$SdkRoot = "",
    [string]$JavaHome = "",
    [string]$ApkTool = "$env:USERPROFILE\AppData\Local\apktool\apktool.bat",
    [string]$NativeLibrary = "",
    [string]$OutputApk = ""
)

$ErrorActionPreference = "Continue"
$sample = Split-Path -Parent $PSScriptRoot
$build = Join-Path $sample "build"
$outDir = Join-Path $sample "out"
$originalApk = Join-Path $sample "..\vmp-real-check\out\vmp-fixture.apk"
if (-not $SdkRoot) {
    $SdkRoot = $env:ANDROID_HOME
    if (-not $SdkRoot) { $SdkRoot = "$env:LOCALAPPDATA\Android\Sdk" }
}
$androidJar = Join-Path $SdkRoot "platforms\android-35\android.jar"
if (-not $JavaHome) { $JavaHome = $env:JAVA_HOME }
if (-not $JavaHome) { throw "Set JAVA_HOME or pass -JavaHome" }
$javaHome = $JavaHome -replace "\\bin$", ""
$buildTools = Join-Path $SdkRoot "build-tools\35.0.0"
$ndk = Get-ChildItem (Join-Path $SdkRoot "ndk") -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $ndk) { throw "Android NDK not found" }
$llvm = Join-Path $ndk.FullName "toolchains\llvm\prebuilt\windows-x86_64\bin"
$clangxx = Join-Path $llvm "aarch64-linux-android28-clang++.cmd"

foreach ($dir in @($build, $outDir, "$build\bridge\classes", "$build\bridge\dex", "$build\native")) {
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
}

# 1. Fixed Java bridge -> classes2.dex.
$javaSources = Get-ChildItem (Join-Path $sample "bridge\java") -Recurse -Filter "*.java" |
    ForEach-Object FullName
& "$javaHome\bin\javac.exe" -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath $androidJar `
    -d "$build\bridge\classes" @javaSources
if ($LASTEXITCODE -ne 0) { throw "bridge javac failed" }
$classFiles = Get-ChildItem "$build\bridge\classes" -Recurse -Filter "*.class" | ForEach-Object FullName
& "$buildTools\d8.bat" --release --lib $androidJar --min-api 29 `
    --output "$build\bridge\dex" @classFiles
if ($LASTEXITCODE -ne 0) { throw "bridge d8 failed" }

# 2. Fixed JNI library. Hide libc++ symbols; only JNI_OnLoad is exported.
# A caller can inject the .so compiled on the phone by PoC C instead.
if ($NativeLibrary) {
    $nativeLibraryPath = (Resolve-Path -LiteralPath $NativeLibrary).Path
    Write-Output "using supplied native library: $nativeLibraryPath"
} else {
    $nativeArgs = @(
        "-shared", "-fPIC", "-O2", "-std=c++17", "-fvisibility=hidden",
        "-static-libstdc++", "-Wl,--no-undefined", "-Wl,-soname,libggplugin.so",
        "-Wl,-z,max-page-size=16384",
        "-Wl,--version-script=$sample\native\ggplugin.map".Replace("\", "/"),
        "-o", "$build\native\libggplugin.so", "$sample\native\ggplugin.cpp", "-llog"
    )
    & $clangxx @nativeArgs
    if ($LASTEXITCODE -ne 0) { throw "native clang++ failed" }
    $nativeLibraryPath = "$build\native\libggplugin.so"
}

# 3. Patch the binary Manfiest through Apktool, then rebuild a clean ZIP from
#    the original APK so native entries have no data descriptors.
$decoded = Join-Path $build "decoded"
if (Test-Path $decoded) { Remove-Item -LiteralPath $decoded -Recurse -Force }
$env:JAVA_HOME = $javaHome
& $ApkTool d -f -o $decoded $originalApk
if ($LASTEXITCODE -ne 0) { throw "apktool decode failed" }

$yml = Join-Path $decoded "apktool.yml"
$y = [IO.File]::ReadAllText($yml, [Text.Encoding]::UTF8)
$y = $y.Replace("packageId: 0", "packageId: 127")
$y = [regex]::Replace($y, "packageName:\s*\r?\n", "packageName: com.ggtool.vmpfixture`n")
[IO.File]::WriteAllText($yml, $y, [Text.UTF8Encoding]::new($false))

$manifest = Join-Path $decoded "AndroidManifest.xml"
[xml]$doc = Get-Content -LiteralPath $manifest -Raw -Encoding UTF8
$androidNs = "http://schemas.android.com/apk/res/android"
$application = $doc.manifest.application
$provider = $doc.CreateElement("provider")
$provider.SetAttribute("name", $androidNs, "com.ggtool.bridge.BridgeInitProvider") | Out-Null
$provider.SetAttribute("authorities", $androidNs, "com.ggtool.vmpfixture.ggtoolbridge") | Out-Null
$provider.SetAttribute("exported", $androidNs, "false") | Out-Null
$application.AppendChild($provider) | Out-Null
$writerSettings = New-Object System.Xml.XmlWriterSettings
$writerSettings.Indent = $true
$writerSettings.Encoding = New-Object System.Text.UTF8Encoding($false)
$xmlWriter = [System.Xml.XmlWriter]::Create($manifest, $writerSettings)
$doc.Save($xmlWriter)
$xmlWriter.Close()

& $ApkTool b $decoded -o "$build\fixture-with-provider.apk"
if ($LASTEXITCODE -ne 0) { throw "apktool build failed" }

python (Join-Path $PSScriptRoot "RepackInjectedApk.py") `
    --original $originalApk --manifest-from "$build\fixture-with-provider.apk" `
    --bridge-dex "$build\bridge\dex\classes.dex" --native-library "$nativeLibraryPath" `
    --output "$build\injected-unsigned.apk"
if ($LASTEXITCODE -ne 0) { throw "zip repack failed" }

& "$buildTools\zipalign.exe" -f -P 16 4 "$build\injected-unsigned.apk" "$build\injected-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$keystore = Join-Path $build "cpp-plugin-test.keystore"
if (-not (Test-Path $keystore)) {
    & "$javaHome\bin\keytool.exe" -genkeypair -keystore $keystore -storepass android -keypass android `
        -alias cppplugin -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=GGTool CPP Plugin Test, O=ggtool, C=CN"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}
if ($OutputApk) {
    $final = [IO.Path]::GetFullPath($OutputApk)
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $final) | Out-Null
} else {
    $final = Join-Path $outDir "vmp-fixture-bridged.apk"
}
& "$buildTools\apksigner.bat" sign --ks $keystore --ks-pass pass:android --key-pass pass:android `
    --v4-signing-enabled false --out $final "$build\injected-aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

"{0}  {1}  {2}" -f (Get-FileHash -Algorithm SHA256 $final).Hash, (Get-Item $final).Length, $final
