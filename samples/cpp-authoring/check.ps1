param(
    [string]$Ndk = $env:ANDROID_NDK_HOME,
    [switch]$HostOnly
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$out = Join-Path $root 'build\cpp-authoring'
$sdk = Join-Path $root 'app\src\main\assets\cpp_sdk'
$tests = Join-Path $PSScriptRoot 'tests'
$flags = @('-std=c++17','-O2','-Wall','-Wextra','-Werror','-I',$sdk,'-I',$tests)
if (-not $HostOnly) {
    if (-not $Ndk) {
        $android = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:USERPROFILE 'AppData\Local\Android\Sdk' }
        $Ndk = Join-Path $android 'ndk\27.3.13390308'
    }
    $clang = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android29-clang++.cmd'
    if (-not (Test-Path -LiteralPath $clang)) { throw "Pass -Ndk <NDK folder> or -HostOnly. Missing $clang" }
}
New-Item -ItemType Directory -Force -Path $out | Out-Null

function Invoke-CheckedTool([string]$File, [string[]]$Arguments) {
    & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$File failed ($LASTEXITCODE) $Arguments" }
}

$examples = @('base_offset','ui','unique') | ForEach-Object {
    Get-Item -LiteralPath (Join-Path $PSScriptRoot "golden\$_.cpp")
}
$examples += Get-Item -LiteralPath "$PSScriptRoot\ui_preview.cpp"
$tutorial = Join-Path $root 'samples\cpp-script-tutorial'
$hostCases = @("$tests\contract.cpp", "$tests\fixture.cpp", "$tests\memory.cpp", "$tests\search.cpp", "$tests\gglua_runtime.cpp", "$tests\names.cpp", "$tutorial\tests\ui_flow_test.cpp")
foreach ($source in $hostCases) {
    $exe = Join-Path $out ([IO.Path]::GetFileNameWithoutExtension($source) + '.exe')
    Invoke-CheckedTool 'g++' ($flags + @($source, '-o', $exe))
    Invoke-CheckedTool $exe @()
}

foreach ($example in ($examples + (Get-Item -LiteralPath "$tutorial\hello.cpp"))) {
    $exe = Join-Path $out ($example.BaseName + '.exe')
    Invoke-CheckedTool 'g++' ($flags + @($example.FullName, "$tests\example_main.cpp", '-o', $exe))
    Invoke-CheckedTool $exe @($example.BaseName)
    if ($example.BaseName -in @('base_offset', 'ui', 'unique')) {
        $suite = Join-Path $out ($example.BaseName + '-scenarios.exe')
        Invoke-CheckedTool 'g++' ($flags + @($example.FullName, "$tests\refusal.cpp", '-o', $suite))
        Invoke-CheckedTool $suite @($example.BaseName)
    }
}
foreach ($test in @('reject_type', 'reject_entry', 'reject_memory_type')) {
    $diagnostic = Join-Path $out "$test.txt"
    # These three compilations are expected to fail. Redirect through
    # Start-Process so Windows PowerShell does not turn compiler stderr into a
    # terminating NativeCommandError or wrap the lines with its own prefix.
    $stdout = Join-Path $out "$test.stdout.txt"
    $compiler = (Get-Command g++ -ErrorAction Stop).Source
    $attempt = Start-Process -FilePath $compiler -ArgumentList ($flags + @('-fsyntax-only', "$tests\$test.cpp")) -RedirectStandardOutput $stdout -RedirectStandardError $diagnostic -NoNewWindow -PassThru -Wait
    $failed = $attempt.ExitCode -ne 0
    $reason = if ($test -eq 'reject_type') { 'review fixture supports only u32' }
        elseif ($test -eq 'reject_memory_type') { 'Address requires a non-const trivially copyable type' }
        else { 'redefinition.*gg_user_entry' }
    if (-not $failed -or -not (Select-String -LiteralPath $diagnostic -Pattern $reason -Quiet)) {
        throw "Expected rejection missing: $test (see $diagnostic)"
    }
    Write-Output "expected compiler rejection: PASS $test"
}
if (-not $HostOnly) {
    $sources = $examples.FullName + $hostCases + @("$tests\mixed.cpp", "$tests\refusal.cpp", "$tutorial\hello.cpp", "$tutorial\ui_memory_demo.cpp", "$tutorial\quick_memory.cpp", "$tutorial\quick_group_memory.cpp")
    $nm = Join-Path (Split-Path $clang -Parent) 'llvm-nm.exe'
    $sources += (Get-ChildItem -LiteralPath "$sdk\examples" -Filter '*.cpp' | Where-Object Name -ne 'ui_preview.cpp').FullName
    $sources += (Get-ChildItem -LiteralPath "$PSScriptRoot\native" -Filter '*.cpp').FullName
    $sources += (Get-ChildItem -LiteralPath "$PSScriptRoot\recipe" -Filter '*.cpp').FullName
    $sources += (Get-ChildItem -LiteralPath "$PSScriptRoot\scheduler" -Filter '*.cpp').FullName
    $sources += (Get-Item -LiteralPath "$PSScriptRoot\script_minimal.cpp").FullName
    foreach ($source in $sources) {
        $object = Join-Path $out ([IO.Path]::GetFileName($source) + '.o')
        $targetFlags = @('-fPIC','-c', $source, '-o', $object)
        if ($source -eq "$tests\mixed.cpp") { $targetFlags += '-fno-exceptions' }
        Invoke-CheckedTool $clang ($flags + $targetFlags)
        Write-Output ("android29 strict: PASS " + [IO.Path]::GetFileName($source))
        if ([IO.Path]::GetFileName($source) -eq 'memory_all_methods.cpp') {
            $templateMode = Join-Path $out 'memory_all_methods_professional.o'
            Invoke-CheckedTool $clang ($flags + @('-fPIC','-c',$source,'-o',$templateMode,
                    '-DGG_TEMPLATE_PROFESSIONAL=1'))
            Write-Output "android29 strict: PASS memory_all_methods.cpp (professional)"
        }
        if ($source -in $examples.FullName -or $source -eq "$tests\mixed.cpp") {
            $symbols = & $nm -C --defined-only $object
            if ($LASTEXITCODE -ne 0 -or @($symbols | Where-Object { $_ -match ' T gg_user_entry\(' }).Count -ne 1) {
                throw "Expected exactly one global entry in $object"
            }
            Write-Output ("global entry: PASS " + [IO.Path]::GetFileName($source))
        }
    }
}
