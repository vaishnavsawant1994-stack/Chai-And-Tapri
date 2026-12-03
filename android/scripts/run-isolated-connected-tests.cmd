@echo off
setlocal EnableDelayedExpansion
set "ANDROID_DIR=%~dp0.."

if "%~1"=="" (
  echo Usage: %~nx0 ^<adb-serial^>
  echo Example: %~nx0 emulator-5556
  exit /b 2
)

set "ANDROID_SERIAL=%~1"
set "ARG2=%2"
set "ARG3=%3"
set "ARG4=%4"
set "ARG5=%5"
set "ARG6=%6"
set "ARG7=%7"
set "ARG8=%8"
set "ARG9=%9"
set "GRADLE_ARGS="
set "ARG_INDEX=2"
:collectGradleArgs
if !ARG_INDEX! GTR 9 goto gradleArgsReady
call set "ARG=%%ARG!ARG_INDEX!%%"
if not defined ARG goto gradleArgsReady
if /i "!ARG:~0,2!"=="-P" (
  set /a "VALUE_INDEX=ARG_INDEX+1"
  if !VALUE_INDEX! GTR 9 goto appendGradleArg
  call set "ARG_VALUE=%%ARG!VALUE_INDEX!%%"
  if not defined ARG_VALUE goto appendGradleArg
  set "GRADLE_ARGS=!GRADLE_ARGS! !ARG!=!ARG_VALUE!"
  set /a "ARG_INDEX+=2"
) else (
  set "GRADLE_ARGS=!GRADLE_ARGS! !ARG!"
  set /a "ARG_INDEX+=1"
)
goto collectGradleArgs
:appendGradleArg
set "GRADLE_ARGS=!GRADLE_ARGS! !ARG!"
set /a "ARG_INDEX+=1"
goto collectGradleArgs
:gradleArgsReady
set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
if not exist "%ADB%" (
  echo ADB not found at "%ADB%"
  exit /b 3
)
set "TARGET_FOUND="
for /f "tokens=1,2" %%A in ('"%ADB%" devices') do (
  if "%%A"=="%ANDROID_SERIAL%" if "%%B"=="device" set "TARGET_FOUND=1"
)
if not defined TARGET_FOUND (
  echo Requested authorized device "%ANDROID_SERIAL%" is not connected.
  exit /b 4
)
echo Running Android instrumentation only on "%ANDROID_SERIAL%". Other connected devices are excluded via ANDROID_SERIAL.
echo Opt-in live sync E2E classes remain excluded unless -Pcat052LiveSyncE2e=true is explicitly set.
pushd "%ANDROID_DIR%" >nul
call "%ANDROID_DIR%\gradlew.bat" connectedDebugAndroidTest %GRADLE_ARGS% --console=plain
set "RESULT=%ERRORLEVEL%"
popd
exit /b %RESULT%
