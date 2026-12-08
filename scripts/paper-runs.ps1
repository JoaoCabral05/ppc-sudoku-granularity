<#
.SYNOPSIS
Reruns the experiments of the paper: the pilot, the main grid, the evaluation of the AIMD queue direction, the 3000 req/s burst,
or the repeats without JIT inlining of splitShallowest.

.DESCRIPTION
Each set calls sweep.ps1, then moves the results to a new folder results\<set>-<start time>, together with the commit
(HEAD.txt) and any uncommitted change (code.diff) they were run with. Both are saved before the first run, and the
set stops if the code changes before it ends. All sets but the pilot run seed by seed, every policy within each seed, so a slow
drift of the machine does not line up with one policy. An interrupted set, or one with failed runs, is resumed by the
same command. Takes about 30 min (pilot), 6 h (main), 1.5 h (eval), 2.5 h (overload and overload-noinline) and
2 h 40 min (noinline) on the measurement PC.

.EXAMPLE
powershell -ExecutionPolicy Bypass -File scripts\paper-runs.ps1 -Set main
#>
param(
    [Parameter(Mandatory)] [ValidateSet("pilot", "main", "eval", "overload", "noinline", "overload-noinline")] [string] $Set,
    # AIMD target p99 in ns: about 2x the best mean p99 of a fixed G in the pilot (4.09 ms).
    [long] $Target = 8000000
)
$ErrorActionPreference = "Stop"
Set-Location (Split-Path -Parent $PSScriptRoot)
# The AIMD settings of every set: start G 1 ms, G in [20 us, 10 ms].
$aimd = @("-Policy", "aimd", "-Gs", "1000000", "-Target", "$Target", "-GMin", "20000", "-GMax", "10000000", "-Step", "100000")
$failed = 0

function Get-Code([string] $diffFile) {
    if (git ls-files --others --exclude-standard src pom.xml) { throw "Untracked files in src would be missing from code.diff: git add them first" }
    git diff HEAD --output="$diffFile" -- src scripts pom.xml
    if ($LASTEXITCODE -ne 0) { throw "git diff failed" }
    "$(git rev-parse HEAD) $((Get-FileHash $diffFile).Hash)"
}
function Sweep([string[]] $arguments) {
    if ((Get-Code "results\now.diff") -ne $script:code) { throw "The code changed since this set started: its runs would not be comparable" }
    & powershell -NoProfile -ExecutionPolicy Bypass -File scripts\sweep.ps1 @arguments
    # One failed run must not cost the rest of the night: go on, but do not save the set as finished.
    if ($LASTEXITCODE -ne 0) { $script:failed++ }
}
function Save([string] $dir) {
    if ($script:failed) { throw "$($script:failed) sweeps had failures (see results\sweep.log and results\err); run the same command again to retry them" }
    New-Item -ItemType Directory -Force $dir | Out-Null
    Copy-Item results\HEAD.txt, results\code.diff $dir
    foreach ($f in "runs.csv", "sweep.log", "timeline", "config", "err") {
        if (Test-Path "results\$f") { Move-Item "results\$f" $dir }
    }
}

# results\started.txt marks a set in progress: its name and target, then its folder.
$marker = "results\started.txt"
New-Item -ItemType Directory -Force results | Out-Null
if (Test-Path $marker) {
    $name, $dir = Get-Content $marker
    if ($name -ne "$Set $Target") { throw "Another set is in progress ($name): finish it or move its files out of results first" }
    $script:code = "$(Get-Content results\HEAD.txt) $((Get-FileHash results\code.diff).Hash)"
} else {
    foreach ($f in "runs.csv", "config", "timeline") { if (Test-Path "results\$f") { throw "results\$f is left from other runs: move it away first" } }
    $dir = "results\$Set-$(Get-Date -Format yyyyMMdd-HHmm)"
    $script:code = Get-Code "results\code.diff"
    git rev-parse HEAD | Set-Content -Encoding ascii results\HEAD.txt
    "$Set $Target", $dir | Set-Content -Encoding ascii $marker
}

