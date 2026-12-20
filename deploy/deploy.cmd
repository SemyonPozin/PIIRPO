@echo off
rem Deploy: check the artifact, back up the current version, copy the new JAR and configs to DEPLOY_DIR.
rem Run from the project root (Jenkins workspace). Every step stops the script with exit code 1 on error.
setlocal
set "ARTIFACT=target\application.jar"

if "%DEPLOY_DIR%"=="" (
    echo [DEPLOY] ERROR: DEPLOY_DIR is not set
    exit /b 1
)
echo [DEPLOY] Deployment directory: %DEPLOY_DIR%

echo [DEPLOY] 1/7 Check artifact %ARTIFACT%
if not exist "%ARTIFACT%" (
    echo [DEPLOY] ERROR: artifact %ARTIFACT% not found - the Package stage did not produce it
    exit /b 1
)

echo [DEPLOY] 2/7 Check configuration files
for %%E in (dev test) do (
    if not exist "config\%%E.properties" (
        echo [DEPLOY] ERROR: config\%%E.properties not found in the repository
        exit /b 1
    )
)

echo [DEPLOY] 3/7 Prepare directories
if not exist "%DEPLOY_DIR%" mkdir "%DEPLOY_DIR%" || (echo [DEPLOY] ERROR: cannot create %DEPLOY_DIR% & exit /b 1)
if not exist "%DEPLOY_DIR%\config" mkdir "%DEPLOY_DIR%\config" || (echo [DEPLOY] ERROR: cannot create config directory & exit /b 1)
if not exist "%DEPLOY_DIR%\backup" mkdir "%DEPLOY_DIR%\backup" || (echo [DEPLOY] ERROR: cannot create backup directory & exit /b 1)

echo [DEPLOY] 4/7 Back up the current version
if exist "%DEPLOY_DIR%\application.jar" (
    copy /Y "%DEPLOY_DIR%\application.jar" "%DEPLOY_DIR%\backup\previous-application.jar" >nul || (echo [DEPLOY] ERROR: backup of application.jar failed, update cancelled & exit /b 1)
    fc /b "%DEPLOY_DIR%\application.jar" "%DEPLOY_DIR%\backup\previous-application.jar" >nul || (echo [DEPLOY] ERROR: backup copy differs from the current JAR, update cancelled & exit /b 1)
    if not exist "%DEPLOY_DIR%\backup\config" mkdir "%DEPLOY_DIR%\backup\config" || (echo [DEPLOY] ERROR: cannot create backup\config & exit /b 1)
    copy /Y "%DEPLOY_DIR%\config\*.properties" "%DEPLOY_DIR%\backup\config\" >nul || (echo [DEPLOY] ERROR: backup of configs failed, update cancelled & exit /b 1)
    echo [DEPLOY]     previous version saved to backup\previous-application.jar
    > "%DEPLOY_DIR%\deploy.pending" echo update
) else (
    echo [DEPLOY]     first deployment: no previous version to back up
    > "%DEPLOY_DIR%\deploy.pending" echo first
)

echo [DEPLOY] 5/7 Copy the new JAR
copy /Y "%ARTIFACT%" "%DEPLOY_DIR%\application.jar" >nul || (echo [DEPLOY] ERROR: copying the JAR failed & exit /b 1)
fc /b "%ARTIFACT%" "%DEPLOY_DIR%\application.jar" >nul || (echo [DEPLOY] ERROR: deployed JAR differs from the build artifact & exit /b 1)

echo [DEPLOY] 6/7 Copy configuration files
for %%E in (dev test) do (
    copy /Y "config\%%E.properties" "%DEPLOY_DIR%\config\%%E.properties" >nul || (echo [DEPLOY] ERROR: copying config\%%E.properties failed & exit /b 1)
)

echo [DEPLOY] 7/7 Deployed files and SHA-256
for %%F in ("%ARTIFACT%" "%DEPLOY_DIR%\application.jar" "%DEPLOY_DIR%\backup\previous-application.jar" "%DEPLOY_DIR%\config\dev.properties" "%DEPLOY_DIR%\config\test.properties") do (
    if exist %%F (
        for /f "skip=1 delims=" %%H in ('certutil -hashfile %%F SHA256 ^| findstr /v /c:"CertUtil"') do echo [DEPLOY]     %%~H  %%~F
    )
)
echo [DEPLOY] OK
exit /b 0
