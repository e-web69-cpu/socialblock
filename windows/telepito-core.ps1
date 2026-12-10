# SociaLock Windows-modul – egyfájlos telepítő magja (v0.5).
# A build_installer.py ezt ágyazza be a SociaLock-telepito.bat végére; a bat rendszergazdaként futtatja.
# A $env:SL_CODE a bat-ba írt párosítókód (a szerver a letöltéskor tölti ki); ha üres, a telepítő bekéri.
# A __AGENT_B64__ és __UNINSTALL_B64__ helyére a build a két szkript base64-ét teszi.
$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
Add-Type -AssemblyName System.Security
try { $Host.UI.RawUI.WindowTitle = 'SociaLock telepítő' } catch { }
$GUI = ("$env:SL_GUI" -eq '1')
try { Start-Transcript -Path (Join-Path $env:TEMP 'SociaLock-telepito.log') -Force | Out-Null } catch { }
trap { if ($GUI) { Write-Output "HIBA: $($_.Exception.Message)"; exit 1 }; Write-Host ''; Write-Host ('Hiba: ' + $_.Exception.Message) -ForegroundColor Red; Write-Host ('Napló: ' + (Join-Path $env:TEMP 'SociaLock-telepito.log')); Read-Host 'Nyomj Entert a bezáráshoz'; exit 1 }
function Fail($msg) { if ($GUI) { Write-Output "HIBA: $msg"; exit 1 }; Write-Host ''; Write-Host $msg -ForegroundColor Red; Read-Host 'Nyomj Entert a bezáráshoz'; exit 1 }

$dir = Join-Path $env:ProgramData 'SociaLock'
# Újratelepítés / újrapárosítás: az előző telepítés a mappát lezárta (Rendszergazdák: csak olvasás),
# ezért előbb leállítjuk az ügynököt, visszavesszük a mappát és a benne lévő fájlokat, és írási jogot adunk.
if (Test-Path $dir) {
  try { Stop-ScheduledTask -TaskName 'SociaLock Agent' -ErrorAction SilentlyContinue } catch { }
  & takeown.exe /F $dir /A 2>&1 | Out-Null
  & takeown.exe /F (Join-Path $dir '*') /A 2>&1 | Out-Null
  & icacls.exe $dir /grant '*S-1-5-32-544:(OI)(CI)F' /T /C /Q 2>&1 | Out-Null
  Get-ChildItem $dir -File -Force -ErrorAction SilentlyContinue | ForEach-Object { try { $_.IsReadOnly = $false } catch { } }
}
New-Item -ItemType Directory -Force $dir | Out-Null
Write-Host ''; Write-Host 'SociaLock Windows-modul telepítése' -ForegroundColor Cyan; Write-Host ''

# A szerver csak egyértelmű karakterekből ad kódot (ACDEFHJKMNPRTWXY3479); kis- és nagybetű mindegy.
function Normalize([string]$s) { return ($s -replace '[^A-Za-z0-9]', '').ToUpper() }

$code = "$env:SL_CODE".Trim()
# v0.6: az .exe telepítő a saját fájlnevéből olvassa a kódot (SociaLock-telepito-KÓD.exe)
if (-not $code -and ("$env:SL_EXE" -match 'telepito-([A-Za-z0-9]{8})')) { $code = $Matches[1].ToUpper() }
if ($code -notmatch '^[A-Z0-9]{8}$') { $code = '' }
if ($code) {
  Write-Host "Párosítókód a letöltésből: $($code.Substring(0,4))-$($code.Substring(4))"
} else {
  Write-Host 'Add meg a telefonos appban kapott 8 karakteres kódot'
  Write-Host '(SociaLock app: ☰ → Saját gép szinkron → Csak kód). A kötőjel elhagyható.'
  if ($GUI) { Fail 'A telepítő nem tartalmaz kódot. Nyisd meg újra a gépen a socialock.hu/szinkron oldalt, és onnan töltsd le.' }
  $code = Normalize (Read-Host 'Párosítókód')
  if ($code.Length -ne 8) { Fail 'A kódnak 8 karakteresnek kell lennie. Futtasd újra a telepítőt.' }
}

