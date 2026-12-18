<#
.SYNOPSIS
    BlankCanvas PICO Emulator Closed-Loop Automation CLI (Zero-Dependency Windows PowerShell 5.1).
    Speaks PICO AEMU Test Server TCP binary-framed JSON protocol (127.0.0.1:20178)
    plus ADB deploy, screenshot capture, and logcat verification.
.EXAMPLE
    .\scripts\pico_autotest.ps1 status
    .\scripts\pico_autotest.ps1 deploy
    .\scripts\pico_autotest.ps1 mode -Mode controller_right
    .\scripts\pico_autotest.ps1 tap -X 0.5 -Y 0.5
    .\scripts\pico_autotest.ps1 drag -Points "0.42,0.52","0.58,0.52" -DurationMs 500
    .\scripts\pico_autotest.ps1 screenshot -Output scratch\verify.png
#>
param(
    [Parameter(Position = 0, Mandatory = $true)]
    [ValidateSet("status", "mode", "scene", "tap", "drag", "screenshot", "deploy")]
    [string]$Action,

    [string]$HostAddr = "127.0.0.1",
    [int]$Port = 20178,
    [string]$Mode = "controller_right",
    [string]$Scene = "bedroom_day",
    [string]$Source = "controller",
    [string]$Hand = "right",
    [double]$X = 0.5,
    [double]$Y = 0.5,
    [int]$HoldMs = 80,
    [string[]]$Points = @(),
    [int]$DurationMs = 500,
    [string]$Output = "emulator_verify.png",
    [string]$Apk = "app\build\outputs\apk\debug\app-debug.apk"
)

$ErrorActionPreference = "Stop"
$SdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "$env:LOCALAPPDATA\Android\Sdk" }
$AdbExe = Join-Path $SdkRoot 'platform-tools\adb.exe' 
if (-not (Test-Path $AdbExe)) { $AdbExe = "adb" }
$AppPkg = "com.blankcanvas.spatial"
$LaunchActivity = "$AppPkg/.platform.LaunchActivity"

function Read-ExactBytes {
    param([System.IO.Stream]$Stream, [int]$Count)
    $buf = New-Object byte[] $Count
    $offset = 0
    while ($offset -lt $Count) {
        $n = $Stream.Read($buf, $offset, $Count - $offset)
        if ($n -le 0) {
            throw "TCP connection closed after reading $offset/$Count bytes"
        }
        $offset += $n
    }
    return $buf
}

function Write-UInt32BE {
    param([uint32]$Val)
    $b = [BitConverter]::GetBytes($Val)
    if ([BitConverter]::IsLittleEndian) { [Array]::Reverse($b) }
    return $b
}

function Read-UInt32BE {
    param([byte[]]$Bytes)
    $copy = [byte[]]$Bytes.Clone()
    if ([BitConverter]::IsLittleEndian) { [Array]::Reverse($copy) }
    return [BitConverter]::ToUInt32($copy, 0)
}

function Invoke-AemuRequest {
    param([hashtable]$Payload, [int]$TimeoutMs = 5000)

    if (-not $Payload.ContainsKey("version")) { $Payload["version"] = 1 }
    if (-not $Payload.ContainsKey("requestId")) {
        $Payload["requestId"] = "bc-" + ([guid]::NewGuid().ToString("N").Substring(0, 8))
    }

    $json = $Payload | ConvertTo-Json -Depth 10 -Compress
    $bodyBytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    $cmdBytes = Write-UInt32BE 2
    $lenBytes = Write-UInt32BE ([uint32]$bodyBytes.Length)

    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $client.BeginConnect($HostAddr, $Port, $null, $null)
        if (-not $iar.AsyncWaitHandle.WaitOne($TimeoutMs, $false)) {
            throw "Timed out connecting to AEMU Test Server at ${HostAddr}:${Port}"
        }
        $client.EndConnect($iar)
        $client.ReceiveTimeout = $TimeoutMs
        $client.SendTimeout = $TimeoutMs

        $stream = $client.GetStream()
        $stream.Write($cmdBytes, 0, 4)
        $stream.Write($lenBytes, 0, 4)
        $stream.Write($bodyBytes, 0, $bodyBytes.Length)
        $stream.Flush()

        $respLenBytes = Read-ExactBytes -Stream $stream -Count 4
        $respLen = [int](Read-UInt32BE $respLenBytes)
        if ($respLen -gt 4194304) { throw "Response too large: $respLen bytes" }
        $respBytes = Read-ExactBytes -Stream $stream -Count $respLen
        $respJson = [System.Text.Encoding]::UTF8.GetString($respBytes)
        return ($respJson | ConvertFrom-Json)
    } finally {
        $client.Close()
    }
}

