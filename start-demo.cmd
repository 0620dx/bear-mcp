@echo off
setlocal
cd /d "%~dp0"
if exist gradlew.bat (
  call gradlew.bat -PuseHuaweiMirror installDist --console plain
  if errorlevel 1 goto failed
)
python scripts\console_demo.py %*
if not errorlevel 1 exit /b 0
:failed
echo Check Java 17, Python 3.9+ and local ports 18092-18094.
pause
exit /b 1
