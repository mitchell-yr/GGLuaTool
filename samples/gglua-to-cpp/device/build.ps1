# Build a test-only APK for the GGLua -> C++ memory-module device check.
# Nothing is installed or executed by this script.
param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$BuildTools = '35.0.0',
    [string]$Ndk = $env:ANDROID_NDK_HOME
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
if (-not $Sdk) { $Sdk = Join-Path $env:USERPROFILE 'AppData\Local\Android\Sdk' }
if (-not $Ndk) { $Ndk = Join-Path $Sdk 'ndk\27.3.13390308' }
$clang = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android29-clang++.cmd'
$bt = Join-Path $Sdk "build-tools\$BuildTools"
$android = Join-Path $Sdk 'platforms\android-35\android.jar'
$jdk = Join-Path $env:JAVA_HOME 'bin'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$main = Join-Path $root 'app\src\main'
$generated = Join-Path $root 'app\build\generated\aidl_source_output_dir\debug\out\com\ggtool\clang\plugin\api'
if (-not (Test-Path -LiteralPath "$generated\ICompilerService.java")) { throw 'Build :app:assembleDebug first.' }
$out = Join-Path $root 'build\gglua-device'
$work = Join-Path $out ([guid]::NewGuid().ToString('N'))
$assets = Join-Path $work 'assets'
$classes = Join-Path $work 'classes'
$dex = Join-Path $work 'dex'
New-Item -ItemType Directory -Path "$assets\cpp_sdk", $classes, $dex, "$work\lib\arm64-v8a" -Force | Out-Null

function Invoke-Checked([string]$File, [string[]]$Arguments) {
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { $output = & $File @Arguments 2>&1 | ForEach-Object { "$_" }; $code = $LASTEXITCODE }
    finally { $ErrorActionPreference = $previous }
    $output | ForEach-Object { Write-Output $_ }
    if ($code -ne 0) { throw "Failed ($code): $File" }
}

# The native module runtime used by the production overlay loader, plus the
# test-only fixture. The fixture is built from the same checked-in sources.
Copy-Item -LiteralPath "$main\assets\inject\libggtool_runtime.so" -Destination "$work\lib\arm64-v8a\libggtool_runtime.so"
foreach ($name in 'ggtool.h','ggsearch.h','gglua_runtime.h') {
    Copy-Item -LiteralPath "$main\assets\cpp_sdk\$name" -Destination "$assets\cpp_sdk\$name"
}
Copy-Item -LiteralPath "$root\app\src\test\resources\gglua_conversion_cases.lua" -Destination "$assets\gglua_conversion_cases.lua"
Invoke-Checked $clang @('-std=c++17','-O2','-Wall','-Wextra','-Werror','-fPIC','-shared',
    '-static-libstdc++','-fvisibility=hidden','-Wl,--no-undefined','-Wl,-z,max-page-size=16384',
    '-Wl,-soname,libgglua_fixture.so','-I',"$assets\cpp_sdk", "$PSScriptRoot\GgLuaFixture.cpp",
    '-o',"$work\lib\arm64-v8a\libgglua_fixture.so")

$sources = @(
    "$PSScriptRoot\GgLuaCheck.java",
    "$PSScriptRoot\GgLuaFixture.java",
    "$PSScriptRoot\RuntimeCheck.java",
    "$main\inject-bridge\java\com\ggtool\inject\ModuleRuntime.java",
    "$generated\ICompileCallback.java",
    "$generated\ICompilerService.java"
)
$sources += (Get-ChildItem "$main\java\com\ggtool\clang" -Recurse -File -Filter '*.java').FullName
foreach ($name in 'CppAuthoring','CppProject','CppOverlaySettings','CppMemorySdk',
        'CppBuildInputs','CppBuilder','CppElfVerifier','CppBaseOffsetRecipe',
        'CppMemorySearchRecipe','CppUnknownSearchRecipe','CppBytePatternParser',
        'CppBytePatternRecipe','CppPatternGroupRecipe','CppAddressRecipe',
        'CppControlRecipe','CppRecipeFiles') {
    $sources += "$main\java\mituran\gglua\tool\cppstudio\$name.java"
}
foreach ($name in 'GgLuaCppConverter','LuaFunctionParser','LuaCppEmitter') {
    $sources += "$main\java\mituran\gglua\tool\cppstudio\$name.java"
}
$sources += "$main\java\mituran\gglua\tool\storage\SafeFileWriter.java"
$sources += (Get-ChildItem "$root\third_party\luaj-jse-3.0.1\src" -Recurse -File -Filter '*.java' |
    Where-Object { $_.FullName -notmatch '\\org\\luaj\\vm2\\(luajc|script|server)\\' }).FullName
Invoke-Checked "$jdk\javac.exe" (@('-nowarn','-encoding','UTF-8','-classpath',$android,'-d',$classes) + $sources)
Invoke-Checked "$jdk\jar.exe" @('cf',"$work\check.jar",'-C',$classes,'.')
Invoke-Checked "$bt\d8.bat" @('--min-api','29','--lib',$android,'--output',$dex,"$work\check.jar")
Invoke-Checked "$bt\aapt2.exe" @('link','--manifest',"$PSScriptRoot\AndroidManifest.xml",'-I',$android,'-o',"$work\raw.apk")
Invoke-Checked "$jdk\jar.exe" @('uf',"$work\raw.apk",'-C',$dex,'classes.dex','-C',$work,'lib','-C',$work,'assets')
$entries = & "$jdk\jar.exe" @('tf',"$work\raw.apk")
if ($LASTEXITCODE -ne 0) { throw 'Cannot list raw APK' }
foreach ($file in Get-ChildItem -LiteralPath $assets -Recurse -File) {
    $entry = $file.FullName.Substring($work.Length + 1).Replace('\','/')
    if ($entry -cnotin $entries) { throw "Missing APK asset: $entry" }
}
if ('lib/arm64-v8a/libgglua_fixture.so' -cnotin $entries) { throw 'Missing fixture library' }
Invoke-Checked "$bt\zipalign.exe" @('4',"$work\raw.apk","$work\aligned.apk")
$apk = Join-Path $out 'gglua-check.apk'
Invoke-Checked "$bt\apksigner.bat" @('sign','--ks',"$env:USERPROFILE\.android\debug.keystore",
    '--ks-key-alias','androiddebugkey','--ks-pass','pass:android','--out',$apk,"$work\aligned.apk")
Invoke-Checked "$bt\apksigner.bat" @('verify','--print-certs',$apk)
Write-Output "Built $apk"