function Wait-InputAction {
    param([long]$ActionId, [int]$MaxWaitSec = 15)
    $deadline = (Get-Date).AddSeconds($MaxWaitSec)
    while ((Get-Date) -lt $deadline) {
        $resp = Invoke-AemuRequest @{ op = "get_input_action"; actionId = $ActionId }
        $st = $resp.data.state
        if ($st -eq "completed" -or $st -eq "failed") {
            return $resp
        }
        Start-Sleep -Milliseconds 80
    }
    throw "Timed out waiting for input action $ActionId"
}

switch ($Action) {
    "status" {
        $adbLines = @(& $AdbExe devices | Select-Object -Skip 1 | Where-Object { $_.Trim() -ne "" })
        $out = [ordered]@{ adbDevices = $adbLines }
        try {
            $resp = Invoke-AemuRequest @{ op = "get_state" }
            $out["aemuConnected"] = $true
            $out["uiControlEnabled"] = $resp.data.uiControlEnabled
            $out["window"] = $resp.data.state.window
            $out["scene"] = $resp.data.scene
            $out["interaction"] = $resp.data.interaction
        } catch {
            $out["aemuConnected"] = $false
            $out["aemuError"] = $_.Exception.Message
        }
        $out | ConvertTo-Json -Depth 8
    }

    "mode" {
        $resp = Invoke-AemuRequest @{ op = "set_interaction_mode"; mode = $Mode }
        $resp | ConvertTo-Json -Depth 8
    }

    "scene" {
        $resp = Invoke-AemuRequest @{ op = "set_scene"; scene = $Scene }
        $resp | ConvertTo-Json -Depth 8
    }

    "tap" {
        $resp = Invoke-AemuRequest @{
            op              = "inject_guest_tap"
            source          = $Source
            hand            = $Hand
            coordinateSpace = "normalized"
            x               = $X
            y               = $Y
            holdMs          = $HoldMs
        }
        if ($resp.ok -and $resp.data.actionId) {
            $resp = Wait-InputAction -ActionId ([long]$resp.data.actionId)
        }
        $resp | ConvertTo-Json -Depth 8
    }

    "drag" {
        if ($Points.Count -lt 2) { throw "drag requires at least 2 points, e.g. -Points '0.4,0.5','0.6,0.5'" }
        $path = @()
        $totalMs = [Math]::Max(120, $DurationMs)
        for ($i = 0; $i -lt $Points.Count; $i++) {
            $parts = $Points[$i].Split(",")
            $atMs = [int][Math]::Round($totalMs * $i / ($Points.Count - 1))
            $path += @{
                x    = [double]$parts[0]
                y    = [double]$parts[1]
                atMs = $atMs
            }
        }
        $resp = Invoke-AemuRequest @{
            op               = "inject_guest_drag"
            source           = $Source
            hand             = $Hand
            coordinateSpace  = "normalized"
            holdBeforeMoveMs = 80
            holdAfterMoveMs  = 80
            path             = $path
        }
        if ($resp.ok -and $resp.data.actionId) {
            $resp = Wait-InputAction -ActionId ([long]$resp.data.actionId)
        }
        $resp | ConvertTo-Json -Depth 8
    }

    "screenshot" {
        $fullOut = [System.IO.Path]::GetFullPath($Output)
        $dir = [System.IO.Path]::GetDirectoryName($fullOut)
        if ($dir -and -not (Test-Path $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }

        # Primary: direct binary PNG via adb screencap inside guest -> pull
        & $AdbExe -s emulator-5554 shell screencap -p /sdcard/bc_verify.png | Out-Null
        & $AdbExe -s emulator-5554 pull /sdcard/bc_verify.png $fullOut | Out-Null
        if ((Test-Path $fullOut) -and (Get-Item $fullOut).Length -gt 1024) {
            [ordered]@{ ok = $true; method = "adb_screencap"; path = $fullOut; bytes = (Get-Item $fullOut).Length } | ConvertTo-Json
        } else {
            # Fallback: AEMU Host Screenshot button
            $resp = Invoke-AemuRequest @{ op = "invoke_cmd"; cmd = "TOOL_SCREENSHOT" }
            [ordered]@{ ok = [bool]$resp.ok; method = "aemu_tool_screenshot"; response = $resp } | ConvertTo-Json -Depth 6
        }
    }

    "deploy" {
        & $AdbExe -s emulator-5554 install -r $Apk
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
        & $AdbExe -s emulator-5554 shell pm grant $AppPkg com.picovr.permission.SPATIAL_DATA | Out-Null
        & $AdbExe -s emulator-5554 logcat -c | Out-Null
        & $AdbExe -s emulator-5554 shell am force-stop $AppPkg | Out-Null
        & $AdbExe -s emulator-5554 shell am start -n $LaunchActivity | Out-Null
        Start-Sleep -Seconds 3
        $pidVal = (& $AdbExe -s emulator-5554 shell pidof $AppPkg).Trim()
        [ordered]@{ ok = ($pidVal -ne ""); pid = $pidVal } | ConvertTo-Json
    }
}
