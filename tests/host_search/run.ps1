param(
    [string]$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path,
    [string]$Cxx = "C:\msys64\mingw64\bin\g++.exe"
)
# Builds and runs the desktop host tests for the runtime HostSearchManager.
# The runtime manager, its worker/sweeper threads, the plain-C ABI and the
# module-facing gghost.h wrapper are the real runtime code; only the Android
# memory backend/SearchSpace constructors are replaced by a synthetic backend.
$ErrorActionPreference = "Stop"
$root = (Resolve-Path -LiteralPath $ProjectRoot).Path
if (-not (Test-Path -LiteralPath $Cxx)) { throw "host C++ compiler not found: $Cxx (pass -Cxx)" }
$work = Join-Path $root "build\host-search"
New-Item -ItemType Directory -Path $work -Force | Out-Null
$exe = Join-Path $work "host_search_test.exe"
$args = @(
    "-std=c++17", "-O2", "-g", "-Wall", "-Wextra", "-Werror",
    "-DGGHOST_TESTING", "-DGGHOST_HOST_TEST_CLIENT",
    "-I", (Join-Path $root "app\src\main\cpp"),
    "-I", (Join-Path $root "app\src\main\assets\cpp_sdk"),
    (Join-Path $root "tests\host_search\host_search_test.cpp"),
    (Join-Path $root "app\src\main\cpp\host_search.cpp"),
    "-o", $exe
)
& $Cxx @args
if ($LASTEXITCODE -ne 0) { throw "host search test build failed ($LASTEXITCODE)" }
$env:PATH = (Split-Path $Cxx -Parent) + ";" + $env:PATH
& $exe
if ($LASTEXITCODE -ne 0) { throw "host search tests failed ($LASTEXITCODE)" }
