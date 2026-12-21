@echo off
cd /d "%~dp0"
if not exist target\vagas-0.6.0.jar (
  call mvn -B -ntp package
  if errorlevel 1 goto falhou
)
if exist "%USERPROFILE%\.trilha\vagas.mv.db" if not exist "%USERPROFILE%\.trilha\antes-0.6.0.mv.db" (
  powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; $dir=Join-Path $env:USERPROFILE '.trilha'; $src=Join-Path $dir 'vagas.mv.db'; $tmp=Join-Path $dir ([guid]::NewGuid().ToString()); $db=[IO.File]::Open($src,'Open','Read','None'); try { $out=[IO.File]::Create($tmp); try { $db.CopyTo($out) } finally { $out.Dispose() }; $db.Position=0; if ((Get-FileHash -InputStream $db).Hash -ne (Get-FileHash $tmp).Hash) {throw 'Backup invalido'}; [IO.File]::Move($tmp,(Join-Path $dir 'antes-0.6.0.mv.db')) } finally { $db.Dispose() }"
  if errorlevel 1 (
    echo Backup falhou. Feche a versao anterior e verifique o espaco em disco.
    goto falhou
  )
)
java -Xmx384m -jar target\vagas-0.6.0.jar --spring.profiles.active=desktop --server.address=127.0.0.1
:falhou
pause
