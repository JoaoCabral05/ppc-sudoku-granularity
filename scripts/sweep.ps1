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
    # Which work a free worker takes first: "parts" (split parts) or "requests" (new requests).
    [string[]] $Orders  = @("parts"),
    # Lists are taken as text and split on commas, so "-Gs 1,2" works both in a PowerShell session
    # and through "powershell -File", which passes "1,2" as a single string.
    [string[]] $Gs      = @("20000,50000,100000,200000,500000,1000000,2000000,5000000,10000000"),
    [string[]] $Mixes   = @("easy,mixed"),
    [string[]] $Rates   = @("2000"),
    [string[]] $Workers = @("8"),
    [string[]] $Seeds   = @("1,2,3"),
    [double]   $Warmup  = 10,
    [double]   $Measure = 30,
    [int]      $Queue   = 10000,
    [int]      $OrderSeed = 42,
    [string]   $JvmArgs = "-Xms4g -Xmx4g -XX:+UseG1GC",
    # CPUs the runs may use. Default: the 8 P-cores of the measurement PC (Core Ultra 9 275HX: logical
    # CPUs 0,1,10-13,22,23, read from Windows' efficiency classes) plus E-core 2 for the load generator,
    # which must spin because Windows sleeps last at least a timer tick (~15.6 ms). "" = no pinning.
    [string]   $Affinity = "0xC03C07"
)
$ErrorActionPreference = "Stop"
function Expand([string[]] $values) { @($values | ForEach-Object { $_ -split ',' } | Where-Object { $_ -ne '' }) }
$Gs = Expand $Gs; $Mixes = Expand $Mixes; $Rates = Expand $Rates; $Workers = Expand $Workers; $Seeds = Expand $Seeds; $Orders = Expand $Orders
Set-Location (Split-Path -Parent $PSScriptRoot)

if (-not $env:JAVA_HOME) { throw "JAVA_HOME is not set (it must point to a JDK 21)" }
$java = Join-Path $env:JAVA_HOME "bin\java.exe"

# Clean build, so classes written by an IDE (possibly with another JDK) are never reused, and let Maven
# write the dependency classpath, so no jar path is hard-coded.
& mvn -q -B clean compile dependency:build-classpath "-Dmdep.outputFile=target/classpath.txt"
if ($LASTEXITCODE -ne 0) { throw "Maven build failed" }
# Run from a private copy of the classes: an IDE or a rebuild that rewrites target\classes during a
# long sweep would otherwise change the code under the remaining runs.
$snapshot = "target\sweep-classes"
if (Test-Path $snapshot) { Remove-Item -Recurse -Force $snapshot }
Copy-Item -Recurse target\classes $snapshot
# Class file major version 65 = Java 21; anything else means the classes were not built by this JDK.
$probe = [System.IO.File]::ReadAllBytes((Join-Path $snapshot "pt\ulisboa\fc\ppc\sudoku\experiment\ExperimentRunner.class"))
$major = $probe[6] * 256 + $probe[7]
if ($major -ne 65) { throw "Classes have class-file version $major, expected 65 (Java 21): another compiler (an IDE?) wrote target\classes" }
$cp = "$snapshot;" + (Get-Content target\classpath.txt -Raw).Trim()

$runs = @()
foreach ($g in $Gs) { foreach ($mix in $Mixes) { foreach ($rate in $Rates) { foreach ($w in $Workers) { foreach ($seed in $Seeds) { foreach ($o in $Orders) {
    $runs += [pscustomobject]@{ G = $g; Mix = $mix; Rate = $rate; Workers = $w; Seed = $seed; Order = $o }
} } } } } }
# Get-Random with a seed gives the same shuffled order every time the same grid is run.
$order = @($runs | Get-Random -Count $runs.Count -SetSeed $OrderSeed)

New-Item -ItemType Directory -Force results | Out-Null
$log = Join-Path (Get-Location) "results\sweep.log"
$utf8 = New-Object System.Text.UTF8Encoding $false
# Windows PowerShell 5 writes UTF-16 with Tee-Object; write the log as plain UTF-8 instead.
function Log([string] $line) { Write-Output $line; [System.IO.File]::AppendAllText($log, $line + "`r`n", $utf8) }
# Set after the build so Maven is not pinned; every JVM started below inherits this mask from the script.
if ($Affinity) { [System.Diagnostics.Process]::GetCurrentProcess().ProcessorAffinity = [IntPtr][long]$Affinity }
Log ("{0} affinity {1}" -f (Get-Date -Format s), $(if ($Affinity) { $Affinity } else { "none" }))
$i = 0
foreach ($r in $order) {
    $i++
    # Must match RunConfig.id(); AwayFromZero rounds halves like Java's %.0f (PowerShell's default rounds to even).
    $round = { param($x) [math]::Round([double]$x, [MidpointRounding]::AwayFromZero) }
    $id = "{0}-g{1}-{2}-r{3}-w{4}-s{5}-wu{6}-m{7}-q{8}-o{9}" -f $Policy, $r.G, $r.Mix, (& $round $r.Rate), $r.Workers, $r.Seed,
        (& $round $Warmup), (& $round $Measure), $Queue, $r.Order
    if (Test-Path "results\config\$id.txt") {
        Log ("{0} [{1}/{2}] skip {3} (already done)" -f (Get-Date -Format s), $i, $order.Count, $id)
        continue
    }
    Log ("{0} [{1}/{2}] run  {3}" -f (Get-Date -Format s), $i, $order.Count, $id)
    $argsList = @($JvmArgs -split ' ') + @("-cp", $cp, "pt.ulisboa.fc.ppc.sudoku.experiment.ExperimentRunner",
        "policy=$Policy", "g=$($r.G)", "mix=$($r.Mix)", "rate=$($r.Rate)", "workers=$($r.Workers)",
        "seed=$($r.Seed)", "warmup=$Warmup", "measure=$Measure", "queue=$Queue", "order=$($r.Order)")
    Log ((& $java @argsList | Select-Object -Last 1) -join '')
    if ($LASTEXITCODE -ne 0) { throw "Run $id failed" }
}
Log ("{0} sweep finished: {1} runs" -f (Get-Date -Format s), $order.Count)
