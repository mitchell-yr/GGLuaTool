param(
    [string]$ProjectRoot = (Split-Path -Parent $PSScriptRoot),
    [string]$NdkVersion = "27.2.12479018"
)
# Builds the injected bridge dex and libggtool_runtime.so.
#
# libggtool_runtime.so now contains:
#   - inject_runtime.c   loader + JNI invoke (C)
#   - host_search.cpp    process-wide HostSearchManager (C++17, worker+sweeper)
# plus the header-only M1 search core from app/src/main/assets/cpp_sdk/ggsearch.h.
# C++ is linked statically (-static-libstdc++) so the injected target needs no
# extra libc++_shared.so.  Keep 16 KB page alignment for Android 15+.
#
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
$clang = Join-Path $ndkBin "aarch64-linux-android29-clang.cmd"
$clangxx = Join-Path $ndkBin "aarch64-linux-android29-clang++.cmd"
$work = Join-Path $ProjectRoot "build\cpp-runtime"
$asset = Join-Path $ProjectRoot "app\src\main\assets\inject"
$bridge = Join-Path $ProjectRoot "app\src\main\inject-bridge\java"
$cpp = Join-Path $ProjectRoot "app\src\main\cpp"
$sdkHeaders = Join-Path $ProjectRoot "app\src\main\assets\cpp_sdk"
if (-not (Test-Path -LiteralPath $clangxx)) { throw "Missing NDK clang++ at $clangxx (pass -NdkVersion)" }
if (Test-Path -LiteralPath $work) { Remove-Item -LiteralPath $work -Recurse -Force }
New-Item -ItemType Directory -Path (Join-Path $work "classes") -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $work "dex") -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $work "obj") -Force | Out-Null
New-Item -ItemType Directory -Path $asset -Force | Out-Null

$sources = Get-ChildItem (Join-Path $bridge "com\ggtool\inject") -Filter "*.java" | ForEach-Object FullName
& "$javaHome\bin\javac.exe" -nowarn -encoding UTF-8 -source 8 -target 8 `
    -bootclasspath $androidJar -d (Join-Path $work "classes") @sources
if ($LASTEXITCODE -ne 0) { throw "bridge javac failed" }
$classes = Get-ChildItem (Join-Path $work "classes") -Recurse -Filter "*.class" | ForEach-Object FullName
& "$buildTools\d8.bat" --release --lib $androidJar --min-api 29 --output (Join-Path $work "dex") @classes
if ($LASTEXITCODE -ne 0) { throw "bridge d8 failed" }
Copy-Item -LiteralPath (Join-Path $work "dex\classes.dex") -Destination (Join-Path $asset "bridge.dex") -Force

# Loader (C) and host search manager (C++17), compiled separately and linked
# with clang++ so static libc++ is included exactly once.
$runtimeObject = Join-Path $work "obj\inject_runtime.o"
& $clang -c -fPIC -O2 -Wall -Wextra -Werror -fvisibility=hidden `
    -I $cpp -o $runtimeObject (Join-Path $cpp "inject_runtime.c")
if ($LASTEXITCODE -ne 0) { throw "runtime loader compile failed" }

$hostObject = Join-Path $work "obj\host_search.o"
& $clangxx -std=c++17 -O2 -fPIC -Wall -Wextra -Werror `
    -fvisibility=hidden -fvisibility-inlines-hidden -DGGHOST_BUILD_RUNTIME=1 `
    -I $cpp -I $sdkHeaders -c (Join-Path $cpp "host_search.cpp") -o $hostObject
if ($LASTEXITCODE -ne 0) { throw "host search manager compile failed" }

$native = Join-Path $asset "libggtool_runtime.so"
$versionScript = Join-Path $cpp "host_search.map"
$nativeArgs = @("-shared", "-O2", "-fPIC",
    "-Wl,-z,max-page-size=16384", "-Wl,-soname,libggtool_runtime.so",
    "-Wl,--no-undefined", "-Wl,--exclude-libs,ALL", "-Wl,--version-script=$versionScript",
    "-static-libstdc++",
    "-o", $native, $runtimeObject, $hostObject, "-ldl", "-llog")
& $clangxx @nativeArgs
if ($LASTEXITCODE -ne 0) { throw "runtime native link failed" }
Get-FileHash (Join-Path $asset "bridge.dex") -Algorithm SHA256 | Select-Object Path,Hash
Get-FileHash $native -Algorithm SHA256 | Select-Object Path,Hash
