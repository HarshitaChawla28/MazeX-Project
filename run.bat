@echo off
rem Maze Explorer - compile and start the server (Windows).
rem Usage:  run.bat          (port 8080)
rem         run.bat 9090     (another port)

cd /d "%~dp0"

where javac >nul 2>nul
if errorlevel 1 (
    echo.
    echo ERROR: javac was not found. Install a JDK 17 or newer ^(not just a JRE^)
    echo and make sure it is on your PATH. See README.md, section "Common errors".
    echo.
    pause
    exit /b 1
)

if not exist out mkdir out

echo Compiling...
javac -encoding UTF-8 -d out src\maze\*.java
if errorlevel 1 (
    echo.
    echo ERROR: Compilation failed. Read the messages above.
    echo.
    pause
    exit /b 1
)

echo.
java -cp out maze.Main %1

echo.
echo The server has stopped.
pause
