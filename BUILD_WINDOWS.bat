@echo off
setlocal
color 0B
echo =====================================================
echo BandScout Radio - Android debug APK build
echo =====================================================
echo.
echo Requires Android Studio SDK + NDK + CMake and Gradle in PATH.
echo Builds both variants:
echo   modernDebug   - Android 5.0/API 21+, arm64/armv7/x86_64
echo   legacy32Debug - Android 4.4/API 19+, armv7/x86
echo.
where gradle >nul 2>nul
if errorlevel 1 (
  color 0C
  echo ERROR: gradle was not found in PATH.
  echo Open this project in Android Studio, or install Gradle and retry.
  pause
  exit /b 1
)
color 0E
echo Building app variants...
gradle assembleModernDebug assembleLegacy32Debug
if errorlevel 1 (
  color 0C
  echo Build failed.
  pause
  exit /b 1
)
color 0A
echo.
echo Build complete:
echo app\build\outputs\apk\modern\debug\app-modern-debug.apk
echo app\build\outputs\apk\legacy32\debug\app-legacy32-debug.apk
pause
