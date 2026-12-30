@echo off
setlocal
cd /d "%~dp0"
set "BEAR_STUDIO_PORT=18112"
set "BEAR_ERP_PORT=18113"
set "BEAR_BOT_PORT=18114"
set "BEAR_DATA=.bear-console/lab"
if not defined BEAR_BROWSER_AGENT_HOME if exist "..\bear-browser-runtime\src\engine.js" set "BEAR_BROWSER_AGENT_HOME=%~dp0..\bear-browser-runtime"
echo Bear MCP API lab: http://127.0.0.1:18112/
call start-demo.cmd %*
exit /b %errorlevel%
