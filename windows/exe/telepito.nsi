; SociaLock Windows-modul – egyfájlos .exe telepítő (v0.6)
; A párosítókódot a saját fájlnevéből olvassa: SociaLock-telepito-KÓD.exe (a szerver így adja ki letöltéskor).
Unicode true
!include "MUI2.nsh"
!include "LogicLib.nsh"

Name "SociaLock"
Caption "SociaLock – a gép összekötése"
OutFile "SociaLock-telepito.exe"
RequestExecutionLevel admin
SetCompressor /SOLID lzma
ShowInstDetails show
BrandingText "SociaLock · socialock.hu"
VIProductVersion "0.6.0.0"
VIAddVersionKey "ProductName" "SociaLock Windows-modul"
VIAddVersionKey "FileDescription" "SociaLock telepítő"
VIAddVersionKey "CompanyName" "SociaLock"
VIAddVersionKey "LegalCopyright" "SociaLock"
VIAddVersionKey "FileVersion" "0.6.0"

!define MUI_ICON "socialock.ico"
!define MUI_INSTFILESPAGE_FINISHHEADER_TEXT "Kész"
!define MUI_INSTFILESPAGE_FINISHHEADER_SUBTEXT "A gép mostantól a telefonod idősávját követi."
!define MUI_INSTFILESPAGE_ABORTHEADER_TEXT "Nem sikerült"
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_LANGUAGE "Hungarian"

Section "SociaLock"
  SetDetailsPrint both
  DetailPrint "SociaLock Windows-modul telepítése…"
  InitPluginsDir
  SetOutPath "$PLUGINSDIR"
  File "core-built.ps1"
  System::Call 'Kernel32::SetEnvironmentVariable(t "SL_GUI", t "1")i'
  System::Call 'Kernel32::SetEnvironmentVariable(t "SL_EXE", t "$EXEFILE")i'
  nsExec::ExecToLog /OEM '"$SYSDIR\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -NonInteractive -ExecutionPolicy Bypass -File "$PLUGINSDIR\core-built.ps1"'
  Pop $0
  ${If} $0 == "0"
    DetailPrint "Kész."
    MessageBox MB_OK|MB_ICONINFORMATION "Kész! A gép mostantól ugyanakkor tilt, mint a telefonod.$\r$\n$\r$\nAz asztalon a „SociaLock állapot” ikon mutatja, mit lát a gép."
  ${Else}
    DetailPrint "Hiba (kód: $0). Napló: $TEMP\SociaLock-telepito.log"
    MessageBox MB_OK|MB_ICONEXCLAMATION "A telepítés nem sikerült.$\r$\n$\r$\nA leggyakoribb ok: a kód lejárt (10 percig érvényes). Nyisd meg újra a socialock.hu/gep oldalt, olvasd be az új kódot, és töltsd le újra a telepítőt.$\r$\n$\r$\nRészletek a fenti listában és itt: $TEMP\SociaLock-telepito.log"
    Abort
  ${EndIf}
SectionEnd
