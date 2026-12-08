#!/usr/bin/env python3
"""SociaLock Windows-modul: egyfájlos telepítő (SociaLock-telepito.bat) és a letölthető zip előállítása.

Kimenet:
  server/SociaLock-telepito.tpl   – sablon a szervernek (a v2.php ?r=win a @@PAIRCODE@@ helyére írja a kódot)
  dist/SociaLock_windows_modul.zip – kód nélküli változat (a telepítő bekéri a kódot) + eltávolító + OLVASSEL
  site/wp/SociaLock_windows_modul.zip – ugyanaz a weboldalnak

Futtatás: python3 windows/build_installer.py
"""
import base64, os, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
W = os.path.join(ROOT, 'windows')
PLACEHOLDER = '@@PAIRCODE@@'


def rb(name):
    with open(os.path.join(W, name), 'rb') as f:
        return f.read()


def b64(name):
    return base64.b64encode(rb(name)).decode('ascii')


core = rb('telepito-core.ps1').decode('utf-8-sig')
core = core.replace('__AGENT_B64__', b64('SociaLock-Agent.ps1')).replace('__UNINSTALL_B64__', b64('Uninstall.ps1'))
assert '__AGENT_B64__' not in core and '__UNINSTALL_B64__' not in core

# A bat-rész csak ASCII; a PowerShell-rész a ##PS-BEGIN jel után jön, a bat oda soha nem jut el (exit /b).
bat_head = r'''@echo off
setlocal
set "SL_CODE=@@PAIRCODE@@"
if "%SL_CODE:~0,1%"=="@" set "SL_CODE="
fltmc >nul 2>&1
if errorlevel 1 (
  copy /y "%~f0" "%TEMP%\SociaLock-telepito.bat" >nul
  powershell -NoProfile -Command "Start-Process -FilePath (Join-Path $env:TEMP 'SociaLock-telepito.bat') -Verb RunAs"
  exit /b
)
powershell -NoProfile -ExecutionPolicy Bypass -Command "$s=[IO.File]::ReadAllText('%~f0',[Text.Encoding]::UTF8); $i=$s.IndexOf('##PS'+'-BEGIN'); Invoke-Expression $s.Substring($i)"
exit /b
'''
# A kód a relaunch után is kell: a bemásolt fájlban már benne van, mert a sablont a szerver írja ki.
assert PLACEHOLDER in bat_head
bat = (bat_head + '##PS-BEGIN\n' + core).replace('\r\n', '\n').replace('\n', '\r\n')
assert bat_head.isascii()

with open(os.path.join(ROOT, 'server', 'SociaLock-telepito.tpl'), 'wb') as f:
    f.write(bat.encode('utf-8'))  # BOM nélkül: a cmd az első sort különben nem érti

readme = '''SociaLock – Windows-modul v0.5

Telepítés (a legegyszerűbb):
A telefonos appban: ☰ → Számítógép (Windows) → „Gép összekötése”. A linket nyisd meg a gépen 10 percen belül,
nyisd meg a letöltött zip-et, és kattints duplán a SociaLock-telepito.bat fájlra. A rendszergazdai kérdésre
válaszolj Igen-nel. Kódot nem kell begépelni.

Ha ezt a zip-et a weboldalról töltötted le: kattints duplán a SociaLock-telepito.bat fájlra, és amikor kéri,
írd be a telefonos appban kapott 8 karakteres kódot (☰ → Számítógép (Windows) → Csak kód).

Ha a Windows „ismeretlen kiadó” figyelmeztetést mutat: További információ → Futtatás mindenképp.

Mit csinál: percenként olvassa a SociaLock szerver állapotát. A tiltási időszakban a telefonos appban felvett
tiltott weboldalakat minden böngészőben blokkolja, a telefonon tiltott appok asztali változatát (pl. Messenger,
WhatsApp, Instagram, TikTok, X, Telegram, Discord, Viber; e-mail tiltásnál Outlook, Posta, Thunderbird) pedig
tűzfalszabállyal elzárja az internettől. Ha nincs net, az utolsó ismert állapottal dolgozik tovább.

Eltávolítás: uninstall.bat. Szándékosan körülményes: tiltási időszakban nem megy, be kell gépelni egy mondatot,
és 10 percet kell várni.

Tudnivalók: a Windows tűzfalnak bekapcsolva kell lennie. Rendszergazda a saját gépén ki tudja kapcsolni a
modult, ezt nem lehet teljesen megakadályozni.
'''.replace('\n', '\r\n')

for out in ('dist/SociaLock_windows_modul.zip', 'site/wp/SociaLock_windows_modul.zip'):
    with zipfile.ZipFile(os.path.join(ROOT, out), 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('SociaLock-telepito.bat', bat.encode('utf-8'))
        z.writestr('uninstall.bat', rb('uninstall.bat'))
        z.writestr('OLVASSEL.txt', b'\xef\xbb\xbf' + readme.encode('utf-8'))
print('ok', len(bat), 'bytes')

# ---- v0.6: .exe telepítő (NSIS) ----
import subprocess, shutil
EXE = os.path.join(W, 'exe')
with open(os.path.join(EXE, 'core-built.ps1'), 'wb') as f:
    f.write(b'\xef\xbb\xbf' + core.replace('\r\n', '\n').replace('\n', '\r\n').encode('utf-8'))  # BOM: a PowerShell 5 így olvassa helyesen az ékezeteket
if shutil.which('makensis'):
    subprocess.run(['makensis', '-V2', 'telepito.nsi'], cwd=EXE, check=True)
    exe = open(os.path.join(EXE, 'SociaLock-telepito.exe'), 'rb').read()
    open(os.path.join(ROOT, 'dist', 'SociaLock-telepito.exe'), 'wb').write(exe)
    with open(os.path.join(ROOT, 'server', 'SociaLock-telepito.exe.b64'), 'w') as f:
        f.write(base64.b64encode(exe).decode('ascii'))
    print('exe ok', len(exe), 'bytes')
else:
    print('makensis nincs telepítve: az .exe kimarad')
