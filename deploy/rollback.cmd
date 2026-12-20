@echo off
rem Rollback: restore the previous JAR and configs if the current deployment failed.
rem Exit codes: 0 - previous version restored, 3 - nothing was replaced, 4 - first deployment (no previous version),
rem 1 - rollback error.
setlocal
set "PENDING=%DEPLOY_DIR%\deploy.pending"

if not exist "%PENDING%" (
    echo [ROLLBACK] Nothing to roll back: the deployment directory was not changed
    exit /b 3
)
set /p MODE=<"%PENDING%"

if /i "%MODE%"=="first" (
    echo [ROLLBACK] First deployment: there is no previous version, rollback is impossible
    if exist "%DEPLOY_DIR%\application.jar" move /Y "%DEPLOY_DIR%\application.jar" "%DEPLOY_DIR%\backup\failed-application.jar" >nul
    echo [ROLLBACK] Failed version moved to backup\failed-application.jar so it does not stay active
    del "%PENDING%"
    exit /b 4
)

if not exist "%DEPLOY_DIR%\backup\previous-application.jar" (
    echo [ROLLBACK] ERROR: backup\previous-application.jar not found
    exit /b 1
)
copy /Y "%DEPLOY_DIR%\application.jar" "%DEPLOY_DIR%\backup\failed-application.jar" >nul
copy /Y "%DEPLOY_DIR%\backup\previous-application.jar" "%DEPLOY_DIR%\application.jar" >nul || (echo [ROLLBACK] ERROR: cannot restore application.jar & exit /b 1)
fc /b "%DEPLOY_DIR%\backup\previous-application.jar" "%DEPLOY_DIR%\application.jar" >nul || (echo [ROLLBACK] ERROR: restored JAR differs from the backup & exit /b 1)
if exist "%DEPLOY_DIR%\backup\config\*.properties" (
    copy /Y "%DEPLOY_DIR%\backup\config\*.properties" "%DEPLOY_DIR%\config\" >nul || (echo [ROLLBACK] ERROR: cannot restore configs & exit /b 1)
)
del "%PENDING%"
echo [ROLLBACK] Previous version restored (failed version kept as backup\failed-application.jar)
for /f "skip=1 delims=" %%H in ('certutil -hashfile "%DEPLOY_DIR%\application.jar" SHA256 ^| findstr /v /c:"CertUtil"') do echo [ROLLBACK] application.jar SHA-256: %%H
exit /b 0
