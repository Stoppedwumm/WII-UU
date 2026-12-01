# WII-UU installer for Windows.
#   powershell -ExecutionPolicy Bypass -File install.ps1 [-Roms D:\Games\roms] [-Port 8080] [-VirtualDisplay] [-Uninstall] [-Optimize] [-Yes]
#   -VirtualDisplay: also install a virtual display (split DS/3DS screens: top on the TV, touch screen on the phone)
# or just double-click install.bat
param(
    [string]$Roms = (Join-Path $env:USERPROFILE "WiiUU\roms"),
    [int]$Port = 8080,
    [switch]$Uninstall,
    [switch]$Optimize,
    [switch]$Bootstrap,
    [switch]$SkipMaintenance,
    [switch]$VirtualDisplay,
    [switch]$Yes
)
$ErrorActionPreference = "Stop"
if ($Uninstall -and $Optimize) { throw "Choose either -Uninstall or -Optimize." }
$Here = Split-Path -Parent $MyInvocation.MyCommand.Path
$Prefix = Join-Path $env:LOCALAPPDATA "WII-UU"
$ConfDir = if ($env:WIIUU_HOME) { $env:WIIUU_HOME } else { Join-Path $env:USERPROFILE ".wiiuu" }
$StorageLink = Join-Path $env:USERPROFILE ".wiiuu-location"
if (-not $env:WIIUU_HOME -and (Test-Path -LiteralPath $StorageLink -PathType Leaf)) {
    $ConfDir = [IO.File]::ReadAllText($StorageLink).TrimEnd("`r", "`n")
    if (-not [IO.Path]::IsPathRooted($ConfDir) -or -not (Test-Path -LiteralPath $ConfDir -PathType Container)) {
        throw "WII-UU storage is unavailable: $ConfDir"
    }
}
if (-not $PSBoundParameters.ContainsKey("Roms") -and
    (Test-Path -LiteralPath (Join-Path $ConfDir "migrated-roms") -PathType Container)) {
    $Roms = Join-Path $ConfDir "migrated-roms"
}
$StartMenu = Join-Path ([Environment]::GetFolderPath("Programs")) "WII-UU.lnk"
$DesktopLnk = Join-Path ([Environment]::GetFolderPath("Desktop")) "WII-UU.lnk"
$ChoccyStartMenu = Join-Path ([Environment]::GetFolderPath("Programs")) "Choccy Milk.lnk"
$ChoccyDesktopLnk = Join-Path ([Environment]::GetFolderPath("Desktop")) "Choccy Milk.lnk"
$CrossMatchaStartMenu = Join-Path ([Environment]::GetFolderPath("Programs")) "CrossMatcha.lnk"
$CrossMatchaDesktopLnk = Join-Path ([Environment]::GetFolderPath("Desktop")) "CrossMatcha.lnk"
$Systems = "nes snes gb n64 gba gc nds wii 3ds wiiu switch sms genesis saturn dc ps1 ps2 psp ps3 ps4".Split(" ")

function Say($m) { Write-Host "==> $m" -ForegroundColor Cyan }
function Ok($m) { Write-Host "  + $m" -ForegroundColor Green }
function Warn($m) { Write-Host "  ! $m" -ForegroundColor Yellow }
function Ask($q) { if ($Yes) { return $true }; return (Read-Host "$q [y/N]") -match '^[Yy]' }

function Get-CleanupJar {
    @((Join-Path $Here "WII-UU-Cleanup.jar"), (Join-Path $Here "build\WII-UU-Cleanup.jar"),
        (Join-Path $Prefix "WII-UU-Cleanup.jar")) |
        Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
}

