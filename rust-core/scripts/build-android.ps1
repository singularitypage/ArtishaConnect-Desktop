#requires -Version 7.0
<#
.SYNOPSIS
Собирает Rust-ядро artisha-core как libartisha_core.so для трёх Android ABI.

.DESCRIPTION
Требуется Android NDK (28.x) и установленные rustup-цели:
  rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
На Windows хост-тулчейн должен уметь линковать build-скрипты (в нашем окружении:
stable-x86_64-pc-windows-gnu + MinGW-w64 в PATH).

Результат копируется в dist/android/<abi>/libartisha_core.so.
Пока это только библиотека для следующего этапа — она ещё не подключена к APK.
#>
[CmdletBinding()]
param(
    [string]$Ndk = $env:ANDROID_NDK_HOME,
    [string]$ProjectRoot = (Split-Path $PSScriptRoot -Parent)
)

$ErrorActionPreference = 'Stop'
$ProjectRoot = [System.IO.Path]::GetFullPath($ProjectRoot)
if (-not $Ndk) {
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, 'C:\Android\Sdk') | Where-Object { $_ }) {
        $ndkRoot = Join-Path $sdk 'ndk'
        if (Test-Path $ndkRoot) {
            $Ndk = Get-ChildItem $ndkRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1 -ExpandProperty FullName
            if ($Ndk) { break }
        }
    }
}
if (-not $Ndk -or -not (Test-Path $Ndk)) { throw 'Android NDK не найден: задайте ANDROID_NDK_HOME или -Ndk.' }

$toolchain = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin'
if (-not (Test-Path $toolchain)) { throw "Не найден NDK toolchain: $toolchain" }
$cargoCommand = Get-Command cargo -ErrorAction SilentlyContinue
$cargo = if ($cargoCommand) { $cargoCommand.Source } else { Join-Path $HOME '.cargo\bin\cargo.exe' }
if (-not (Test-Path $cargo)) { throw 'cargo не найден.' }

$targets = [ordered]@{
    'arm64-v8a'   = @{ Triple = 'aarch64-linux-android'; Linker = 'aarch64-linux-android24-clang.cmd' }
    'armeabi-v7a' = @{ Triple = 'armv7-linux-androideabi'; Linker = 'armv7a-linux-androideabi24-clang.cmd' }
    'x86_64'      = @{ Triple = 'x86_64-linux-android'; Linker = 'x86_64-linux-android24-clang.cmd' }
}

foreach ($abi in $targets.Keys) {
    $triple = $targets[$abi].Triple
    $linker = Join-Path $toolchain $targets[$abi].Linker
    if (-not (Test-Path $linker)) { throw "Не найден линкер NDK: $linker" }
    $envName = 'CARGO_TARGET_' + ($triple.ToUpper().Replace('-', '_')) + '_LINKER'
    Set-Item -Path "Env:$envName" -Value $linker
    Write-Host "Building $abi ($triple)…"
    & $cargo build --manifest-path (Join-Path $ProjectRoot 'Cargo.toml') --release --target $triple -p artisha-core
    if ($LASTEXITCODE -ne 0) { throw "cargo build failed for $triple" }
    $so = Join-Path $ProjectRoot "target\$triple\release\libartisha_core.so"
    $dest = Join-Path $ProjectRoot "dist\android\$abi"
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    Copy-Item -LiteralPath $so -Destination (Join-Path $dest 'libartisha_core.so') -Force
    # The Android app packages jniLibs; Stage 2 wires these libraries into 1.4.0-experimental.
    $jniDir = Join-Path (Split-Path $ProjectRoot -Parent) "app\src\main\jniLibs\$abi"
    New-Item -ItemType Directory -Force -Path $jniDir | Out-Null
    Copy-Item -LiteralPath $so -Destination (Join-Path $jniDir 'libartisha_core.so') -Force
    Write-Host "  -> dist/android/$abi/libartisha_core.so -> app/src/main/jniLibs/$abi ($((Get-Item $so).Length) bytes)"
}

Write-Host 'Готово. JNI-экспорт: Java_com_artisha_vpn_rust_RustCore_nativeVersion / _nativeParseText.'
