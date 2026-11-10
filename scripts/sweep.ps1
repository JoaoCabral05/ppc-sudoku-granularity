<#
.SYNOPSIS
Runs the experiment grid, one JVM per run, appending each run to results/runs.csv.

.DESCRIPTION
Every combination of G x mix x rate x workers x seed is one run of ExperimentRunner in a fresh JVM, so
the JIT and heap state of one run cannot affect the next. Runs are executed in a shuffled (seeded) order
so slow drifts of the machine do not line up with one parameter. Runs whose config file already exists
are skipped, so an interrupted sweep can be resumed by running the same command again.

.EXAMPLE
powershell -File scripts\sweep.ps1 -Mixes easy -Rates 200000 -Seeds 1,2,3
#>
param(
    [string]   $Policy  = "fixedG",
    # Lists are taken as text and split on commas, so "-Gs 1,2" works both in a PowerShell session
    # and through "powershell -File", which passes "1,2" as a single string.
    [string[]] $Gs      = @("20000,50000,100000,200000,500000,1000000,2000000,5000000,10000000"),
    [string[]] $Mixes   = @("easy,mixed"),
    [string[]] $Rates   = @("2000"),
    [string[]] $Workers = @("8"),
    [string[]] $Seeds   = @("1,2,3"),
    [double]   $Warmup  = 10,
    [double]   $Measure = 30,
    [int]      $OrderSeed = 42,
    [string]   $JvmArgs = "-Xms4g -Xmx4g -XX:+UseG1GC"
)
$ErrorActionPreference = "Stop"
function Expand([string[]] $values) { @($values | ForEach-Object { $_ -split ',' } | Where-Object { $_ -ne '' }) }
$Gs = Expand $Gs; $Mixes = Expand $Mixes; $Rates = Expand $Rates; $Workers = Expand $Workers; $Seeds = Expand $Seeds
Set-Location (Split-Path -Parent $PSScriptRoot)

if (-not $env:JAVA_HOME) { throw "JAVA_HOME is not set (it must point to a JDK 21)" }
$java = Join-Path $env:JAVA_HOME "bin\java.exe"

# Compile and let Maven write the dependency classpath, so no jar path is hard-coded.
& mvn -q -B compile dependency:build-classpath "-Dmdep.outputFile=target/classpath.txt"
if ($LASTEXITCODE -ne 0) { throw "Maven build failed" }
$cp = "target\classes;" + (Get-Content target\classpath.txt -Raw).Trim()

$runs = @()
foreach ($g in $Gs) { foreach ($mix in $Mixes) { foreach ($rate in $Rates) { foreach ($w in $Workers) { foreach ($seed in $Seeds) {
    $runs += [pscustomobject]@{ G = $g; Mix = $mix; Rate = $rate; Workers = $w; Seed = $seed }
} } } } }
# Get-Random with a seed gives the same shuffled order every time the same grid is run.
$order = @($runs | Get-Random -Count $runs.Count -SetSeed $OrderSeed)

New-Item -ItemType Directory -Force results | Out-Null
$log = "results\sweep.log"
$i = 0
foreach ($r in $order) {
    $i++
    $id = "{0}-g{1}-{2}-r{3}-w{4}-s{5}" -f $Policy, $r.G, $r.Mix, [math]::Round([double]$r.Rate), $r.Workers, $r.Seed
    if (Test-Path "results\config\$id.txt") {
        "{0} [{1}/{2}] skip {3} (already done)" -f (Get-Date -Format s), $i, $order.Count, $id | Tee-Object -Append $log
        continue
    }
    "{0} [{1}/{2}] run  {3}" -f (Get-Date -Format s), $i, $order.Count, $id | Tee-Object -Append $log
    $argsList = @($JvmArgs -split ' ') + @("-cp", $cp, "pt.ulisboa.fc.ppc.sudoku.experiment.ExperimentRunner",
        "policy=$Policy", "g=$($r.G)", "mix=$($r.Mix)", "rate=$($r.Rate)", "workers=$($r.Workers)",
        "seed=$($r.Seed)", "warmup=$Warmup", "measure=$Measure")
    & $java @argsList | Select-Object -Last 1 | Tee-Object -Append $log
    if ($LASTEXITCODE -ne 0) { throw "Run $id failed" }
}
"{0} sweep finished: {1} runs" -f (Get-Date -Format s), $order.Count | Tee-Object -Append $log