function Optimize-Space {
    $cleaner = Get-CleanupJar
    if (-not $cleaner -and $Bootstrap) {
        # The web bootstrap directory is removed by get.ps1 after this process exits.
        $cleaner = Join-Path $Here 'WII-UU-Cleanup.jar'
        $url = if ($env:WIIUU_CLEANUP_URL) { $env:WIIUU_CLEANUP_URL } else { 'https://wiiuu.stoppedwumm.net/download/WII-UU-Cleanup.jar' }
        Say 'Downloading the small standalone cleanup tool'
        if (Test-Path -LiteralPath $url -PathType Leaf) {
            Copy-Item -LiteralPath $url -Destination $cleaner
        } else {
            [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
            Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $cleaner
        }
    }
    if (-not $cleaner) { throw 'WII-UU-Cleanup.jar is missing. Use the web installer or complete release package.' }
    if (-not (Get-Command java -ErrorAction SilentlyContinue)) { throw 'Java 17 or newer is required to run the cleanup tool.' }
    & java -jar $cleaner
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    if (-not (Ask 'Close WII-UU and any other installers first. Remove eligible staging files?')) { exit 0 }
    & java -jar $cleaner --apply
    exit $LASTEXITCODE
}

if ($Optimize) { Optimize-Space }

if (-not $Uninstall -and -not $Yes -and -not $SkipMaintenance -and -not [Console]::IsInputRedirected -and
    (Test-Path -LiteralPath (Join-Path $Prefix "wiiuu.jar") -PathType Leaf)) {
    Say "WII-UU is already installed"
    Write-Host "1) Uninstall WII-UU"
    Write-Host "2) Repair WII-UU using this installer"
    Write-Host "3) Update WII-UU"
    Write-Host "4) Optimize device space"
    Write-Host "0) Cancel"
    switch (Read-Host "Choose an action [0-4]") {
        "1" {
            if (-not (Ask "Uninstall WII-UU? Your ROMs and settings are kept.")) { exit 0 }
            $Uninstall = $true
        }
        "2" { Say "Reinstalling WII-UU from this installer" }
        "3" {
            Say "Close WII-UU before updating."
            if (-not (Ask "Check for and install a newer release?")) { exit 0 }
            & java -jar (Join-Path $Prefix "wiiuu.jar") --upgrade
            exit $LASTEXITCODE
        }
        "4" {
            Optimize-Space
        }
        "0" { exit 0 }
        "" { exit 0 }
        default { throw "Choose an option from 0 to 4." }
    }
}

if ($Uninstall) {
    Say "Removing WII-UU"
    Remove-Item -Recurse -Force -ErrorAction SilentlyContinue $Prefix, $StartMenu, $DesktopLnk, $ChoccyStartMenu, $ChoccyDesktopLnk, $CrossMatchaStartMenu, $CrossMatchaDesktopLnk
    Ok "Removed. Your ROMs ($Roms) and settings ($ConfDir) were kept."
    exit 0
}

# Only installation or repair needs the complete release package.
if ($Bootstrap) { exit 42 }

$WorkDir = Join-Path $ConfDir "tmp"
New-Item -ItemType Directory -Force -Path $WorkDir | Out-Null
$env:TEMP = $WorkDir
$env:TMP = $WorkDir

Write-Host "`n  WII-UU installer`n" -ForegroundColor Cyan

# ---------------------------------------------------------------- Java
function Get-JavaMajor {
    $java = Get-Command java -ErrorAction SilentlyContinue
    if (-not $java) { return 0 }
    $prev = $ErrorActionPreference; $ErrorActionPreference = "Continue"   # java -version writes to stderr
    $out = (& java -version 2>&1 | Out-String)
    $ErrorActionPreference = $prev
    if ($out -match 'version "(\d+)(\.(\d+))?') {
        if ($Matches[1] -eq "1") { return [int]$Matches[3] } else { return [int]$Matches[1] }
    }
    return 0
}

Say "Checking Java"
$jv = Get-JavaMajor
if ($jv -lt 17) {
    Warn "Java 17 or newer is required (found: $jv)."
    if ((Get-Command winget -ErrorAction SilentlyContinue) -and (Ask "Install Eclipse Temurin 21 with winget now?")) {
        winget install --id EclipseAdoptium.Temurin.21.JRE -e --accept-source-agreements --accept-package-agreements
        $env:Path = [Environment]::GetEnvironmentVariable("Path", "Machine") + ";" + [Environment]::GetEnvironmentVariable("Path", "User")
        $jv = Get-JavaMajor
    }
    if ($jv -lt 17) { throw "Please install Java 17+ from https://adoptium.net and run this installer again." }
}
Ok "Java $jv"
$javaw = (Get-Command javaw -ErrorAction SilentlyContinue).Source
if (-not $javaw) { $javaw = (Get-Command java).Source }

# ---------------------------------------------------------------- files
Say "Installing to $Prefix"
$jar = @((Join-Path $Here "wiiuu.jar"), (Join-Path $Here "build\wiiuu.jar")) | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $jar) { throw "wiiuu.jar not found next to install.ps1 (use the release zip, or build with build.sh first)." }
New-Item -ItemType Directory -Force -Path $Prefix | Out-Null
Copy-Item -Force $jar (Join-Path $Prefix "wiiuu.jar")
$choccyJar = @((Join-Path $Here "ChoccyMilk.jar"), (Join-Path $Here "build\ChoccyMilk.jar")) |
    Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