$endpoint = 'https://app.socialock.hu/v2.php'
try {
  $res = Invoke-RestMethod -Method Post -Uri ($endpoint + '?r=claim') -ContentType 'application/json' -Body (@{ code = $code } | ConvertTo-Json) -TimeoutSec 20
  $key = $res.read
} catch {
  Fail 'A kód lejárt, már fel lett használva, vagy nincs internet. Kérj új linket vagy kódot a telefonon (10 percig érvényes), és futtasd újra.'
}
try { $null = Invoke-RestMethod -Uri ($endpoint + '?r=state') -Headers @{ 'X-Key' = $key } -TimeoutSec 20 }
catch { Fail ('A szerver nem érhető el: ' + $_.Exception.Message) }

Set-Content -Path (Join-Path $dir 'endpoint.txt') -Value $endpoint
$bin = [Security.Cryptography.ProtectedData]::Protect([Text.Encoding]::UTF8.GetBytes($key), $null, 'LocalMachine')
[Convert]::ToBase64String($bin) | Set-Content (Join-Path $dir 'key.bin')
[IO.File]::WriteAllBytes((Join-Path $dir 'SociaLock-Agent.ps1'), [Convert]::FromBase64String('__AGENT_B64__'))
[IO.File]::WriteAllBytes((Join-Path $dir 'Uninstall.ps1'), [Convert]::FromBase64String('__UNINSTALL_B64__'))
$unb = "@echo off`r`npowershell -NoProfile -Command `"Start-Process powershell -Verb RunAs -ArgumentList '-NoProfile -ExecutionPolicy Bypass -File \`"%ProgramData%\SociaLock\Uninstall.ps1\`"'`"`r`n"
[IO.File]::WriteAllText((Join-Path $dir 'uninstall.bat'), $unb, (New-Object Text.ASCIIEncoding))
& icacls $dir /inheritance:r /grant:r '*S-1-5-18:(OI)(CI)F' '*S-1-5-32-544:(OI)(CI)RX' | Out-Null

$act = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$dir\SociaLock-Agent.ps1`""
$trg = @((New-ScheduledTaskTrigger -AtStartup), (New-ScheduledTaskTrigger -Once -At (Get-Date) -RepetitionInterval (New-TimeSpan -Minutes 1)))
$prin = New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest
$set = New-ScheduledTaskSettingsSet -StartWhenAvailable -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Minutes 2)
Unregister-ScheduledTask -TaskName 'SociaLock Agent' -Confirm:$false -ErrorAction SilentlyContinue
Register-ScheduledTask -TaskName 'SociaLock Agent' -Action $act -Trigger $trg -Principal $prin -Settings $set | Out-Null
Start-ScheduledTask -TaskName 'SociaLock Agent'

# v0.5: „SociaLock állapot” parancsikon a közös asztalon (ugyanaz az AKTÍV/INAKTÍV jelzés és sáv, mint a telefonon)
try {
  $sd = Join-Path $env:ProgramData 'SociaLock-allapot'
  if (-not (Test-Path $sd)) { New-Item -ItemType Directory -Path $sd -Force | Out-Null }
  & icacls $sd /grant '*S-1-5-32-545:(OI)(CI)RX' | Out-Null
  $lnk = Join-Path ([Environment]::GetFolderPath('CommonDesktopDirectory')) 'SociaLock állapot.lnk'
  $sh = (New-Object -ComObject WScript.Shell).CreateShortcut($lnk)
  $sh.TargetPath = "$env:SystemRoot\System32\cmd.exe"
  $sh.Arguments = '/c chcp 65001 >nul & type "%ProgramData%\SociaLock-allapot\allapot.txt" & echo. & pause'
  $sh.IconLocation = "$env:SystemRoot\System32\shell32.dll,47"
  $sh.Save()
} catch { }

Write-Host ''
Write-Host 'Kész. A gép mostantól a telefonod tiltási idősávját követi.' -ForegroundColor Green
Write-Host 'Az idősávot és a tiltott appokat/oldalakat továbbra is a telefonon állítod.'
Write-Host 'Az asztalon a „SociaLock állapot” ikon mutatja, mit lát a gép (AKTÍV/INAKTÍV, idősáv).'
Write-Host "Eltávolítás: $dir\uninstall.bat (tiltási időszakban nem lehet)."
if (-not $GUI) { Read-Host 'Nyomj Entert a bezáráshoz' }
