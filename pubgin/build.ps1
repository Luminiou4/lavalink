$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$javac = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\javac.exe")) { "$env:JAVA_HOME\bin\javac.exe" } else { 'C:\Program Files\Java\jdk-17\bin\javac.exe' }
$jar = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\jar.exe")) { "$env:JAVA_HOME\bin\jar.exe" } else { 'C:\Program Files\Java\jdk-17\bin\jar.exe' }

$stubsOut = Join-Path $root 'out\stubs'
$distDir = Join-Path $root 'dist'
New-Item -ItemType Directory -Force -Path $stubsOut, $distDir | Out-Null

$stubFiles = Get-ChildItem -Path (Join-Path $root 'stubs') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
& $javac --release 17 -encoding UTF-8 -d $stubsOut $stubFiles
if ($LASTEXITCODE -ne 0) { throw "Failed compiling stubs" }

foreach ($name in @('tiktok', 'tidal', 'zingmp3', 'nhaccuatui', 'ncs', 'instagram', 'facebook', 'threads', 'x')) {
    $pluginDir = Join-Path $root $name
    $outDir = Join-Path $root "out\$name"
    if (Test-Path $outDir) { Remove-Item -Recurse -Force $outDir }
    New-Item -ItemType Directory -Force -Path $outDir | Out-Null

    $srcs = Get-ChildItem -Path (Join-Path $pluginDir 'src') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
    & $javac --release 17 -encoding UTF-8 -cp $stubsOut -d $outDir $srcs
    if ($LASTEXITCODE -ne 0) { throw "Failed compiling $name" }

    $jarOut = Join-Path $distDir "$name-plugin-1.0.0.jar"
    if (Test-Path $jarOut) { Remove-Item -Force $jarOut }
    & $jar cf $jarOut -C $outDir . -C (Join-Path $pluginDir 'resources') .
    if ($LASTEXITCODE -ne 0) { throw "Failed packaging $name" }
    Write-Host "Built $jarOut ($((Get-Item $jarOut).Length) bytes)"
}
