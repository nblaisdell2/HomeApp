<#
.SYNOPSIS
  Builds the Home app and sends it to your phone (or tablet), reconnecting wireless debugging by
  itself, so you don't run adb pair / adb connect each time.

  The first run asks which device is the phone (or for its address, and a pairing code if this PC
  was never paired), then remembers it in scripts\devices.local.json (gitignored). Later runs find it by:
    1. using it if it's already connected (USB or Wi-Fi),
    2. reconnecting to the last address,
    3. scanning the last IP for the new wireless debugging port, which changes whenever wireless
       debugging restarts (after a reboot, for example),
    4. and only then asking for the address shown under Developer options > Wireless debugging.

  An update keeps the app's data, including its device key. A key is needed only when this build
  wasn't installed on the device before: pass -Key for that.

.EXAMPLE
  .\scripts\send-app.ps1                          # debug build to the phone
  .\scripts\send-app.ps1 -Release                 # release build to the phone
  .\scripts\send-app.ps1 -Release -To tablet      # any name works; each is remembered separately
  .\scripts\send-app.ps1 -Release -Key home_...   # first install of a build on a device
#>
param(
  [switch]$Release,
  [string]$To = 'phone',
  [string]$Key
)
$ErrorActionPreference = 'Stop'

$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
$configPath = Join-Path $PSScriptRoot 'devices.local.json'
$package = if ($Release) { 'com.nblaisdell.home' } else { 'com.nblaisdell.home.debug' }

# Runs adb and returns its output lines (stdout and stderr), without stopping on stderr.
function Invoke-Adb {
  $ErrorActionPreference = 'Continue'
  & $adb @args 2>&1 | ForEach-Object { "$_".Trim() } | Where-Object { $_ }
}

# adb serials of connected, authorized devices, e.g. 192.168.4.45:33005 or emulator-5554.
function Get-Transports {
  Invoke-Adb devices | Where-Object { $_ -match '^\S+\s+device$' } | ForEach-Object { ($_ -split '\s+')[0] }
}

function Get-HardwareSerial([string]$transport) {
  Invoke-Adb -s $transport shell getprop ro.serialno | Select-Object -First 1
}

# The adb serial the device with this hardware serial is connected as, or $null.
function Find-Device([string]$serial) {
  foreach ($transport in Get-Transports) {
    if ((Get-HardwareSerial $transport) -eq $serial) { return $transport }
  }
  return $null
}

# True once the device at this address is connected and authorized.
function Connect-Address([string]$address) {
  $output = Invoke-Adb connect $address
  if ($output -match '^(connected|already connected)') {
    for ($i = 0; $i -lt 10; $i++) {
      # It can show as offline for a moment after connecting.
      if ((Get-Transports) -contains $address) { return $true }
      Start-Sleep -Milliseconds 500
    }
  }
  Invoke-Adb disconnect $address | Out-Null
  return $false
}

# Open TCP ports on the device. Android gives wireless debugging a random port from the
# ephemeral range (32768-60999) each time it starts.
function Find-OpenPorts([string]$ip) {
  $open = New-Object System.Collections.Generic.List[int]
  for ($start = 32768; $start -le 60999; $start += 2000) {
    $probes = foreach ($port in $start..[Math]::Min($start + 1999, 60999)) {
      $client = New-Object System.Net.Sockets.TcpClient
      [pscustomobject]@{ Port = $port; Client = $client; Task = $client.ConnectAsync($ip, $port) }
    }
    Start-Sleep -Milliseconds 700
    foreach ($probe in $probes) {
      if ($probe.Task.Status -eq 'RanToCompletion') { $open.Add($probe.Port) }
      $probe.Client.Dispose()
    }
  }
  $open
}

function Connect-Interactively {
  Write-Host "On the $To, open Settings > System > Developer options > Wireless debugging and turn it on."
  while ($true) {
    $address = (Read-Host 'IP address & Port shown there (e.g. 192.168.4.45:33005)').Trim()
    if ($address -and (Connect-Address $address)) { return $address }
    Write-Host "Couldn't connect. If this PC isn't paired with the $To yet, tap 'Pair device with pairing code' there."
    $pairAddress = (Read-Host 'Pairing IP address & Port (leave empty to just retry)').Trim()
    if ($pairAddress) {
      $code = (Read-Host 'Wi-Fi pairing code').Trim()
      Invoke-Adb pair $pairAddress $code | Write-Host
    }
  }
}

# --- Find the device ---------------------------------------------------------------------------

$config = [ordered]@{}
if (Test-Path $configPath) {
  (Get-Content $configPath -Raw | ConvertFrom-Json).PSObject.Properties | ForEach-Object { $config[$_.Name] = $_.Value }
}
$saved = $config[$To]
$transport = $null

if ($saved) {
  $transport = Find-Device $saved.serial
  if (-not $transport -and $saved.address) {
    Write-Host "Connecting to the $To at $($saved.address)..."
    # The same address could belong to another device by now, so check the serial too.
    if (Connect-Address $saved.address) { $transport = Find-Device $saved.serial }
  }
  if (-not $transport -and $saved.address) {
    $ip = ($saved.address -split ':')[0]
    Write-Host "Looking for the $To's wireless debugging port on $ip (up to 30 seconds)..."
    foreach ($port in Find-OpenPorts $ip) {
      if ((Connect-Address "${ip}:$port") -and ($transport = Find-Device $saved.serial)) { break }
    }
  }
} else {
  # First run: offer the devices already connected, emulators aside.
  foreach ($candidate in Get-Transports | Where-Object { $_ -notlike 'emulator-*' }) {
    $model = Invoke-Adb -s $candidate shell getprop ro.product.model | Select-Object -First 1
    if ((Read-Host "Is $model ($candidate) your $($To)? [Y/n]") -notmatch '^\s*n') { $transport = $candidate; break }
  }
}
if (-not $transport) { $transport = Connect-Interactively }

$serial = Get-HardwareSerial $transport
$address = if ($transport -match '^\d+\.\d+\.\d+\.\d+:\d+$') { $transport } elseif ($saved) { $saved.address } else { $null }
$config[$To] = [ordered]@{ serial = $serial; address = $address }
$config | ConvertTo-Json | Set-Content $configPath -Encoding UTF8
Write-Host "Using the $To at $transport."

# --- Install -----------------------------------------------------------------------------------

$wasInstalled = [bool](Invoke-Adb -s $transport shell pm list packages --user 0 $package | Where-Object { $_ -eq "package:$package" })
& (Join-Path $PSScriptRoot 'install.ps1') -Release:$Release -Device $transport

if ($Key) {
  & (Join-Path $PSScriptRoot 'set-device-key.ps1') -Key $Key -Device $transport -Release:$Release
} else {
  Invoke-Adb -s $transport shell am start -n "$package/com.nblaisdell.home.MainActivity" | Out-Null
  if (-not $wasInstalled) {
    $issue = if ($Release) { ".\scripts\issue-prod-key.ps1 -Name $To -Rotate" } else { "cd api; npm run issue-key -- --name $To --rotate" }
    $releaseFlag = if ($Release) { ' -Release' } else { '' }
    Write-Warning "This build wasn't on the $To before, so it has no device key. Issue one and send it:`n  $issue`n  .\scripts\set-device-key.ps1$releaseFlag -Device $transport -Key home_..."
  }
}
