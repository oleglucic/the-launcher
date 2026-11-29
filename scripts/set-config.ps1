# Sends your personal settings to The Launcher on the TV. They are stored only on the TV
# (app-private storage), never in the repo or the APK. Leave an answer empty to keep the
# current value. Usage:  .\scripts\set-config.ps1 [-Device 192.168.0.32:5555]
param([string]$Device = "192.168.0.32:5555")

$fields = [ordered]@{
    catalog_url     = "Stremio addon manifest URL (…/manifest.json)"
    catalog_names   = "Catalogs to mix in the hero, separated by | (e.g. Top picks for you|Trending)"
    tmdb_key        = "TMDB API key (v3)"
    simkl_client_id = "Simkl Client ID (optional)"
}

$extras = @()
foreach ($key in $fields.Keys) {
    $value = Read-Host -Prompt $fields[$key]
    if ($value) {
        # Single-quote for the TV's shell; escape any single quotes in the value.
        $escaped = $value.Trim().Replace("'", "'\''")
        $extras += "--es $key '$escaped'"
    }
}
if (-not $extras) { Write-Host "Nothing to send."; exit 0 }

$cmd = "am broadcast -a app.thelauncher.tv.CONFIG -n app.thelauncher.tv/app.thelauncher.config.ConfigReceiver " + ($extras -join " ")
$out = adb -s $Device shell $cmd
if ($out -match 'data="([^"]*)"') { Write-Host "TV says: $($Matches[1])" -ForegroundColor Green } else { Write-Host $out }
Write-Host "Go back to Home on the TV; the hero loads in the background."
