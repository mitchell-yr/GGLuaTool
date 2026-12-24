param(
    [string]$ProjectRoot = (Split-Path -Parent $PSScriptRoot),
    [string]$NdkVersion = "27.2.12479018"
)
# javac writes its harmless "deprecated API" note to stderr; native exit codes
# are checked explicitly below so PS 7 does not turn that note into a failure.
$ErrorActionPreference = "Continue"
if (Get-Variable PSNativeCommandUseErrorActionPreference -ErrorAction SilentlyContinue) {
    $PSNativeCommandUseErrorActionPreference = $false
}
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:USERPROFILE "AppData\Local\Android\Sdk" }
$javaHome = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { "C:\Program Files\Android\Android Studio\jbr" }
$androidJar = Join-Path $sdk "platforms\android-35\android.jar"
$buildTools = Join-Path $sdk "build-tools\35.0.0"
$ndkBin = Join-Path $sdk "ndk\$NdkVersion\toolchains\llvm\prebuilt\windows-x86_64\bin"
$work = Join-Path $ProjectRoot "build\cpp-runtime"
$asset = Join-Path $ProjectRoot "app\src\main\assets\inject"
$bridge = Join-Path $ProjectRoot "app\src\main\inject-bridge\java"
if (Test-Path -LiteralPath $work) { Remove-Item -LiteralPath $work -Recurse -Force }
New-Item -ItemType Directory -Path (Join-Path $work "classes") -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $work "dex") -Force | Out-Null
New-Item -ItemType Directory -Path $asset -Force | Out-Null

$sources = Get-ChildItem (Join-Path $bridge "com\ggtool\inject") -Filter "*.java" | ForEach-Object FullName
& "$javaHome\bin\javac.exe" -nowarn -encoding UTF-8 -source 8 -target 8 `
    -bootclasspath $androidJar -d (Join-Path $work "classes") @sources
if ($LASTEXITCODE -ne 0) { throw "bridge javac failed" }
$classes = Get-ChildItem (Join-Path $work "classes") -Recurse -Filter "*.class" | ForEach-Object FullName
& "$buildTools\d8.bat" --release --lib $androidJar --min-api 29 --output (Join-Path $work "dex") @classes
if ($LASTEXITCODE -ne 0) { throw "bridge d8 failed" }
Copy-Item -LiteralPath (Join-Path $work "dex\classes.dex") -Destination (Join-Path $asset "bridge.dex") -Force

$native = Join-Path $asset "libggtool_runtime.so"
$nativeArgs = @("-shared", "-fPIC", "-O2", "-Wall", "-Wextra", "-Werror",
    "-Wl,-z,max-page-size=16384", "-o", $native,
    (Join-Path $ProjectRoot "app\src\main\cpp\inject_runtime.c"), "-ldl", "-llog")
& "$ndkBin\aarch64-linux-android29-clang.cmd" @nativeArgs
if ($LASTEXITCODE -ne 0) { throw "runtime native build failed" }
Get-FileHash (Join-Path $asset "bridge.dex") -Algorithm SHA256 | Select-Object Path,Hash
Get-FileHash $native -Algorithm SHA256 | Select-Object Path,Hash
