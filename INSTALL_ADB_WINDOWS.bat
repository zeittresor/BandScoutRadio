@echo off
setlocal
color 0B
echo =====================================================
echo BandScout Radio - Install debug APK via ADB
echo =====================================================
echo.
echo Choose APK variant:
echo   1 = modernDebug   Android 5.0/API 21+, arm64/armv7/x86_64
echo   2 = legacy32Debug Android 4.4/API 19+, armv7/x86
echo.
set /p choice=Variant [1/2, default 1]: 
if "%choice%"=="2" (
  set APK=app\build\outputs\apk\legacy32\debug\app-legacy32-debug.apk
) else (
  set APK=app\build\outputs\apk\modern\debug\app-modern-debug.apk
)
where adb >nul 2>nul
if errorlevel 1 (
  color 0C
  echo ERROR: adb was not found in PATH.
  echo Use Android Studio Platform Tools or install manually.
  pause
  exit /b 1
)
if not exist "%APK%" (
  color 0C
  echo ERROR: APK not found: %APK%
  echo Run BUILD_WINDOWS.bat first.
  pause
  exit /b 1
)
color 0E
echo Installing %APK% ...
adb install -r "%APK%"
if errorlevel 1 (
  color 0C
  echo Install failed. Check USB debugging / device authorization and whether the selected ABI matches the device.
  pause
  exit /b 1
)
color 0A
echo Installed.
pause
