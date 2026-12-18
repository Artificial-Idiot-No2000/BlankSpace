[CmdletBinding()]
param(
    [switch]$NewKey,
    [switch]$Offline,
    [switch]$KeyOnly,
    [string]$KeyFolder = (Join-Path $HOME ".android\blankcanvas-studio")
)
# Run as the same Windows account for all upgrades. The passphrase is protected
# by Windows DPAPI. No key or password file is created in the source directory.
$ErrorActionPreference = "Stop"
$root = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$folder = [IO.Path]::GetFullPath($KeyFolder)
if ($folder.StartsWith($root + "\", [StringComparison]::OrdinalIgnoreCase) -or $folder -eq $root) {
    throw "Use a private folder outside the project."
}
$store = Join-Path $folder "studio.p12"
$secret = Join-Path $folder "password.dpapi"
$tool = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\keytool.exe" } else { (Get-Command keytool.exe).Source }
if (!(Test-Path -LiteralPath $tool)) { throw "JDK 17 is required." }
$prevFile = $env:STUDIO_SIGNING_FILE
$prevPassword = $env:STUDIO_SIGNING_PASSWORD
Push-Location -LiteralPath $root
try {
    if ($NewKey) {
        if ((Test-Path -LiteralPath $store) -or (Test-Path -LiteralPath $secret)) {
            throw "Signing material exists. Omit -NewKey to keep your upgrade channel."
        }
        if (!(Test-Path -LiteralPath $folder)) {
            $null = New-Item -ItemType Directory -Path $folder
            $acl = Get-Acl -LiteralPath $folder
            $acl.SetAccessRuleProtection($true, $false)
            $identity = [Security.Principal.WindowsIdentity]::GetCurrent().User
            $rule = New-Object Security.AccessControl.FileSystemAccessRule($identity, "FullControl", "ContainerInherit,ObjectInherit", "None", "Allow")
            $acl.AddAccessRule($rule)
            Set-Acl -LiteralPath $folder -AclObject $acl
        }
        $bytes = New-Object byte[] 36
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $env:STUDIO_SIGNING_PASSWORD = [Convert]::ToBase64String($bytes)
        ConvertTo-SecureString $env:STUDIO_SIGNING_PASSWORD -AsPlainText -Force |
            ConvertFrom-SecureString | Set-Content -Encoding Ascii -LiteralPath $secret
        & $tool -genkeypair -storetype PKCS12 -keystore $store -alias studio -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=BlankCanvas Studio" -storepass:env STUDIO_SIGNING_PASSWORD
        if ($LASTEXITCODE -ne 0) { throw "Could not generate the signing key." }
    }
    if (!(Test-Path -LiteralPath $store) -or !(Test-Path -LiteralPath $secret)) {
        throw "Restore your signing material or run with -NewKey for a first installation."
    }
    $protected = Get-Content -LiteralPath $secret | ConvertTo-SecureString
    $env:STUDIO_SIGNING_FILE = $store
    $env:STUDIO_SIGNING_PASSWORD = [Net.NetworkCredential]::new("", $protected).Password
    & $tool -list -storetype PKCS12 -keystore $store -alias studio -storepass:env STUDIO_SIGNING_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw "Could not reopen signing material." }
    if ($KeyOnly) { return }
    $flags = @("--max-workers=1", "--no-daemon", "--no-configuration-cache", "-PstudioDistribution")
    if ($Offline) { $flags += "--offline" }
    & .\gradlew.bat @flags :app:assembleContour
    if ($LASTEXITCODE -ne 0) { throw "Build failed." }
    $src = Join-Path $root "app\build\outputs\apk\contour\app-contour.apk"
    $target = Join-Path $root "app\build\distribution"
    $null = New-Item -ItemType Directory -Force -Path $target
    $out = Join-Path $target "BlankCanvas-Studio.apk"
    Copy-Item -LiteralPath $src -Destination $out
    Get-FileHash -Algorithm SHA256 -LiteralPath $out
} finally {
    $env:STUDIO_SIGNING_FILE = $prevFile
    $env:STUDIO_SIGNING_PASSWORD = $prevPassword
    Pop-Location
}
