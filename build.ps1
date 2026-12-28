param(
    [switch]$SkipTests,
    [switch]$Package,
    [switch]$Installer
)
$ErrorActionPreference = 'Stop'
$ProjectRoot = $PSScriptRoot
$Jdk = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) { $env:JAVA_HOME } else { 'C:\Android\jdk17' }
$Javac = Join-Path $Jdk 'bin\javac.exe'
$Jar = Join-Path $Jdk 'bin\jar.exe'
$Java = Join-Path $Jdk 'bin\java.exe'
$Jpackage = Join-Path $Jdk 'bin\jpackage.exe'
if (-not (Test-Path $Javac)) { throw 'JDK 17 не найден: задайте JAVA_HOME' }

$Build = Join-Path $ProjectRoot 'build'
$Classes = Join-Path $Build 'classes'
$AppDir = Join-Path $Build 'app'
$Src = Join-Path $ProjectRoot 'src\main\java'
$Resources = Join-Path $ProjectRoot 'resources'
$Csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$MemoryProbeDir = Join-Path $Build 'memory-probe'
New-Item -ItemType Directory -Force -Path $MemoryProbeDir | Out-Null
if (-not (Test-Path $Csc)) { throw 'Не найден .NET Framework 4 csc.exe для сборки MemoryProbe.' }
& $Csc '/nologo' '/target:winexe' '/platform:anycpu' '/optimize+' "/out:$MemoryProbeDir\ArtishaMemProbe.exe" (Join-Path $ProjectRoot 'tools\MemoryProbe.cs') | Out-Host
if ($LASTEXITCODE -ne 0) { throw 'csc memory-probe build failed' }
$UninstallerSrc = Join-Path $ProjectRoot 'tools\ArtishaUninstall.cs'
$UninstallerExe = Join-Path $Build 'ArtishaUninstall.exe'
$UninstallerIcon = Join-Path $ProjectRoot 'resources\app.ico'
& $Csc '/nologo' '/target:winexe' '/platform:anycpu' '/optimize+' "/win32icon:$UninstallerIcon" "/out:$UninstallerExe" '/reference:System.Windows.Forms.dll' $UninstallerSrc | Out-Host
if ($LASTEXITCODE -ne 0) { throw 'csc uninstaller build failed' }
if (Test-Path $Classes) { Remove-Item -LiteralPath $Classes -Recurse -Force }
if (Test-Path $AppDir) { Remove-Item -LiteralPath $AppDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $Classes, $AppDir | Out-Null

$sources = Get-ChildItem (Join-Path $Src '*.java') -Recurse -File | ForEach-Object { $_.FullName }
$argFile = Join-Path $Build 'sources.txt'
[System.IO.File]::WriteAllLines($argFile, $sources, [System.Text.UTF8Encoding]::new($false))
& $Javac -encoding UTF-8 --release 17 -d $Classes "@$argFile"
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

Copy-Item -LiteralPath $Resources -Destination (Join-Path $AppDir 'resources') -Recurse -Force
# The in-app release history reads the same root changelog from the packaged resources.
Copy-Item -LiteralPath (Join-Path $ProjectRoot 'CHANGELOG.md') -Destination (Join-Path $AppDir 'resources\CHANGELOG.md') -Force
Copy-Item -LiteralPath (Join-Path $MemoryProbeDir 'ArtishaMemProbe.exe') -Destination (Join-Path $AppDir 'resources\bin\ArtishaMemProbe.exe') -Force
& $Jar cfe (Join-Path $AppDir 'ArtishaConnect.jar') com.artisha.connect.Main -C $Classes .
if ($LASTEXITCODE -ne 0) { throw 'jar failed' }

if (-not $SkipTests) {
    $testData = Join-Path ([System.IO.Path]::GetTempPath()) ('artisha-desktop-test-' + [guid]::NewGuid().ToString('N'))
    & $Java '-Dfile.encoding=UTF-8' "-Dartisha.home=$(Join-Path $AppDir 'resources')" "-Dartisha.dataDir=$testData" '-cp' (Join-Path $AppDir 'ArtishaConnect.jar') com.artisha.connect.Main --self-test
    $code = $LASTEXITCODE
    Remove-Item -LiteralPath $testData -Recurse -Force -ErrorAction SilentlyContinue
    if ($code -ne 0) { throw "self-test failed with exit $code" }
}

if ($Package) {
    $Dist = Join-Path $ProjectRoot 'dist'
    $Image = Join-Path $Dist 'Artisha Connect'
    if (Test-Path $Image) { Remove-Item -LiteralPath $Image -Recurse -Force }
    $ico = Join-Path $Resources 'app.ico'
    $packageInfo = Get-Content (Join-Path $Src 'com\artisha\connect\AppInfo.java') -Raw
    $packageVer = ([regex]::Match($packageInfo, 'VERSION_NAME\s*=\s*"([^"]+)"').Groups[1].Value -split '-')[0]
    $args = @('--type','app-image','--name','Artisha Connect','--input',$AppDir,'--main-jar','ArtishaConnect.jar','--main-class','com.artisha.connect.Main','--app-version',$packageVer,'--vendor','Artisha Studio','--dest',$Dist,'--java-options','-Dfile.encoding=UTF-8','--java-options','-Xmx512m')
    if (Test-Path $ico) { $args += @('--icon', $ico) }
    & $Jpackage @args
    if ($LASTEXITCODE -ne 0) { throw 'jpackage failed' }
    # Every Windows launch must already have administrator rights: TUN/Wintun needs them, and an
    # in-app UAC dialog for UDP/TUN is exactly the repeated prompt this release removes. jpackage
    # cannot emit requestedExecutionLevel, so patch the built launcher's RT_MANIFEST resource.
    & (Join-Path $ProjectRoot 'tools\require-admin-manifest.ps1') -Exe (Join-Path $Image 'Artisha Connect.exe')
    foreach ($doc in 'README.md','CHANGELOG.md','LICENSE','NOTICE.md') {
        $docPath = Join-Path $ProjectRoot $doc
        if (Test-Path $docPath) { Copy-Item -LiteralPath $docPath -Destination $Image -Force }
    }
    Copy-Item -LiteralPath $UninstallerExe -Destination (Join-Path $Image 'ArtishaUninstall.exe') -Force
    Write-Host "PACKAGED: $Image"
}
if ($Installer) {
    $appInfo = Get-Content (Join-Path $Src 'com\artisha\connect\AppInfo.java') -Raw
    $ver = [regex]::Match($appInfo, 'VERSION_NAME\s*=\s*"([^"]+)"').Groups[1].Value
    $Image = Join-Path $ProjectRoot 'dist\Artisha Connect'
    if (-not (Test-Path (Join-Path $Image 'Artisha Connect.exe'))) { throw 'Сначала выполните сборку с -Package (нужен dist\Artisha Connect).' }
    $csc = 'C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe'
    if (-not (Test-Path $csc)) { throw 'Не найден .NET Framework 4 csc.exe для сборки установщика.' }
    $InstallerDir = Join-Path $ProjectRoot 'dist\installer'
    if (Test-Path $InstallerDir) { Remove-Item -LiteralPath $InstallerDir -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $InstallerDir | Out-Null
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $payload = Join-Path $Build 'installer-payload.zip'
    if (Test-Path $payload) { Remove-Item -LiteralPath $payload -Force }
    [System.IO.Compression.ZipFile]::CreateFromDirectory($Image, $payload, [System.IO.Compression.CompressionLevel]::Optimal, $false)
    $bit = Join-Path $Build 'installer-build'
    New-Item -ItemType Directory -Force -Path $bit | Out-Null
    $infoFile = Join-Path $bit 'InstallerInfo.cs'
    Set-Content -Path $infoFile -Encoding UTF8 -Value @"
namespace ArtishaInstall {
    static class InstallerInfo {
        public const string Version = "$ver";
    }
}
"@
    $installerTarget = Join-Path $InstallerDir "ArtishaConnect-Setup-$ver.exe"
    $iconPath = Join-Path $Resources 'app.ico'
    & $csc '/nologo' '/target:winexe' '/platform:anycpu' '/optimize+' "/win32icon:$iconPath" "/out:$installerTarget" '/reference:System.Windows.Forms.dll' '/reference:System.Drawing.dll' '/reference:System.IO.Compression.dll' '/reference:System.IO.Compression.FileSystem.dll' "/resource:$payload,payload.zip" $infoFile (Join-Path $ProjectRoot 'installer\Installer.cs') (Join-Path $ProjectRoot 'installer\InstallerUi.cs') | Out-Host
    if ($LASTEXITCODE -ne 0) { throw 'csc installer build failed' }
    Write-Host "INSTALLER: $installerTarget ($((Get-Item $installerTarget).Length) bytes)"
}
Write-Host 'BUILD_OK'
