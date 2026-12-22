param(
    [string]$SdkRoot = "",
    [string]$JavaHome = "",
    [string]$OutDir = ""
)

$ErrorActionPreference = "Continue"
$sample = Split-Path -Parent $PSScriptRoot
$repo = [IO.Path]::GetFullPath((Join-Path $sample "..\.."))
if (-not $OutDir) { $OutDir = Join-Path $sample "out" }
if (-not $SdkRoot) {
    $SdkRoot = $env:ANDROID_HOME
    if (-not $SdkRoot) { $SdkRoot = "$env:LOCALAPPDATA\Android\Sdk" }
}
if (-not $JavaHome) { $JavaHome = $env:JAVA_HOME }
$javaHome = ($JavaHome -replace "\\bin$", "")
$build = Join-Path $sample "build"
$classes = Join-Path $build "classes"
$dex = Join-Path $build "dex"
$headers = Join-Path $build "include"
$stage = Join-Path $build "staging"
$nativeDir = Join-Path $stage "lib\arm64-v8a"
$androidJar = Join-Path $SdkRoot "platforms\android-35\android.jar"
$buildTools = Join-Path $SdkRoot "build-tools\35.0.0"
$ndk = Get-ChildItem (Join-Path $SdkRoot "ndk") -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $ndk) { throw "Android NDK not found" }
$clang = Join-Path $ndk.FullName "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android29-clang.cmd"
$tools = Join-Path $build "tools"
foreach ($dir in @($OutDir, $classes, $dex, $headers, $stage, $nativeDir, $tools)) {
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
}

# 1. Compile the dependency-free fixture APK (Java + JNI library).
$javaSources = Get-ChildItem (Join-Path $sample "app\src\main\java\com\ggtool\vmpfixture") -Filter "*.java" |
    ForEach-Object FullName
& "$javaHome\bin\javac.exe" -encoding UTF-8 -source 8 -target 8 -bootclasspath $androidJar `
    -h $headers -d $classes @javaSources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }
& $clang -shared -fPIC -O2 -Wall -Wextra -Werror -I $headers `
    -o (Join-Path $nativeDir "libvmpfixture.so") (Join-Path $sample "app\src\main\jni\vmpfixture.c")
if ($LASTEXITCODE -ne 0) { throw "clang failed" }
$classFiles = Get-ChildItem $classes -Recurse -Filter "*.class" | ForEach-Object FullName
& "$buildTools\d8.bat" --lib $androidJar --min-api 29 --output $dex @classFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }
Copy-Item (Join-Path $dex "classes.dex") (Join-Path $stage "classes.dex") -Force
& "$buildTools\aapt2.exe" link -o (Join-Path $build "base.apk") `
    --manifest (Join-Path $sample "app\src\main\AndroidManifest.xml") -I $androidJar `
    --min-sdk-version 29 --target-sdk-version 35 --version-code 1 --version-name 1.0 --debug-mode
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open((Join-Path $build "base.apk"), "Update")
try {
    $null = [IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, (Join-Path $stage "classes.dex"), "classes.dex", [IO.Compression.CompressionLevel]::Optimal)
    $null = [IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, (Join-Path $nativeDir "libvmpfixture.so"), "lib/arm64-v8a/libvmpfixture.so",
        [IO.Compression.CompressionLevel]::Optimal)
} finally { $zip.Dispose() }
& "$buildTools\zipalign.exe" -f -p 4 (Join-Path $build "base.apk") (Join-Path $build "aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }
$keystore = Join-Path $build "vmp-fixture-test.keystore"
if (-not (Test-Path $keystore)) {
    & "$javaHome\bin\keytool.exe" -genkeypair -keystore $keystore -storepass android -keypass android `
        -alias vmpfixture -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=VMP Fixture Test, O=ggtool, C=CN" 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}
$apk = Join-Path $OutDir "vmp-fixture.apk"
& "$buildTools\apksigner.bat" sign --ks $keystore --ks-pass pass:android --key-pass pass:android `
    --v4-signing-enabled false --out $apk (Join-Path $build "aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

# 2. Export the simple script through ggtool's actual Local VM compiler.
$ggClasses = Join-Path $repo "app\build\intermediates\javac\debug\compileDebugJavaWithJavac\classes"
$ggResources = Join-Path $repo "app\src\main\resources"
if (-not (Test-Path (Join-Path $ggClasses "mituran\gglua\tool\LocalLuaVm.class"))) {
    throw "Compile ggtool first: .\gradlew.bat :app:compileDebugJavaWithJavac"
}
& "$javaHome\bin\javac.exe" -encoding UTF-8 -cp $ggClasses -d $tools (Join-Path $sample "tools\CompileProtectedScript.java")
if ($LASTEXITCODE -ne 0) { throw "compiling CompileProtectedScript failed" }
$luac = Join-Path $OutDir "vmp_real_check.luac"
& "$javaHome\bin\java.exe" -cp "$ggClasses;$tools;$ggResources" `
    mituran.gglua.tool.CompileProtectedScript (Join-Path $sample "script\vmp_real_check.lua") $luac
if ($LASTEXITCODE -ne 0) { throw "Local VM export failed" }

Get-Item $apk, $luac | ForEach-Object {
    "{0}  {1}  {2}" -f (Get-FileHash $_.FullName -Algorithm SHA256).Hash, $_.Length, $_.FullName
}