if (-not $choccyJar) { throw "ChoccyMilk.jar not found next to install.ps1 (use the complete release zip, or build with build.sh first)." }
Copy-Item -LiteralPath $choccyJar -Destination (Join-Path $Prefix "ChoccyMilk.jar") -Force
$crossMatchaJar = @((Join-Path $Here "CrossMatcha.jar"), (Join-Path $Here "build\\CrossMatcha.jar")) |
    Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
if ($crossMatchaJar) { Copy-Item -LiteralPath $crossMatchaJar -Destination (Join-Path $Prefix "CrossMatcha.jar") -Force }

$cleaner = Get-CleanupJar
$installedCleaner = Join-Path $Prefix "WII-UU-Cleanup.jar"
if ($cleaner -and $cleaner -ne $installedCleaner) {
    Copy-Item -LiteralPath $cleaner -Destination $installedCleaner -Force
}
$ErrorActionPreference = "Continue"
& java -jar (Join-Path $Prefix "wiiuu.jar") --write-icon (Join-Path $Prefix "wiiuu.png") 2>&1 | Out-Null
& java -jar (Join-Path $Prefix "wiiuu.jar") --write-icon (Join-Path $Prefix "wiiuu.ico") 2>&1 | Out-Null
$ErrorActionPreference = "Stop"
Set-Content -Encoding ASCII -Path (Join-Path $Prefix "wiiuu.cmd") -Value "@echo off`r`nstart `"`" `"$javaw`" -Xmx384m -jar `"$Prefix\wiiuu.jar`" %*"
Ok "Launcher: $Prefix\wiiuu.cmd"
Set-Content -Encoding ASCII -Path (Join-Path $Prefix "ChoccyMilk.cmd") -Value "@echo off`r`nstart `"`" `"$javaw`" -jar `"$Prefix\ChoccyMilk.jar`" %*"
Ok "Choccy Milk launcher: $Prefix\ChoccyMilk.cmd"

Say "Creating ROM folders in $Roms"
foreach ($s in $Systems) { New-Item -ItemType Directory -Force -Path (Join-Path $Roms $s) | Out-Null }
Ok "Drop games into $Roms\<system> (nes, snes, n64, gc, wii, wiiu, switch, ps1 ... ps4)"

