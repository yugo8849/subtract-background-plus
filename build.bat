@echo off
echo ================================
echo Subtract Background Plus - Build
echo ================================
echo.

where mvn >nul 2>nul
if %ERRORLEVEL% NEQ 0 (
    echo ERROR: Maven is not installed or not in PATH
    echo Download: https://maven.apache.org/download.cgi
    pause
    exit /b 1
)
where java >nul 2>nul
if %ERRORLEVEL% NEQ 0 (
    echo ERROR: Java JDK 8+ is not installed or not in PATH
    echo Download: https://adoptium.net/
    pause
    exit /b 1
)

echo Building plugin...
echo.
call mvn clean package

if %ERRORLEVEL% EQU 0 (
    echo.
    echo BUILD SUCCESSFUL
    echo JAR: target\Subtract_Background_Plus-0.1.2.jar
    echo.
    echo Copy the JAR to Fiji.app\plugins\ and restart Fiji.
    echo Access via: Plugins ^> Background ^> Subtract Background Plus
) else (
    echo.
    echo BUILD FAILED
)
pause
