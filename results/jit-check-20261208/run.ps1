param([string]$Seeds="31..50",[string]$Gs="200000,1000000",[string]$Extra="",[string]$Tag="base")
$ErrorActionPreference="Continue"
Set-Location $PSScriptRoot
$java=Join-Path $env:JAVA_HOME "bin\java.exe"
$cp="$PSScriptRoot\classes;"+(Get-Content classpath.txt -Raw).Trim()
New-Item -ItemType Directory -Force $Tag | Out-Null
if(-not(Test-Path "$Tag\data")){Copy-Item -Recurse data "$Tag\data"}
Set-Location $Tag
[Diagnostics.Process]::GetCurrentProcess().ProcessorAffinity=[IntPtr][long]0xC03C07
$a,$b=$Seeds -split '\.\.'
foreach($s in ([int]$a)..([int]$b)){foreach($g in $Gs -split ','){
 $j=@("-Xms4g","-Xmx4g","-XX:+UseG1GC","-XX:+UnlockDiagnosticVMOptions","-XX:+LogCompilation","-XX:LogFile=jit-g$g-s$s.xml")
 if(Test-Path "../$Tag.args"){$j+=Get-Content "../$Tag.args"}
 & $java @j -cp $cp pt.ulisboa.fc.ppc.sudoku.experiment.ExperimentRunner policy=fixedG g=$g mix=burst rate=2000 workers=8 seed=$s warmup=10 measure=30 queue=10000 order=parts interval=50 2>> err.txt | Select-Object -Last 1
 "exit $LASTEXITCODE $(Get-Date -Format s) g$g s$s"
}}
"JIT DONE"
