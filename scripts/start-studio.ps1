#Requires -Version 5.1
[CmdletBinding()]
param(
    [switch]$CheckOnly,
    [ValidatePattern('^emulator-\d{4,5}$')][string]$Serial = 'emulator-5554',
    [string]$EmulatorDir = $env:PICO_EMULATOR_DIR
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$apk = Join-Path $root 'app\build\outputs\apk\benchmark\app-benchmark.apk'
$packageName = 'com.blankcanvas.spatial'
if (!$EmulatorDir) { $EmulatorDir = 'E:\pico simulator\swan_rls_spaceos_K_pico_emulator_win64_20261130' }
$startFile = Join-Path $EmulatorDir 'start-emulator.bat'
$candidates = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk")
$adb = $candidates | Where-Object { $_ } | ForEach-Object { Join-Path $_ 'platform-tools\adb.exe' } |
    Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
if (!$adb) { $adb = (Get-Command adb.exe -ErrorAction SilentlyContinue).Source }
if (!$adb) { throw '找不到 adb.exe，请设置 ANDROID_HOME 或将 platform-tools 加入 PATH。' }
if (!(Test-Path -LiteralPath $apk -PathType Leaf)) { throw '尚未构建体验包。请先在项目根目录运行 .\gradlew.bat assembleBenchmark。' }
$hash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash
Write-Host "白界  |  $Serial  |  体验包 $($hash.Substring(0,12))"
if ($CheckOnly) {
    Write-Host "Android 工具  $adb"
    if (!(Test-Path -LiteralPath $startFile -PathType Leaf)) { throw '需要用 PICO_EMULATOR_DIR 指定含 start-emulator.bat 的目录。' }
    Write-Host "模拟器入口  $startFile"
    return
}
function Invoke-StudioGuest {
    & $adb -s $Serial @args
}
$devices = & $adb devices
$connected = $devices -match ("^" + [regex]::Escape($Serial) + "\s")
if (!$connected) {
    if (Get-Process -Name 'qemu-system*' -ErrorAction SilentlyContinue) {
        Write-Host '已有模拟器正在运行，等待连接。'
    } else {
        if (!(Test-Path -LiteralPath $startFile -PathType Leaf)) { throw '请设置 PICO_EMULATOR_DIR 指向含 start-emulator.bat 的目录。' }
        Write-Host '正在启动 PICO 模拟器，初次启动可能需要几分钟。'
        Start-Process -FilePath $startFile -WorkingDirectory $EmulatorDir -WindowStyle Hidden -ArgumentList '-memory','4096','-no-boot-anim'
    }
}
# A service can keep the same PID for over a minute before producing its first
# frame. Count only fresh samples from this instance of the PICO compositor.
function Get-StudioRenderSample([string]$ServicePid) {
    if ($ServicePid -notmatch '^\d+$') { return }
    $sample = Invoke-StudioGuest logcat -d "--pid=$ServicePid" -s PxrMetric:I |
        Where-Object { $_ -match "^\S+\s+\S+\s+$ServicePid\s+.+\bFPS=\d+" } | Select-Object -Last 1
    if ($sample -match '\bFPS=[1-9]\d*/') { return $sample }
}
Write-Host '等待 PICO 空间服务就绪…'
$ready = 0
$rendering = $false
$previous = ''
$lastFrame = ''
$end = [DateTime]::UtcNow.AddMinutes(12)
$notice = [DateTime]::UtcNow.AddSeconds(35)
while ([DateTime]::UtcNow -lt $end) {
    $listed = & $adb devices
    $sample = $null
    if ($listed -match ("^" + [regex]::Escape($Serial) + "\s+device\s*$")) {
        if ((Invoke-StudioGuest shell getprop sys.boot_completed) -eq '1') {
            $runtime = Invoke-StudioGuest shell pidof com.pico.spatial.runtime
            if ($runtime -ne $previous) { $ready=0; $lastFrame='' }
            $previous = $runtime
            if ($runtime) { $sample = Get-StudioRenderSample $runtime }
        }
    }
    if ($sample -and $sample -ne $lastFrame) {
        $ready++
        $lastFrame = $sample
        # A few very slow frames during cold boot can precede another runtime restart.
        if ($ready -ge 3 -and ($sample -match '\bFPS=\d{2,}/' -or $ready -ge 10)) { $rendering=$true; break }
    } else {
        $ready = 0
    }
    if ([DateTime]::UtcNow -gt $notice) {
        Write-Host '正在等待模拟器连续出帧，首次启动或内存紧张时可能需要几分钟。'
        $notice = [DateTime]::UtcNow.AddMinutes(1)
    }
    Start-Sleep -Seconds 3
}
if (!$rendering) { throw "未检测到 $Serial 持续出帧。请检查 PICO 桌面是否显示正常、主机可用内存及设备序号。可在桌面恢复后再次双击启动。" }
$installed = (Invoke-StudioGuest shell pm path $packageName | Where-Object { $_ -match '^package:/data/app/[^ ]+/base\.apk$' } | Select-Object -First 1)
$matchesBuild = $false
if ($installed) {
    $remote = $installed.Substring(8).Trim()
    $checksum = Invoke-StudioGuest shell sha256sum $remote
    $matchesBuild = $checksum -and (($checksum -split '\s+')[0] -eq $hash)
}
if (!$matchesBuild) {
    if (Invoke-StudioGuest shell pidof $packageName) {
        throw '旧版白界仍在运行。请先保存作品并退出应用，再启动新版。'
    }
    Write-Host '正在安装本地体验包，保留已有作品和设置…'
    $install = Invoke-StudioGuest install -r $apk
    if ($LASTEXITCODE -ne 0 -or !($install -match '^Success')) { throw "安装失败，保留原有数据。$install" }
    if (!$connected) {
        Write-Host '正在准备首次运行…'
        Invoke-StudioGuest shell cmd package compile -m speed -f $packageName | Out-Host
    }
}
$existing = Invoke-StudioGuest shell pidof $packageName
if ($existing) {
    $front = Invoke-StudioGuest shell dumpsys activity activities | Select-String '(topResumedActivity|mResumedActivity).*com\.blankcanvas\.spatial/'
    if ($front) { Write-Host "白界已在前台，进程 $existing"; return }
}
Write-Host '正在进入白界…'
$result = Invoke-StudioGuest shell am start -n "$packageName/.platform.LaunchActivity"
if ($LASTEXITCODE -ne 0 -or $result -match 'Error|Exception') { throw "应用启动失败 $result" }
# Seeing a PID alone is not sufficient. Under memory pressure a fresh Android VM
# can reclaim the process before the first room frame, even with a valid APK.
$seen = ''
$retriedColdStart = $false
$until = [DateTime]::UtcNow.AddMinutes(2)
while ([DateTime]::UtcNow -lt $until) {
    $active = Invoke-StudioGuest shell pidof $packageName
    if ($active) {
        $seen = $active
        $frame = Invoke-StudioGuest logcat -d "--pid=$active" -s BlankCanvasPerf:I |
            Select-String -Pattern '\bwallFps=[1-9]' | Select-Object -Last 1
        if ($frame -and (Invoke-StudioGuest shell pidof $packageName) -eq $active) {
            Write-Host "白界已启动，进程 $active"
            return
        }
    } elseif ($seen) {
        $exitLog = Invoke-StudioGuest shell dumpsys activity exit-info $packageName | Select-Object -First 10
        # Inspect one exit record. A different process's old memory failure
        # must not cause a relaunch after a normal exit or an application crash.
        $record = ($exitLog -join "`n") -split "(?=timestamp=)" |
            Where-Object { $_ -match "\bpid=$seen\s" } | Select-Object -First 1
        if ($record -match 'process=com\.blankcanvas\.spatial\s+reason=3\s+\(LOW_MEMORY\)') {
            if (!$existing -and !$retriedColdStart) {
                $retriedColdStart = $true
                Write-Host '模拟器刚启动时内存不足，系统回收了应用。等待 25 秒后自动重试一次，保留全部存档。'
                Start-Sleep -Seconds 25
                if (!(Invoke-StudioGuest shell pidof $packageName)) {
                    $result = Invoke-StudioGuest shell am start -n "$packageName/.platform.LaunchActivity"
                    if ($LASTEXITCODE -ne 0 -or $result -match 'Error|Exception') { throw "重试启动失败 $result" }
                }
                $seen = ''
                $until = [DateTime]::UtcNow.AddMinutes(2)
                continue
            }
            throw '模拟器可用内存不足，系统在首帧前回收了白界。请等桌面稳定后再双击启动。'
        }
        throw '白界在显示首帧前退出，请检查 PICO 模拟器状态。'
    }
    Start-Sleep -Seconds 2
}
if ($seen) { throw "进程 $seen 还在运行，尚未确认白界出帧。请查看模拟器画面，无需重复安装。" }
throw '未看到白界进程，请检查模拟器界面。'
