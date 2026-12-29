$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$src = Join-Path $root 'app/src/main/java/ar/fenix52'
$out = Join-Path $root 'build/check'
New-Item -ItemType Directory -Force $out | Out-Null
& "$env:JAVA_HOME/bin/javac" -encoding UTF-8 -d $out "$src/Stream.java" "$PSScriptRoot/Trip.java" "$src/Capture.java" "$PSScriptRoot/LiveTest.java" "$src/SessionLog.java" "$src/Diagnostic.java" "$src/Engine.java" "$src/D3.java" "$PSScriptRoot/Verify.java" "$PSScriptRoot/Bench.java"
if ($LASTEXITCODE) { throw 'javac failed' }
& "$env:JAVA_HOME/bin/java" -cp $out ar.fenix52.Verify @args
if ($LASTEXITCODE) { throw 'Verification failed' }