switch ($Set) {
    { $_ -like "*noinline" } {
        # The eval set and main 2000 req/s bursts (or the overload set) again, without inlining splitShallowest into the search
        # loop: with it, the JIT sometimes recompiles the loop into a version about 2x slower for the rest of the run.
        $env:JDK_JAVA_OPTIONS = '-XX:CompileCommand=dontinline,pt.ulisboa.fc.ppc.sudoku.solver.Solver$Search::splitShallowest'
    }
    "pilot" {
        if (-not (Test-Path "$dir\fixedG-mixed")) { Sweep @("-Policy", "fixedG", "-Mixes", "mixed", "-Seeds", "1,2,3"); Save "$dir\fixedG-mixed" }
        if (-not (Test-Path "$dir\aimd")) { Sweep ($aimd + @("-Mixes", "mixed,burst", "-Seeds", "1,2", "-Directions", "reversed,original")); Save "$dir\aimd" }
        Sweep @("-Policy", "fixedG", "-Gs", "50000,1000000,10000000", "-Mixes", "burst", "-Seeds", "1"); Save "$dir\fixedG-burst"
    }
    "main" {
        foreach ($seed in 1..10) {
            # The run order is shuffled differently for every seed.
            $s = @("-Seeds", "$seed", "-OrderSeed", "$seed")
            Sweep ($s + @("-Policy", "fixedG", "-Mixes", "easy,mixed,burst"))
            Sweep ($s + @("-Policy", "neverSplit", "-Mixes", "mixed,burst"))
            Sweep ($s + $aimd + @("-Mixes", "easy,mixed,burst", "-Directions", "reversed,original"))
        }
        Save $dir
    }
    "eval" {
        # Fresh seeds, so the queue direction (designed after seeing seeds 1-10) is not judged on the same loads.
        foreach ($seed in 11..20) {
            $s = @("-Seeds", "$seed", "-OrderSeed", "$seed")
            Sweep ($s + @("-Policy", "fixedG", "-Gs", "100000,1000000,5000000", "-Mixes", "easy,mixed,burst"))
            Sweep ($s + $aimd + @("-Mixes", "easy,mixed,burst", "-Directions", "queue"))
        }
        Save $dir
    }
    { $_ -like "overload*" } {
        # 3000 req/s: the hard burst brings more work than the 8 workers can do, so a backlog builds up.
        foreach ($seed in 21..30) {
            $s = @("-Seeds", "$seed", "-OrderSeed", "$seed", "-Rates", "3000", "-Mixes", "burst")
            Sweep ($s + @("-Policy", "fixedG"))
            Sweep ($s + @("-Policy", "neverSplit"))
            Sweep ($s + $aimd + @("-Directions", "reversed,original,queue"))
        }
        Save $dir
    }
    "noinline" {
        if (-not (Test-Path "$dir\eval")) {
            foreach ($seed in 11..20) {
                $s = @("-Seeds", "$seed", "-OrderSeed", "$seed")
                Sweep ($s + @("-Policy", "fixedG", "-Gs", "100000,1000000,5000000", "-Mixes", "easy,mixed,burst"))
                Sweep ($s + $aimd + @("-Mixes", "easy,mixed,burst", "-Directions", "queue"))
            }
            Save "$dir\eval"
        }
        foreach ($seed in 1..10) {
            $s = @("-Seeds", "$seed", "-OrderSeed", "$seed", "-Mixes", "burst")
            Sweep ($s + @("-Policy", "fixedG"))
            Sweep ($s + $aimd + @("-Directions", "reversed,original"))
        }
        Save "$dir\main-burst"
    }
}
Remove-Item $marker, results\HEAD.txt, results\code.diff, results\now.diff
"saved in $dir"
