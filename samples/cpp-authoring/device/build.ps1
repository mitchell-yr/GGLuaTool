# Build a test-only APK from the workbench sources. Nothing is installed by this script.
param([string]$Sdk = $env:ANDROID_HOME, [string]$BuildTools = '35.0.0', [string]$Ndk = $env:ANDROID_NDK_HOME)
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
$out = Join-Path $root 'build\cpp-authoring\device'
$work = Join-Path $out ([guid]::NewGuid().ToString('N'))
$assets = Join-Path $work 'assets'
$classes = Join-Path $work 'classes'
$dex = Join-Path $work 'dex'
New-Item -ItemType Directory -Path "$assets\cpp_sdk\examples", $classes, $dex, "$work\lib\arm64-v8a" -Force | Out-Null
Copy-Item -LiteralPath "$main\assets\inject\libggtool_runtime.so" -Destination "$work\lib\arm64-v8a\libggtool_runtime.so"
# Bundle only the repository's own fixture inside this throwaway process.
$fixture = "$root\samples\vmp-real-check"
$archive = [IO.Compression.ZipFile]::OpenRead("$fixture\out\vmp-fixture.apk")
try {
    $entry = $archive.GetEntry('lib/arm64-v8a/libvmpfixture.so')
    $fixtureSo = "$work\lib\arm64-v8a\libvmpfixture.so"
    [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $fixtureSo)
} finally { $archive.Dispose() }
$symbols = & (Join-Path (Split-Path $clang -Parent) 'llvm-nm.exe') -D --defined-only $fixtureSo
if ($LASTEXITCODE -ne 0 -or -not ($symbols -match '^0*3b00\s+D\s+ggs_vmp_target$')) {
    throw 'Fixture layout differs from the recipe sample. T3 must be at 0x3B0C.'
}
Copy-Item -LiteralPath "$main\assets\cpp_sdk\ggui.h","$main\assets\cpp_sdk\ggmemory.h","$main\assets\cpp_sdk\ggtool.h","$main\assets\cpp_sdk\ggsearch.h","$main\assets\cpp_sdk\gghost.h" -Destination "$assets\cpp_sdk"
Copy-Item -LiteralPath "$main\assets\cpp_sdk\examples\ui_preview.cpp" -Destination "$assets\cpp_sdk\examples"
Copy-Item -LiteralPath "$root\samples\cpp-script-tutorial\hello.cpp","$PSScriptRoot\..\tests\fixture.h" -Destination $assets
Copy-Item -LiteralPath "$PSScriptRoot\self_process.cpp" -Destination $assets
Copy-Item -LiteralPath "$PSScriptRoot\..\recipe\base_offset.cpp" -Destination "$assets\recipe.cpp"
Copy-Item -LiteralPath "$PSScriptRoot\..\recipe\value_search.cpp" -Destination "$assets\value_search.cpp"
foreach ($name in 'memory_search','memory_search_range','memory_search_float') {
    Copy-Item -LiteralPath "$PSScriptRoot\..\recipe\$name.cpp" -Destination "$assets\$name.cpp"
}
foreach ($name in 'symbol','symbol_write','pointer_chain','pointer_chain_write') {
    Copy-Item -LiteralPath "$PSScriptRoot\..\recipe\$name.cpp" -Destination $assets
}
Copy-Item -LiteralPath "$main\assets\cpp_sdk\examples\minimal.cpp" -Destination "$assets\cpp_sdk\examples"
Copy-Item -LiteralPath "$PSScriptRoot\..\native\ui.cpp" -Destination "$assets\native_ui.cpp"
foreach ($name in 'control_event','control_periodic') {
    Copy-Item -LiteralPath "$PSScriptRoot\..\recipe\$name.cpp" -Destination "$assets\$name.cpp"
}
Copy-Item -LiteralPath "$PSScriptRoot\..\recipe\base_offset_periodic.cpp" -Destination "$assets\periodic_write.cpp"
foreach ($name in 'base_offset','ui','unique') {
    Copy-Item -LiteralPath "$PSScriptRoot\..\golden\$name.cpp" -Destination $assets
}
foreach ($name in 'sched_a','sched_b_legacy','sched_c','inflight_probe','version_v1','version_v2') {
    Copy-Item -LiteralPath "$PSScriptRoot\..\scheduler\$name.cpp" -Destination $assets
}
function Invoke-CheckBuild([string]$File, [string[]]$Arguments) {
    & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build failed: $File, exit code $LASTEXITCODE" }
}
$library = 'lib/arm64-v8a/libauthoring_examples.so'
Invoke-CheckBuild $clang @('-std=c++17','-O2','-Wall','-Wextra','-Werror','-fPIC','-shared','-static-libstdc++',
    '-fvisibility=hidden','-Wl,--no-undefined','-Wl,-z,max-page-size=16384','-Wl,-soname,libauthoring_examples.so',
    '-I',$assets,'-I',"$assets\cpp_sdk",'-I',"$PSScriptRoot\..\tests","$PSScriptRoot\ExampleChecks.cpp",'-o',"$work\$library")
