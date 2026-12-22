#requires -Version 7.0
<#
.SYNOPSIS
Проверяет JNI-мост artisha-core на обычной JVM (без Android-устройства).

.DESCRIPTION
1. Собирает хостовую cdylib (artisha_core.dll на Windows).
2. Компилирует Java-класс с теми же package/class/native-сигнатурами, что у Kotlin RustCore.
3. Вызывает nativeVersion / nativeParseText / nativeBuildConfig и проверяет JSON-контракт.

Требуется JDK 17 (JAVA_HOME или C:\Android\jdk17). Для сборки на Windows нужен
работающий host-линкер (в нашем окружении — GNU toolchain + MinGW-w64 в PATH).
#>
[CmdletBinding()]
param(
    [string]$ProjectRoot = (Split-Path $PSScriptRoot -Parent),
    [string]$Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
$ProjectRoot = [System.IO.Path]::GetFullPath($ProjectRoot)
if (-not $Jdk -or -not (Test-Path (Join-Path $Jdk 'bin\java.exe'))) {
    if (Test-Path 'C:\Android\jdk17\bin\java.exe') { $Jdk = 'C:\Android\jdk17' } else { throw 'JDK 17 не найден: задайте JAVA_HOME или -Jdk.' }
}
$cargoCommand = Get-Command cargo -ErrorAction SilentlyContinue
$cargo = if ($cargoCommand) { $cargoCommand.Source } else { Join-Path $HOME '.cargo\bin\cargo.exe' }
if (-not (Test-Path $cargo)) { throw 'cargo не найден.' }

& $cargo build --manifest-path (Join-Path $ProjectRoot 'Cargo.toml') --release -p artisha-core
if ($LASTEXITCODE -ne 0) { throw 'cargo build (host) failed' }
$dll = if ($IsWindows) { Join-Path $ProjectRoot 'target\release\artisha_core.dll' } elseif ($IsMacOS) { Join-Path $ProjectRoot 'target\release\libartisha_core.dylib' } else { Join-Path $ProjectRoot 'target\release\libartisha_core.so' }
if (-not (Test-Path $dll)) { throw "Не найдена хостовая библиотека: $dll" }

$probeSource = Join-Path $PSScriptRoot 'jni-host-probe'
$outDir = Join-Path ([System.IO.Path]::GetTempPath()) ('artisha-jni-probe-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $outDir | Out-Null
try {
    & (Join-Path $Jdk 'bin\javac.exe') -encoding UTF-8 -d $outDir (Join-Path $probeSource 'com\artisha\vpn\rust\RustCore.java')
    if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
    & (Join-Path $Jdk 'bin\java.exe') '-Dfile.encoding=UTF-8' -cp $outDir com.artisha.vpn.rust.RustCore $dll
    if ($LASTEXITCODE -ne 0) { throw 'JNI host probe failed' }
} finally {
    Remove-Item -LiteralPath $outDir -Recurse -Force -ErrorAction SilentlyContinue
}
