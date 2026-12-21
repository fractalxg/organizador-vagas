@echo off
cd /d "%~dp0"
if not exist target\vagas-0.1.0.jar (
  call mvn -B -ntp package
  if errorlevel 1 goto falhou
)
java -Xmx384m -jar target\vagas-0.1.0.jar --spring.profiles.active=desktop --server.address=127.0.0.1
:falhou
pause
