<#
.SYNOPSIS
Reruns the experiments of the paper: the pilot, the main grid or the evaluation of the AIMD queue direction.

.DESCRIPTION
Each set calls sweep.ps1, then moves the results to results\<set> together with the commit (HEAD.txt) and any
uncommitted change (code.diff) they were run with, as results\pilot-0612, results\main-0612 and results\eval-v2. A set takes about 10 min (pilot), 6.5 h (main) and 1.5 h (eval) on the measurement PC.

.EXAMPLE
powershell -ExecutionPolicy Bypass -File scripts\paper-runs.ps1 -Set main
#>
param([Parameter(Mandatory)] [ValidateSet("pilot", "main", "eval")] [string] $Set)
$ErrorActionPreference = "Stop"
Set-Location (Split-Path -Parent $PSScriptRoot)
$s = "scripts\sweep.ps1"
# The AIMD settings of every set: start G 1 ms, target 9 ms (2x the best fixed p99 of the pilot, D28), G in [20 us, 10 ms].
$aimd = @("-Gs", "1000000", "-Target", "9000000", "-GMin", "20000", "-GMax", "10000000", "-Step", "100000")

function Sweep([string[]] $arguments) {
    & powershell -NoProfile -ExecutionPolicy Bypass -File $s @arguments
    # A failed run is logged and the sweep goes on; only a failure of the sweep itself stops the set.
    if ($LASTEXITCODE -ne 0) { Write-Warning "sweep exited with $LASTEXITCODE (see results\sweep.log and results\err)" }
}
function Save([string] $dir) {
    New-Item -ItemType Directory -Force $dir | Out-Null
    git rev-parse HEAD | Set-Content -Encoding ascii "$dir\HEAD.txt"
    git diff --output="$dir\code.diff"
    foreach ($f in "runs.csv", "sweep.log", "timeline", "config", "err") {
        if (Test-Path "results\$f") { Move-Item "results\$f" $dir }
    }
}

switch ($Set) {
    "pilot" {
        Sweep @("-Policy", "fixedG", "-Mixes", "mixed", "-Seeds", "1,2,3"); Save "results\pilot-0612\fixedG-mixed"
        Sweep (@("-Policy", "aimd", "-Mixes", "mixed,burst", "-Seeds", "1,2", "-Directions", "reversed,original") + $aimd)
        Save "results\pilot-0612\aimd"
        Sweep @("-Policy", "fixedG", "-Gs", "50000,1000000,10000000", "-Mixes", "burst", "-Seeds", "1"); Save "results\pilot-0612\fixedG-burst"
    }
    "main" {
        $seeds = "1,2,3,4,5,6,7,8,9,10"
        Sweep @("-Policy", "fixedG", "-Mixes", "easy,mixed,burst", "-Seeds", $seeds)
        Sweep @("-Policy", "neverSplit", "-Mixes", "mixed,burst", "-Seeds", $seeds)
        Sweep (@("-Policy", "aimd", "-Mixes", "easy,mixed,burst", "-Seeds", $seeds, "-Directions", "reversed,original") + $aimd)
        Save "results\main-0612"
    }
    "eval" {
        # Fresh seeds, so the queue direction (designed after seeing seeds 1-10) is not judged on the same loads.
        $seeds = "11,12,13,14,15,16,17,18,19,20"
        Sweep @("-Policy", "fixedG", "-Gs", "100000,1000000,5000000", "-Mixes", "easy,mixed,burst", "-Seeds", $seeds)
        Sweep (@("-Policy", "aimd", "-Mixes", "easy,mixed,burst", "-Seeds", $seeds, "-Directions", "queue") + $aimd)
        Save "results\eval-v2"
    }
}
