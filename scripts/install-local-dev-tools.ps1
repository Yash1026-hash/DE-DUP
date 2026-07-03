$ErrorActionPreference = "Stop"

$ProjectRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$ToolsRoot = Join-Path $ProjectRoot ".tools"
$DownloadsRoot = Join-Path $ToolsRoot "downloads"
$GitRoot = Join-Path $ToolsRoot "PortableGit"
$GhRoot = Join-Path $ToolsRoot "gh"

New-Item -ItemType Directory -Force $ToolsRoot | Out-Null
New-Item -ItemType Directory -Force $DownloadsRoot | Out-Null

[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

function Get-LatestReleaseAsset {
  param(
    [string] $Repository,
    [string] $AssetPattern
  )

  $release = Invoke-RestMethod -Headers @{ "User-Agent" = "codex-local-installer" } `
    -Uri "https://api.github.com/repos/$Repository/releases/latest"

  $asset = $release.assets | Where-Object { $_.name -like $AssetPattern } | Select-Object -First 1
  if (-not $asset) {
    throw "Could not find asset '$AssetPattern' for $Repository."
  }

  return $asset
}

Write-Host "Installing portable Git..."
$gitAsset = Get-LatestReleaseAsset "git-for-windows/git" "PortableGit-*-64-bit.7z.exe"
$gitInstaller = Join-Path $DownloadsRoot $gitAsset.name
Invoke-WebRequest -UseBasicParsing -Uri $gitAsset.browser_download_url -OutFile $gitInstaller

if (Test-Path $GitRoot) {
  Remove-Item -Recurse -Force $GitRoot
}
New-Item -ItemType Directory -Force $GitRoot | Out-Null
Start-Process -FilePath $gitInstaller -ArgumentList "-y", "-o$GitRoot" -Wait -NoNewWindow

Write-Host "Installing GitHub CLI..."
$ghAsset = Get-LatestReleaseAsset "cli/cli" "gh_*_windows_amd64.zip"
$ghZip = Join-Path $DownloadsRoot $ghAsset.name
Invoke-WebRequest -UseBasicParsing -Uri $ghAsset.browser_download_url -OutFile $ghZip

if (Test-Path $GhRoot) {
  Remove-Item -Recurse -Force $GhRoot
}
New-Item -ItemType Directory -Force $GhRoot | Out-Null
Expand-Archive -Force -Path $ghZip -DestinationPath $GhRoot

$ghExe = Get-ChildItem -Recurse -Filter gh.exe $GhRoot | Select-Object -First 1
$gitExe = Join-Path $GitRoot "bin\git.exe"

if (-not (Test-Path $gitExe)) {
  throw "Portable Git install did not produce $gitExe."
}
if (-not $ghExe) {
  throw "GitHub CLI install did not produce gh.exe."
}

Write-Host ""
Write-Host "Installed:"
Write-Host "  git: $gitExe"
Write-Host "  gh:  $($ghExe.FullName)"
Write-Host ""
Write-Host "For this PowerShell session:"
Write-Host "`$env:Path = '$($ghExe.Directory.FullName);$GitRoot\bin;' + `$env:Path"