# settings: only add keys that are not set yet (Properties format needs \\ in paths)
New-Item -ItemType Directory -Force -Path $ConfDir | Out-Null
$conf = Join-Path $ConfDir "config.properties"
if (-not (Test-Path $conf)) { New-Item -ItemType File -Path $conf | Out-Null }
$lines = @(Get-Content $conf)
function Set-Conf($key, $value) {
    if (-not ($script:lines | Where-Object { $_ -like "$key=*" })) {
        $script:lines += "$key=" + $value.Replace("\", "\\")
    }
}
Set-Conf "roms.base" $Roms
Set-Conf "server.port" "$Port"
Set-Content -Path $conf -Value $lines -Encoding ASCII
Ok "Settings: $conf"

# ---------------------------------------------------------------- Choccy Milk icon
# The standalone app writes a PNG. Wrap it as a PNG-compressed Windows ICO for its shortcut.
# This works on Windows Vista and newer without ImageMagick or other dependencies.
$choccyPng = Join-Path $Prefix "ChoccyMilk.png"
$choccyIco = Join-Path $Prefix "ChoccyMilk.ico"
$ErrorActionPreference = "Continue"
& java -jar (Join-Path $Prefix "ChoccyMilk.jar") --write-icon $choccyPng 2>&1 | Out-Null
$ErrorActionPreference = "Stop"
if (Test-Path -LiteralPath $choccyPng -PathType Leaf) {
    $pngBytes = [IO.File]::ReadAllBytes($choccyPng)
    $stream = New-Object IO.MemoryStream
    $writer = New-Object IO.BinaryWriter($stream)
    try {
        $writer.Write([uint16]0)             # reserved
        $writer.Write([uint16]1)             # icon
        $writer.Write([uint16]1)             # one image
        $writer.Write([byte]0)               # width 256
        $writer.Write([byte]0)               # height 256
        $writer.Write([byte]0)               # palette
        $writer.Write([byte]0)               # reserved
        $writer.Write([uint16]1)             # planes
        $writer.Write([uint16]32)            # bits per pixel
        $writer.Write([uint32]$pngBytes.Length)
        $writer.Write([uint32]22)            # offset to the PNG bytes
        $writer.Write($pngBytes)
        $writer.Flush()
        [IO.File]::WriteAllBytes($choccyIco, $stream.ToArray())
    } finally {
        $writer.Dispose()
        $stream.Dispose()
    }
}

# CrossMatcha generates its own icon using the same Swing UI palette.
if ($crossMatchaJar) {
    $cmPng = Join-Path $Prefix "CrossMatcha.png"
    $cmIco = Join-Path $Prefix "CrossMatcha.ico"
    & java -jar (Join-Path $Prefix "CrossMatcha.jar") --write-icon $cmPng 2>&1 | Out-Null
    if (Test-Path -LiteralPath $cmPng -PathType Leaf) {
        $bytes = [IO.File]::ReadAllBytes($cmPng)
        $mem = New-Object IO.MemoryStream
        $writer = New-Object IO.BinaryWriter($mem)
        try {
            $writer.Write([uint16]0); $writer.Write([uint16]1); $writer.Write([uint16]1)
            $writer.Write([byte]0); $writer.Write([byte]0); $writer.Write([byte]0); $writer.Write([byte]0)
            $writer.Write([uint16]1); $writer.Write([uint16]32)
            $writer.Write([uint32]$bytes.Length); $writer.Write([uint32]22)
            $writer.Write($bytes); $writer.Flush()
            [IO.File]::WriteAllBytes($cmIco, $mem.ToArray())
        } finally { $writer.Dispose(); $mem.Dispose() }
    }
}

# ---------------------------------------------------------------- shortcuts
$shell = New-Object -ComObject WScript.Shell
foreach ($lnkPath in @($StartMenu, $DesktopLnk)) {
    $lnk = $shell.CreateShortcut($lnkPath)
    $lnk.TargetPath = $javaw
    $lnk.Arguments = "-Xmx384m -jar `"$Prefix\wiiuu.jar`""
    $lnk.WorkingDirectory = $Prefix
    $lnk.Description = "WII-UU emulator launcher"
    # without it the shortcut, and the taskbar button of a WII-UU started from it, show Java's icon
    if (Test-Path (Join-Path $Prefix "wiiuu.ico")) { $lnk.IconLocation = "$Prefix\wiiuu.ico,0" }
    $lnk.Save()
}
foreach ($lnkPath in @($ChoccyStartMenu, $ChoccyDesktopLnk)) {
    $lnk = $shell.CreateShortcut($lnkPath)
    $lnk.TargetPath = $javaw
    $lnk.Arguments = "-jar `"$Prefix\ChoccyMilk.jar`""
    $lnk.WorkingDirectory = $Prefix
    $lnk.Description = "Choccy Milk standalone emulator"
    if (Test-Path -LiteralPath $choccyIco -PathType Leaf) {
        $lnk.IconLocation = "$choccyIco,0"
    } elseif (Test-Path -LiteralPath (Join-Path $Prefix "wiiuu.ico") -PathType Leaf) {
        $lnk.IconLocation = "$Prefix\wiiuu.ico,0"
    }
    $lnk.Save()
}
if ($crossMatchaJar) {
    foreach ($lnkPath in @($CrossMatchaStartMenu, $CrossMatchaDesktopLnk)) {
        $lnk = $shell.CreateShortcut($lnkPath)
        $lnk.TargetPath = $javaw
        $lnk.Arguments = "-jar `"$Prefix\\CrossMatcha.jar`""
        $lnk.WorkingDirectory = $Prefix
        $lnk.Description = "CrossMatcha native Xbox Cloud player"
        if (Test-Path -LiteralPath $cmIco -PathType Leaf) { $lnk.IconLocation = "$cmIco,0" }
        $lnk.Save()
    }
}
Ok "WII-UU, Choccy Milk and CrossMatcha shortcuts on the Start menu and Desktop"

# ---------------------------------------------------------------- GamePad screen speed
if (-not (Get-Command ffmpeg -ErrorAction SilentlyContinue)) {
    if ((Get-Command winget -ErrorAction SilentlyContinue) -and (Ask "Install ffmpeg for a smooth GamePad screen on your phone?")) {
        winget install --id Gyan.FFmpeg -e --accept-source-agreements --accept-package-agreements
    } else {
        Warn "Install ffmpeg (winget install Gyan.FFmpeg) for a much higher GamePad frame rate."
    }
}

# ---------------------------------------------------------------- virtual display (split DS/3DS screens)
# RetroArch mode puts a DS/3DS game's window on a display the TV doesn't show; Windows needs a driver
# for one. WII-UU switches it on only while such a game runs. Never installed by -Yes alone (updates).
function Test-VirtualDisplay {
    [bool](Get-PnpDevice -Class Display -ErrorAction SilentlyContinue | Where-Object { $_.FriendlyName -match 'Virtual Display Driver|IddSampleDriver' })
}
$wantVdd = $VirtualDisplay
if (-not $wantVdd -and -not $Yes -and -not (Test-VirtualDisplay)) {
    $wantVdd = Ask "Install a virtual display, so DS and 3DS games show the top screen on the TV and the touch screen on the phone? (RetroArch mode; asks for administrator rights once)"
}
if ($wantVdd) {
    if (Test-VirtualDisplay) {
        Ok "Virtual display already installed"
    } else {
        Say "Installing the Virtual Display Driver (github.com/VirtualDrivers/Virtual-Display-Driver, MIT licence, signed)"
        $ErrorActionPreference = "Continue"
        # WII-UU does it (the same as Settings > General > Install virtual display): Windows asks for administrator rights
        & java -jar (Join-Path $Prefix "wiiuu.jar") --install-virtual-display 2>&1 | ForEach-Object { Ok "$_" }
        $ErrorActionPreference = "Stop"
    }
    if (Test-VirtualDisplay) {
        # off until a game needs it, so the desktop stays as it was
        $ErrorActionPreference = "Continue"
        & java -jar (Join-Path $Prefix "wiiuu.jar") --virtual-display-off 2>&1 | Out-Null
        $ErrorActionPreference = "Stop"
        Ok "WII-UU switches the virtual display on only while a DS/3DS game runs in RetroArch mode"
    }
}

# ---------------------------------------------------------------- firewall
Say "Allowing phones to reach the GamePad server (TCP $Port)"
$rule = "WII-UU GamePad ($Port)"
$isAdmin = ([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if ($isAdmin) {
    if (-not (Get-NetFirewallRule -DisplayName $rule -ErrorAction SilentlyContinue)) {
        # 8443: the secure GamePad address, needed for gyro on phones
        New-NetFirewallRule -DisplayName $rule -Direction Inbound -Protocol TCP -LocalPort $Port,8443 -Action Allow -Profile Private | Out-Null
    }
    # 26780: other WII-UUs on the network find this one (Settings > GamePad & players > Other WII-UUs)
    $peers = "WII-UU finding other WII-UUs (UDP 26780)"
    if (-not (Get-NetFirewallRule -DisplayName $peers -ErrorAction SilentlyContinue)) {
        New-NetFirewallRule -DisplayName $peers -Direction Inbound -Protocol UDP -LocalPort 26780 -Action Allow -Profile Private | Out-Null
    }
    # 26781: playing a game for another WII-UU (Settings > Choccy Milk > Share the work)
    $split = "WII-UU sharing the work of a game (TCP 26781)"
    if (-not (Get-NetFirewallRule -DisplayName $split -ErrorAction SilentlyContinue)) {
        New-NetFirewallRule -DisplayName $split -Direction Inbound -Protocol TCP -LocalPort 26781 -Action Allow -Profile Private | Out-Null
    }
    Ok "Firewall rule '$rule' (private networks)"
} else {
    Warn "Not running as administrator: when Windows asks on first start, allow Java on Private networks."
}

Write-Host "`nDone! Search for WII-UU or Choccy Milk in the Windows Start menu, or use their Desktop shortcuts." -ForegroundColor Green
Write-Host "Set your emulators' paths in Settings (F1). On the TV press + / F2 and scan the QR code with your phone.`n"
