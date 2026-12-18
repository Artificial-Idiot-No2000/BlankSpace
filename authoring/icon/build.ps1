#requires -Version 7
[CmdletBinding()]
param(
    [string]$JdkHome = $env:JAVA_HOME,
    [string]$ReferenceRes,
    [ValidateSet('A','B','C')][string]$Choice = 'B'
)
$ErrorActionPreference = 'Stop'
if (-not $JdkHome) {
    $found = Get-Command javac.exe -ErrorAction SilentlyContinue
    if ($found -and (Split-Path -Leaf (Split-Path -Parent $found.Source)) -eq 'bin') {
        $JdkHome = Split-Path -Parent (Split-Path -Parent $found.Source)
    } else {
        $JdkHome = (Get-ChildItem -Path "$env:ProgramFiles\Java" -Directory -Filter 'jdk-17*' |
            Sort-Object Name -Descending | Select-Object -First 1).FullName
    }
}
if (-not $JdkHome -or -not (Test-Path -LiteralPath "$JdkHome\bin\javac.exe")) {
    throw 'Pass -JdkHome with a JDK 17 installation.'
}
if ($ReferenceRes) { $ReferenceRes = (Resolve-Path -LiteralPath $ReferenceRes).Path }
Push-Location -LiteralPath $PSScriptRoot
try {
    $vm = @('-Xmx168m','-XX:ActiveProcessorCount=2','-XX:+UseSerialGC','-XX:ReservedCodeCacheSize=32m',
        '-XX:MaxDirectMemorySize=32m','-Djava.awt.headless=true',"-Djava.io.tmpdir=$PSScriptRoot",'-cp','classes')
    function Invoke-BrandJava([string]$Executable,[string[]]$Options) {
        $start = [System.Diagnostics.ProcessStartInfo]::new()
        $start.FileName = Join-Path $JdkHome "bin\$Executable.exe"
        $start.UseShellExecute = $false
        $start.CreateNoWindow = $true
        $start.WorkingDirectory = $PSScriptRoot
        $start.RedirectStandardOutput = $true
        $start.RedirectStandardError = $true
        foreach ($arg in $Options) { $start.ArgumentList.Add($arg) }
        $job = [System.Diagnostics.Process]::Start($start)
        $peak = 0L
        try {
            $stdout = $job.StandardOutput.ReadToEndAsync()
            $stderr = $job.StandardError.ReadToEndAsync()
            while (-not $job.WaitForExit(40)) {
                $job.Refresh()
                if (-not $job.HasExited) {
                    try { $peak = [Math]::Max($peak,$job.PeakWorkingSet64) }
                    catch [System.InvalidOperationException] { if (-not $job.HasExited) { throw } }
                }
            }
            $out = $stdout.GetAwaiter().GetResult().Trim()
            $err = $stderr.GetAwaiter().GetResult().Trim()
            if ($out) { Write-Output $out }
            if ($err) { Write-Output $err }
            if ($job.ExitCode -ne 0) { throw "$Executable exited $($job.ExitCode)" }
            Write-Output ("{0} peak working set {1:N1} MiB" -f $Executable, ($peak/1MB))
        } finally { $job.Dispose() }
    }
    New-Item -ItemType Directory -Path classes -Force | Out-Null
    $sources = (Get-ChildItem -LiteralPath source -Filter '*.java' -File).FullName
    Invoke-BrandJava 'javac' (@('-J-Xmx120m','-J-XX:ActiveProcessorCount=2','-J-XX:+UseSerialGC',
        "-J-Djava.io.tmpdir=$PSScriptRoot",'-encoding','UTF-8','-d','classes') + $sources)
    Invoke-BrandJava 'java' ($vm + 'StudioIcon')
    if ($ReferenceRes) {
        Invoke-BrandJava 'java' ($vm + @('Audit',$ReferenceRes))
        Invoke-BrandJava 'java' ($vm + @('Distance',$ReferenceRes))
    } else {
        Invoke-BrandJava 'java' ($vm + 'Audit')
    }
    Invoke-BrandJava 'java' ($vm + 'Proof')
    $files = @('drawable/icon_3d_layer_0.png','drawable/icon_3d_layer_1.png',
        'drawable/icon_3d_sdf_0.png','drawable/icon_3d_sdf_1.png','mipmap-xxxhdpi/ic_spatial_launcher.png')
    $manifest = foreach ($name in $files) {
        $dest = Join-Path 'res' $name
        New-Item -ItemType Directory -Path (Split-Path -Parent $dest) -Force | Out-Null
        Copy-Item -LiteralPath "candidates/$Choice/res/$name" -Destination $dest -Force
        $digest = (Get-FileHash -Algorithm SHA256 -LiteralPath $dest).Hash.ToLowerInvariant()
        "$digest  res/$name"
    }
    Copy-Item -LiteralPath "candidates/$Choice/proof.png" -Destination 'selected.png' -Force
    $manifest | Set-Content -LiteralPath 'SHA256SUMS' -Encoding ascii
    Write-Output "Ready: $Choice -> brand/res"
} finally {
    Pop-Location
}
