# IDIOCY SMP launcher for Windows. Double-click "START SERVER.bat" to run this.
# It gets Java if needed, asks about the Minecraft EULA once, then opens the
# PAPER window (the world) and the VELOCITY window (the front door).

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Root     = Split-Path -Parent $PSScriptRoot
$PaperDir = Join-Path $Root 'server\paper'
$VeloDir  = Join-Path $Root 'server\velocity'
$Runtime  = Join-Path $Root 'runtime'

function Say([string]$Text, [string]$Color = 'Gray') { Write-Host $Text -ForegroundColor $Color }
function Quit([string]$Why) {
    if ($Why) { Say ''; Say $Why 'Red' }
    Say ''
    Read-Host 'Press Enter to close this window' | Out-Null
    exit
}

function Get-JavaMajor([string]$Exe) {
    $tmp = [IO.Path]::GetTempFileName()
    try {
        Start-Process -FilePath $Exe -ArgumentList '-version' -NoNewWindow -Wait -RedirectStandardError $tmp | Out-Null
        $out = Get-Content $tmp -Raw
        if ($out -match 'version "(\d+)') { return [int]$Matches[1] }
    } catch { }
    finally { Remove-Item $tmp -ErrorAction SilentlyContinue }
    return 0
}

function Write-Bat([string]$Path, [string]$Title, [string]$JavaArgs, [string]$Hint) {
    $lines = @(
        '@echo off',
        "title $Title",
        "echo $Hint",
        'echo.',
        "`"$java`" $JavaArgs",
        'echo.',
        'echo It has stopped. You can close this window.',
        'pause'
    )
    Set-Content -Path $Path -Value $lines -Encoding Default
}

function Wait-ForLog([string]$Log, [datetime]$Since, [string]$Pattern, [int]$Seconds, [string]$FailPattern) {
    for ($i = 0; $i -lt $Seconds; $i++) {
        Start-Sleep -Seconds 1
        if (-not (Test-Path $Log)) { continue }
        if ((Get-Item $Log).LastWriteTime -lt $Since) { continue }
        $text = Get-Content $Log -Raw -ErrorAction SilentlyContinue
        if ($text -match $Pattern) { return $true }
        if ($FailPattern -and $text -match $FailPattern) { return $false }
        if ($i % 15 -eq 14) { Write-Host '.' -NoNewline }
    }
    return $false
}

Clear-Host
Say ''
Say '  ====================================================' 'DarkRed'
Say '     IDIOCY SMP   -   Minecraft 26.4.1   Java + Bedrock' 'Red'
Say '  ====================================================' 'DarkRed'
Say ''

try {
    # --- 0. make sure we're in a real folder, with all the files
    if ($Root -match '\\AppData\\Local\\Temp\\') {
        Quit 'You opened this from inside the ZIP. Right-click the ZIP > Extract All, then run START SERVER.bat from the new folder.'
    }
    if (-not (Test-Path (Join-Path $PaperDir 'paper-26.4.1-74.jar')) -or -not (Test-Path (Join-Path $VeloDir 'velocity.jar'))) {
        Quit 'Some files are missing. Download the ZIP again and extract all of it.'
    }
    $busy = $null
    try { $busy = Get-NetTCPConnection -LocalPort 25565 -State Listen -ErrorAction SilentlyContinue } catch { }
    if ($busy) {
        Quit 'The server is already running (something is using port 25565). Close the old PAPER and VELOCITY windows first.'
    }

    # --- 1. Java 25
    $java = $null
    $found = Get-ChildItem -Path $Runtime -Filter 'java.exe' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($found) { $java = $found.FullName }
    if (-not $java) {
        $cmd = Get-Command java -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($cmd -and (Get-JavaMajor $cmd.Path) -ge 25) { $java = $cmd.Path }
    }
    if (-not $java) {
        Say 'Getting Java 25 (first time only, about 60 MB)...' 'Yellow'
        $arch = 'x64'
        if ($env:PROCESSOR_ARCHITECTURE -eq 'ARM64') { $arch = 'aarch64' }
        $url = "https://api.adoptium.net/v3/binary/latest/25/ga/windows/$arch/jre/hotspot/normal/eclipse?project=jdk"
        $zip = Join-Path $Root 'java-download.zip'
        Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
        Expand-Archive -Path $zip -DestinationPath $Runtime -Force
        Remove-Item $zip -Force
        $found = Get-ChildItem -Path $Runtime -Filter 'java.exe' -Recurse | Select-Object -First 1
        if (-not $found) { Quit 'The Java download did not work. Check your internet and try again.' }
        $java = $found.FullName
        Say 'Java is ready.' 'Green'
        Say ''
    }

    # --- 2. Minecraft EULA (asked once)
    $eula = Join-Path $PaperDir 'eula.txt'
    $agreed = (Test-Path $eula) -and (Select-String -Path $eula -Pattern '^\s*eula\s*=\s*true' -Quiet)
    if (-not $agreed) {
        Say 'Every Minecraft server has to agree to the Minecraft EULA:' 'Yellow'
        Say '    https://aka.ms/MinecraftEULA' 'Cyan'
        $answer = Read-Host 'Type YES to agree'
        if ($answer.Trim().ToUpper() -ne 'YES') { Quit 'OK, not starting. (The server cannot run without agreeing.)' }
        Set-Content -Path $eula -Value @('# Agreed in START SERVER.bat', 'eula=true') -Encoding ASCII
        Say ''
    }

    # --- 3. the password Velocity and Paper share (made on this PC, never uploaded)
    $secretFile = Join-Path $VeloDir 'forwarding.secret'
    if (-not (Test-Path $secretFile)) {
        [IO.File]::WriteAllText($secretFile, [guid]::NewGuid().ToString('N'))
    }
    $secret = (Get-Content $secretFile -Raw).Trim()
    $pg = Join-Path $PaperDir 'config\paper-global.yml'
    $yml = [IO.File]::ReadAllText($pg)
    $fixed = [regex]::Replace($yml, "(?m)^(\s*secret:)[^\r\n]*", "`$1 '$secret'")
    if ($fixed -ne $yml) { [IO.File]::WriteAllText($pg, $fixed) }

    # --- 4. how much memory the world gets
    $mem = 4
    try {
        $ramGB = [math]::Round((Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1GB)
        if ($ramGB -lt 8) { $mem = 2 } elseif ($ramGB -ge 16) { $mem = 6 }
    } catch { }

    Say 'If Windows Firewall asks about Java, click ALLOW (tick both boxes if it shows them).' 'Cyan'
    Say ''

    # --- 5. the world
    $start = Get-Date
    Write-Bat (Join-Path $PaperDir 'run-paper.bat') 'PAPER - the world' "-Xms1G -Xmx$($mem)G -jar paper-26.4.1-74.jar --nogui" 'To shut the server down: type  stop  here and press Enter.'
    Start-Process -FilePath (Join-Path $PaperDir 'run-paper.bat') -WorkingDirectory $PaperDir
    Say 'Starting the world in the PAPER window...' 'Yellow'
    Say '(The very first start downloads Minecraft and makes the world, so it takes a few minutes.)' 'DarkGray'
    $ok = Wait-ForLog (Join-Path $PaperDir 'logs\latest.log') $start 'Done \(' 900 'FAILED TO BIND|Failed to start the minecraft server|Encountered an unexpected exception'
    Say ''
    if (-not $ok) { Quit 'The world did not start. Look at the PAPER window to see what it says.' }
    Say 'World is up.' 'Green'

    # --- 6. the front door (Velocity + Geyser + Floodgate)
    $start = Get-Date
    Write-Bat (Join-Path $VeloDir 'run-velocity.bat') 'VELOCITY - the front door' '-Xms512M -Xmx1G -jar velocity.jar' 'To shut it down: type  end  here and press Enter.'
    Start-Process -FilePath (Join-Path $VeloDir 'run-velocity.bat') -WorkingDirectory $VeloDir
    Say 'Opening the front door in the VELOCITY window...' 'Yellow'
    $ok = Wait-ForLog (Join-Path $VeloDir 'logs\latest.log') $start '(?i)geyser.*Done \(' 180 'Address already in use|Failed to bind'
    Say ''
    if (-not $ok) { Say 'Velocity is taking a while. Check the VELOCITY window; it may still be starting.' 'Yellow' }

    # --- 7. how to join
    $lan = $null
    try {
        $cfg = Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' } | Select-Object -First 1
        $lan = @($cfg.IPv4Address)[0].IPAddress
    } catch { }
    if (-not $lan) { $lan = '(run ipconfig to see it)' }
    $public = '(could not check)'
    try { $public = ([string](Invoke-RestMethod -Uri 'https://api.ipify.org' -TimeoutSec 8)).Trim() } catch { }

    Say ''
    Say '  ====================================================' 'Green'
    Say '                   SERVER IS UP!' 'Green'
    Say '  ====================================================' 'Green'
    Say ''
    Say '  On this PC (Java):   localhost' 'White'
    Say "  Same Wi-Fi:          $lan" 'White'
    Say "                       (Bedrock: same address, port 19132)" 'Gray'
    Say "  Anywhere else:       $public" 'White'
    Say "                       (Bedrock: same address, port 19132)" 'Gray'
    Say ''
    Say '  "Anywhere else" only works once your router forwards these ports' 'DarkGray'
    Say "  to this PC ($lan):   25565 TCP (Java)   and   19132 TCP+UDP (Bedrock)" 'DarkGray'
    Say ''
    Say '  To stop: type  stop  in the PAPER window, then  end  in the VELOCITY window.' 'Yellow'
    Say '  You can close this window. The server keeps running.' 'Yellow'
    Quit ''
}
catch {
    Quit ('Something went wrong: ' + $_.Exception.Message)
}
