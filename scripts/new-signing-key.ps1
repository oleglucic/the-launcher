# Creates The Launcher's release signing key ONCE and stores it in the repo's GitHub secrets.
# Run it yourself, so the password is only ever shown to you:  .\scripts\new-signing-key.ps1
#
# BACK UP the keystore file and password offline (USB stick / password manager).
# If the key is lost, the TV can never install an update without uninstalling the launcher first.
param(
    [string]$Repo = "oleglucic/the-launcher",
    # Not under Documents: Windows "Controlled folder access" blocks keytool (java.exe) from writing there.
    [string]$OutDir = (Join-Path $env:USERPROFILE "the-launcher-signing")
)
$ErrorActionPreference = "Stop"

$keystore = Join-Path $OutDir "the-launcher-release.p12"
if (Test-Path $keystore) { throw "Key already exists at $keystore. Not overwriting it." }
New-Item -ItemType Directory -Force $OutDir | Out-Null

# 32-char random password (letters + digits, safe for keytool and shells)
$chars = [char[]]'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789'
$bytes = [byte[]]::new(32); [Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
$password = -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })
$alias = "the-launcher"

keytool -genkeypair -v -storetype PKCS12 -keystore $keystore -alias $alias `
    -keyalg RSA -keysize 4096 -validity 36500 `
    -storepass $password -keypass $password `
    -dname "CN=The Launcher, O=oleglucic"
if ($LASTEXITCODE -ne 0) { throw "keytool failed" }

# --body (not a pipe) so no trailing newline ends up in the secret
gh secret set SIGNING_KEYSTORE_BASE64 --repo $Repo --body ([Convert]::ToBase64String([IO.File]::ReadAllBytes($keystore)))
gh secret set SIGNING_STORE_PASSWORD  --repo $Repo --body $password
gh secret set SIGNING_KEY_PASSWORD    --repo $Repo --body $password
gh secret set SIGNING_KEY_ALIAS       --repo $Repo --body $alias

Set-Content -Path (Join-Path $OutDir "README.txt") -Value @"
The Launcher release signing key
Keystore: $keystore
Alias:    $alias
Password: $password
Created:  $(Get-Date -Format yyyy-MM-dd)
Back this folder up offline. Without it, updates to the TV are impossible.
"@

Write-Host ""
Write-Host "Done. Secrets set on $Repo." -ForegroundColor Green
Write-Host "Key + password saved in: $OutDir"
Write-Host "Copy that folder somewhere offline NOW (USB stick or password manager)." -ForegroundColor Yellow
