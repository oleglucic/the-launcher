# Undo every reversible debloat change listed in a debloat log (default: the VOX TV's).
# Usage: .\scripts\restore.ps1 [-Device 192.168.0.32:5555] [-Batch 1] [-Log device\digitech-debloat-log.md]
param(
    [string]$Device = "192.168.0.32:5555",
    [string]$Batch = "",
    [string]$Log = ""
)

$log = if ($Log) { $Log } else { Join-Path $PSScriptRoot "..\device\debloat-log.md" }
$rows = Get-Content $log | Where-Object { $_ -match '^\|\s*\d{4}-\d{2}-\d{2}' }

foreach ($row in $rows) {
    $cols = $row.Trim('|').Split('|') | ForEach-Object { $_.Trim() }
    $rowBatch, $pkg, $method = $cols[1], $cols[2], $cols[3]
    if ($Batch -and $rowBatch -ne $Batch) { continue }

    switch ($method) {
        'disable-user'   { Write-Host "enable          $pkg"; adb -s $Device shell pm enable $pkg }
        'uninstall-user' {
            Write-Host "install-existing $pkg"
            adb -s $Device shell cmd package install-existing $pkg
            adb -s $Device shell pm enable $pkg   # in case it was also disabled before
        }
        default          { Write-Host "skip ($method)  $pkg" }
    }
}
Write-Host "Done. Reboot the TV: adb -s $Device reboot"
