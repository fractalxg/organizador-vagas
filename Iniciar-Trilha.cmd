@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -Command "if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains 8080) {exit 1}"
if errorlevel 1 goto abrir
if not exist target\vagas-0.9.2.jar (
  call mvn -B -ntp package
  if errorlevel 1 goto falhou
)
if exist "%USERPROFILE%\.trilha\vagas.mv.db" if not exist "%USERPROFILE%\.trilha\antes-0.9.2.mv.db" (
  powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; $dir=Join-Path $env:USERPROFILE '.trilha'; $src=Join-Path $dir 'vagas.mv.db'; $tmp=Join-Path $dir ([guid]::NewGuid().ToString()); $db=[IO.File]::Open($src,'Open','Read','None'); try { $out=[IO.File]::Create($tmp); try { $db.CopyTo($out) } finally { $out.Dispose() }; $db.Position=0; if ((Get-FileHash -InputStream $db).Hash -ne (Get-FileHash $tmp).Hash) {throw 'Backup invalido'}; [IO.File]::Move($tmp,(Join-Path $dir 'antes-0.9.2.mv.db')) } finally { $db.Dispose() }"
  if errorlevel 1 (
    echo Backup falhou. Feche a versao anterior e verifique o espaco em disco.
    goto falhou
  )
)
if /i "%~1"=="offline" (
  java -Xmx384m -jar target\vagas-0.9.2.jar --spring.profiles.active=desktop --server.address=127.0.0.1 --trilha.offline=true
  exit /b
)
start "" javaw.exe -Xmx384m -jar target\vagas-0.9.2.jar --spring.profiles.active=desktop --server.address=127.0.0.1 "--logging.file.name=%USERPROFILE%\.trilha\trilha.log"
if /i "%~1"=="auto" exit /b
powershell.exe -NoProfile -Command "for($i=0;$i -lt 60;$i++){try{if((Invoke-WebRequest -UseBasicParsing -TimeoutSec 2 http://127.0.0.1:8080/login).StatusCode -eq 200){exit 0}}catch{}; Start-Sleep -Seconds 1};exit 1"
if errorlevel 1 goto falhou
:abrir
if /i not "%~1"=="auto" start "" http://127.0.0.1:8080/
exit /b
:falhou
echo Verifique o arquivo .trilha\trilha.log e a configuracao do Google.
if /i not "%~1"=="auto" pause
