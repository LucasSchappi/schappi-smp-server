# Adds a friend (Java or Bedrock) to the whitelist. Double-click "ADD TO WHITELIST.bat" to run this.
# Bedrock players can't be added with the normal whitelist command, so this reads
# their ID from the server log after they try to join once.

$ErrorActionPreference = 'Stop'
$Root     = Split-Path -Parent $PSScriptRoot
$PaperDir = Join-Path $Root 'server\paper'

function Say([string]$Text, [string]$Color = 'Gray') { Write-Host $Text -ForegroundColor $Color }
function Quit([string]$Why) {
    if ($Why) { Say ''; Say $Why 'Red' }
    Say ''
    Read-Host 'Press Enter to close this window' | Out-Null
    exit
}

Say ''
Say '  ADD A FRIEND TO THE WHITELIST' 'Red'
Say ''
Say '  1. The server has to be running.'
Say '  2. Your friend tries to join once. They will get "You are not white-listed". That is fine.'
Say '  3. Then type their name here.'
Say ''

try {
    $name = (Read-Host 'Their name (Bedrock names start with a dot, like .Steve)').Trim()
    if (-not $name) { Quit 'No name typed.' }

    $log = Join-Path $PaperDir 'logs\latest.log'
    $uuid = $null
    $exact = $null
    if (Test-Path $log) {
        foreach ($line in (Get-Content $log)) {
            if ($line -match 'UUID of player (\S+) is ([0-9a-fA-F-]{36})') {
                $n = $Matches[1]
                if ($n -ieq $name -or $n -ieq ".$name" -or ".$n" -ieq $name) { $exact = $n; $uuid = $Matches[2] }
            }
        }
    }
    if (-not $uuid) {
        Quit "Couldn't find $name in the server log. Make sure the server is running, have them try to join once, then run this again."
    }

    $wlPath = Join-Path $PaperDir 'whitelist.json'
    $list = @()
    if (Test-Path $wlPath) {
        $raw = [IO.File]::ReadAllText($wlPath)
        if ($raw.Trim()) { foreach ($e in (ConvertFrom-Json $raw)) { if ($e) { $list += $e } } }
    }
    if ($list | Where-Object { $_.uuid -eq $uuid }) {
        Say "$exact is already on the whitelist." 'Green'
    } else {
        $list += [pscustomobject]@{ uuid = $uuid; name = $exact }
        [IO.File]::WriteAllText($wlPath, (ConvertTo-Json -InputObject @($list) -Depth 3))
        Say "Added $exact." 'Green'
    }
    Say ''
    Say 'Last step: in the PAPER window type   whitelist reload   and press Enter.' 'Yellow'
    Say 'Then they can join.' 'Yellow'
    Quit ''
}
catch {
    Quit ('Something went wrong: ' + $_.Exception.Message)
}
