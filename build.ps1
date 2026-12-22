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
if (Test-Path $Classes) { Remove-Item -LiteralPath $Classes -Recurse -Force }
if (Test-Path $AppDir) { Remove-Item -LiteralPath $AppDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $Classes, $AppDir | Out-Null

$sources = Get-ChildItem (Join-Path $Src '*.java') -Recurse -File | ForEach-Object { $_.FullName }
$argFile = Join-Path $Build 'sources.txt'
[System.IO.File]::WriteAllLines($argFile, $sources, [System.Text.UTF8Encoding]::new($false))
& $Javac -encoding UTF-8 --release 17 -d $Classes "@$argFile"
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

Copy-Item -LiteralPath $Resources -Destination (Join-Path $AppDir 'resources') -Recurse -Force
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
    $args = @('--type','app-image','--name','Artisha Connect','--input',$AppDir,'--main-jar','ArtishaConnect.jar','--main-class','com.artisha.connect.Main','--app-version','1.0.0','--vendor','Artisha','--dest',$Dist,'--java-options','-Dfile.encoding=UTF-8','--java-options','-Xmx512m')
    if (Test-Path $ico) { $args += @('--icon', $ico) }
    & $Jpackage @args
    if ($LASTEXITCODE -ne 0) { throw 'jpackage failed' }
    Write-Host "PACKAGED: $Image"
}
if ($Installer) {
    $appInfo = Get-Content (Join-Path $Src 'com\artisha\connect\AppInfo.java') -Raw
    $ver = [regex]::Match($appInfo, 'VERSION_NAME\s*=\s*"([^"]+)"').Groups[1].Value
    $numericVersion = ($ver -split '-')[0]
    if (-not (Get-Command candle.exe -ErrorAction SilentlyContinue) -or -not (Get-Command light.exe -ErrorAction SilentlyContinue)) {
        throw 'Для EXE-установщика нужен WiX Toolset 3.x (candle.exe и light.exe) в PATH.'
    }
    $InstallerDir = Join-Path $ProjectRoot 'dist\installer'
    if (Test-Path $InstallerDir) { Remove-Item -LiteralPath $InstallerDir -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $InstallerDir | Out-Null
    & $Jpackage @('--type','exe','--name','Artisha Connect','--input',$AppDir,'--main-jar','ArtishaConnect.jar','--main-class','com.artisha.connect.Main','--app-version',$numericVersion,'--vendor','Artisha','--dest',$InstallerDir,'--icon',(Join-Path $Resources 'app.ico'),'--java-options','-Dfile.encoding=UTF-8','--java-options','-Xmx512m','--win-per-user-install','--win-shortcut','--win-menu','--win-menu-group','Artisha Connect','--win-upgrade-uuid','8f0f5b8a-2d8f-4d2e-9c3c-1a7e6c4b9d21') | Out-Host
    if ($LASTEXITCODE -ne 0) { throw 'jpackage exe installer failed' }
    $builtInstaller = Join-Path $InstallerDir "Artisha Connect-$numericVersion.exe"
    $installerTarget = Join-Path $InstallerDir "ArtishaConnect-Setup-$ver.exe"
    if ($builtInstaller -ne $installerTarget) { Move-Item -LiteralPath $builtInstaller -Destination $installerTarget -Force }
    Write-Host "INSTALLER: $installerTarget"
}
Write-Host 'BUILD_OK'
