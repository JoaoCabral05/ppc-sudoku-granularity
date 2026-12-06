<#
.SYNOPSIS
Runs the experiment grid, one JVM per run, appending each run to results/runs.csv.

.DESCRIPTION
Every combination of G x mix x rate x workers x seed (x direction, for aimd) is one run of ExperimentRunner in a fresh JVM, so
the JIT and heap state of one run cannot affect the next. Runs are executed in a shuffled (seeded) order
so slow drifts of the machine do not line up with one parameter. Runs whose config file already exists
are skipped, so an interrupted sweep can be resumed by running the same command again.

For -Policy aimd, -Gs is the starting G and -Target (the window p99 above which AIMD counts as congested,
in ns) is required.

.EXAMPLE
powershell -File scripts\sweep.ps1 -Mixes easy -Rates 200000 -Seeds 1,2,3
.EXAMPLE
powershell -File scripts\sweep.ps1 -Policy aimd -Gs 1000000 -Mixes burst -Target 20000000 -Directions reversed,original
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
    # Controller period in ms. Part of an aimd run's name; a fixed policy ignores it.
    [int]      $Interval = 50,
    # AIMD only (ignored by fixed policies): congestion direction(s), target p99, bounds and step of G, in ns.
    [string[]] $Directions = @("reversed"),
    [long]     $Target  = 0,
    [long]     $GMin    = 100000,
    [long]     $GMax    = 5000000,
    [long]     $Step    = 100000,
    [string]   $JvmArgs = "-Xms4g -Xmx4g -XX:+UseG1GC",
    # CPUs the runs may use. Default: the 8 P-cores of the measurement PC (Core Ultra 9 275HX: logical
    # CPUs 0,1,10-13,22,23, read from Windows' efficiency classes) plus E-core 2 for the load generator,
    # which must spin because Windows sleeps last at least a timer tick (~15.6 ms). "" = no pinning.
    [string]   $Affinity = "0xC03C07"
)
$ErrorActionPreference = "Stop"
function Expand([string[]] $values) { @($values | ForEach-Object { $_ -split ',' } | Where-Object { $_ -ne '' }) }
$Gs = Expand $Gs; $Mixes = Expand $Mixes; $Rates = Expand $Rates; $Workers = Expand $Workers; $Seeds = Expand $Seeds; $Orders = Expand $Orders
$Directions = Expand $Directions
if ($Policy -eq "aimd") {
    # Checked here so a missing target fails at once, not after the build and the first run.
    if ($Target -le 0) { throw "-Policy aimd needs -Target (window p99 in ns, D28: 2x the p99 of the best fixed G)" }
    if ($GMin -le 0 -or $Step -lt 4) { throw "-GMin must be positive and -Step at least 4 ns" }
    $outside = @($Gs | Where-Object { [long]$_ -lt $GMin -or [long]$_ -gt $GMax })
    if ($outside) { throw "Starting G outside [-GMin, -GMax] = [$GMin, $GMax]: $($outside -join ', ') (give -Gs)" }
} else {
    $Directions = @("reversed")   # not used by fixed policies; one value so the grid is not multiplied
}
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
foreach ($g in $Gs) { foreach ($mix in $Mixes) { foreach ($rate in $Rates) { foreach ($w in $Workers) { foreach ($seed in $Seeds) { foreach ($o in $Orders) { foreach ($d in $Directions) {
    $runs += [pscustomobject]@{ G = $g; Mix = $mix; Rate = $rate; Workers = $w; Seed = $seed; Order = $o; Direction = $d }
} } } } } } }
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
$failed = 0
foreach ($r in $order) {
    $i++
    # Must match RunConfig.id(); AwayFromZero rounds halves like Java's %.0f (PowerShell's default rounds to even).
    $round = { param($x) [math]::Round([double]$x, [MidpointRounding]::AwayFromZero) }
    $id = "{0}-g{1}-{2}-r{3}-w{4}-s{5}-wu{6}-m{7}-q{8}-o{9}" -f $Policy, $r.G, $r.Mix, (& $round $r.Rate), $r.Workers, $r.Seed,
        (& $round $Warmup), (& $round $Measure), $Queue, $r.Order
    if ($Policy -eq "aimd") {
        $id += "-d{0}-L{1}-gmin{2}-gmax{3}-a{4}-i{5}" -f $r.Direction, $Target, $GMin, $GMax, $Step, $Interval
    }
    # Done = its config file exists (written last), or its row is already in runs.csv (a crash just before the config).
    $inRuns = (Test-Path "results\runs.csv") -and (Select-String -Path "results\runs.csv" -Pattern ("^" + [regex]::Escape($id) + ",") -Quiet)
    if ((Test-Path "results\config\$id.txt") -or $inRuns) {
        Log ("{0} [{1}/{2}] skip {3} (already done)" -f (Get-Date -Format s), $i, $order.Count, $id)
        continue
    }
    Log ("{0} [{1}/{2}] run  {3}" -f (Get-Date -Format s), $i, $order.Count, $id)
    $argsList = @($JvmArgs -split ' ') + @("-cp", $cp, "pt.ulisboa.fc.ppc.sudoku.experiment.ExperimentRunner",
        "policy=$Policy", "g=$($r.G)", "mix=$($r.Mix)", "rate=$($r.Rate)", "workers=$($r.Workers)",
        "seed=$($r.Seed)", "warmup=$Warmup", "measure=$Measure", "queue=$Queue", "order=$($r.Order)",
        "interval=$Interval", "direction=$($r.Direction)", "target=$Target", "gmin=$GMin", "gmax=$GMax", "step=$Step")
    # Java's error output goes to a file per run, so a failed run can be diagnosed after the night. With "Stop",
    # PowerShell 5 would turn the first error line into an exception, so it is relaxed for this one call.
    New-Item -ItemType Directory -Force results\err | Out-Null
    $errFile = "results\err\$id.txt"
    $ErrorActionPreference = "Continue"
    $last = (& $java @argsList 2> $errFile | Select-Object -Last 1) -join ''
    $exit = $LASTEXITCODE
    $ErrorActionPreference = "Stop"
    Log $last
    # One failed run must not cost the rest of an overnight sweep: log it and go on.
    if ($exit -ne 0) {
        $failed++
        Log ("{0} FAILED {1} (exit code {2}, see {3})" -f (Get-Date -Format s), $id, $exit, $errFile)
    } elseif ((Get-Item $errFile).Length -eq 0) {
        Remove-Item $errFile
    }
}
Log ("{0} sweep finished: {1} runs, {2} failed" -f (Get-Date -Format s), $order.Count, $failed)
if ($failed -gt 0) { exit 1 }
