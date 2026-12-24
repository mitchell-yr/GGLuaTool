param(
    [string]$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path,
    [string]$NdkVersion = "27.2.12479018",
    [string]$Serial = ""
)
# Real-device smoke test for the host search runtime:
#   module .so (gghost.h -> runtime resolver -> manager -> M1 AndroidBackend)
#   driver loads libggtool_runtime.so + the module and brackets gg_module_run_v1
#   with ggtool_host_scope_enter/leave exactly like inject_runtime.c.
# Push-only; nothing is installed.  Requires an adb-connected device (API 29+).
# adb writes progress to stderr; Windows PowerShell 5 turns that into an error
# under Stop, so check native exit codes explicitly.
$ErrorActionPreference = "Continue"
$root = (Resolve-Path -LiteralPath $ProjectRoot).Path
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:USERPROFILE "AppData\Local\Android\Sdk" }
$ndkBin = Join-Path $sdk "ndk\$NdkVersion\toolchains\llvm\prebuilt\windows-x86_64\bin"
$clangxx = Join-Path $ndkBin "aarch64-linux-android29-clang++.cmd"
$adb = Join-Path $sdk "platform-tools\adb.exe"
if (-not (Test-Path -LiteralPath $clangxx)) { throw "missing NDK clang++: $clangxx" }
if (-not (Test-Path -LiteralPath $adb)) { throw "missing adb: $adb" }
$work = Join-Path $root "build\host-search\android"
New-Item -ItemType Directory -Path $work -Force | Out-Null
$sdkHeaders = Join-Path $root "app\src\main\assets\cpp_sdk"
$probe = Join-Path $work "libhost_probe.so"
$driver = Join-Path $work "host_probe_driver"
$probeArgs = @("-std=c++17", "-O2", "-fPIC", "-shared", "-fvisibility=hidden",
    "-fvisibility-inlines-hidden", "-static-libstdc++", "-Wl,-z,max-page-size=16384",
    "-Wl,--no-undefined", "-I", $sdkHeaders, "-o", $probe, (Join-Path $PSScriptRoot "android_probe.cpp"))
& $clangxx @probeArgs
if ($LASTEXITCODE -ne 0) { throw "probe module build failed" }
$driverArgs = @("-std=c++17", "-O2", "-fPIE", "-pie", "-static-libstdc++", "-o", $driver,
    (Join-Path $PSScriptRoot "android_driver.cpp"), "-ldl")
& $clangxx @driverArgs
if ($LASTEXITCODE -ne 0) { throw "driver build failed" }
$runtime = Join-Path $root "app\src\main\assets\inject\libggtool_runtime.so"
$remote = "/data/local/tmp/ggtool_host_search"
$adbArgs = @(); if ($Serial) { $adbArgs = @("-s", $Serial) }
& $adb @adbArgs shell "rm -rf $remote && mkdir -p $remote"
& $adb @adbArgs push $runtime "$remote/libggtool_runtime.so"
& $adb @adbArgs push $probe "$remote/libhost_probe.so"
& $adb @adbArgs push $driver "$remote/host_probe_driver"
& $adb @adbArgs shell "chmod 755 $remote/host_probe_driver $remote/libhost_probe.so $remote/libggtool_runtime.so"
& $adb @adbArgs shell "cd $remote && ./host_probe_driver ./libggtool_runtime.so ./libhost_probe.so begin refine release unknown"
if ($LASTEXITCODE -ne 0) { throw "device host search smoke test failed" }
