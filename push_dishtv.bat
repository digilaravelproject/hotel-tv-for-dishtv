@echo off
setlocal

echo =======================================================
echo    Pushing to DishTV Repositories - Dual Push Setup
echo =======================================================

set "MSG=%~1"

if not "%MSG%"=="" (
    echo [1/3] Adding changes and committing: "%MSG%"
    git add -A
    git commit -m "%MSG%"
) else (
    echo [1/3] Checking working tree...
)

echo.
echo [2/3] Pushing to hotel-tv-for-dishtv branch main...
git push dishtv for-dishtv:main
if errorlevel 1 (
    echo [ERROR] Failed to push to hotel-tv-for-dishtv.
    exit /b 1
)
echo [SUCCESS] Pushed to hotel-tv-for-dishtv branch main.

echo.
echo [3/3] Pushing to Hotel_TV_App branch for-dishtv...
git push origin for-dishtv:for-dishtv
if errorlevel 1 (
    echo [ERROR] Failed to push to Hotel_TV_App.
    exit /b 1
)
echo [SUCCESS] Pushed to Hotel_TV_App branch for-dishtv.

echo.
echo =======================================================
echo  ALL PUSHES COMPLETED SUCCESSFULLY
echo  1. hotel-tv-for-dishtv to main
echo  2. Hotel_TV_App to for-dishtv
echo =======================================================