$sources = @("$PSScriptRoot\AuthoringCheck.java", "$PSScriptRoot\RuntimeCheck.java", "$main\inject-bridge\java\com\ggtool\inject\ModuleRuntime.java", "$generated\ICompileCallback.java", "$generated\ICompilerService.java")
$sources += (Get-ChildItem "$main\java\com\ggtool\clang" -Recurse -File -Filter '*.java').FullName
$sources += "$fixture\app\src\main\java\com\ggtool\vmpfixture\NativeFixture.java"
foreach ($name in 'CppAuthoring','CppProject','CppOverlaySettings','CppMemorySdk','CppBuildInputs','CppBuilder','CppElfVerifier','CppBaseOffsetRecipe','CppValueSearchRecipe','CppMemorySearchRecipe','CppUnknownSearchRecipe','CppBytePatternParser','CppBytePatternRecipe','CppPatternGroupRecipe','CppAddressRecipe','CppControlRecipe','CppRecipeFiles') {
    $sources += "$main\java\mituran\gglua\tool\cppstudio\$name.java"
}
$sources += "$main\java\mituran\gglua\tool\storage\SafeFileWriter.java"
Invoke-CheckBuild "$jdk\javac.exe" (@('-encoding','UTF-8','-classpath',$android,'-d',$classes) + $sources)
Invoke-CheckBuild "$jdk\jar.exe" @('cf',"$work\check.jar",'-C',$classes,'.')
Invoke-CheckBuild "$bt\d8.bat" @('--min-api','29','--lib',$android,'--output',$dex,"$work\check.jar")
# On Windows aapt2 -A can encode nested asset paths using backslashes.
# Add the entire assets tree through jar and check AssetManager's exact names.
Invoke-CheckBuild "$bt\aapt2.exe" @('link','--manifest',"$PSScriptRoot\AndroidManifest.xml",'-I',$android,'-o',"$work\raw.apk")
Invoke-CheckBuild "$jdk\jar.exe" @('uf',"$work\raw.apk",'-C',$dex,'classes.dex','-C',$work,'lib','-C',$work,'assets')
$entries = Invoke-CheckBuild "$jdk\jar.exe" @('tf',"$work\raw.apk")
foreach ($file in Get-ChildItem -LiteralPath $assets -Recurse -File) {
    $entry = $file.FullName.Substring($work.Length + 1).Replace('\','/')
    if ($entry -cnotin $entries) { throw "Missing APK asset: $entry" }
}
Invoke-CheckBuild "$bt\zipalign.exe" @('4',"$work\raw.apk","$work\aligned.apk")
$apk = Join-Path $out 'authoring-check.apk'
Invoke-CheckBuild "$bt\apksigner.bat" @('sign','--ks',"$env:USERPROFILE\.android\debug.keystore",'--ks-key-alias','androiddebugkey','--ks-pass','pass:android','--out',$apk,"$work\aligned.apk")
Invoke-CheckBuild "$bt\apksigner.bat" @('verify','--print-certs',$apk)
Write-Output "Built $apk"
