@echo off
rem Run and Verify: start the deployed JAR with the selected environment and check the result (smoke test).
rem Needs DEPLOY_DIR, APP_ENV (dev or test) and APP_CANCEL_KEY (from Jenkins Credentials).
setlocal
set "APP_JAR=%DEPLOY_DIR%\application.jar"
set "APP_CFG=%DEPLOY_DIR%\config\%APP_ENV%.properties"
set "RUN_LOG=%DEPLOY_DIR%\last-run.log"

if "%APP_ENV%"=="" (
    echo [VERIFY] ERROR: APP_ENV is not set
    exit /b 1
)
echo [VERIFY] Environment: %APP_ENV%
echo [VERIFY] JAR:         %APP_JAR%
echo [VERIFY] Config:      %APP_CFG%
if not exist "%APP_JAR%" (
    echo [VERIFY] ERROR: deployed JAR not found
    exit /b 1
)
if not exist "%APP_CFG%" (
    echo [VERIFY] ERROR: configuration %APP_CFG% not found
    exit /b 1
)

rem Run from the deployment directory: the app must not depend on the Jenkins workspace.
pushd "%DEPLOY_DIR%" || (echo [VERIFY] ERROR: cannot enter %DEPLOY_DIR% & exit /b 1)

echo [VERIFY] 1/2 Configuration check (config + secret)
java -Dapp.config="%APP_CFG%" -cp "%APP_JAR%" config.ConfigCheck --require-cancel-key
if errorlevel 1 (
    popd
    echo [VERIFY] ERROR: configuration check failed - see the message above
    exit /b 1
)

echo [VERIFY] 2/2 Smoke test: java -jar application.jar --demo
java -Dapp.config="%APP_CFG%" -jar "%APP_JAR%" --demo > "%RUN_LOG%" 2>&1
set "RC=%ERRORLEVEL%"
popd
type "%RUN_LOG%"
if not "%RC%"=="0" (
    echo [VERIFY] ERROR: application exited with code %RC%
    exit /b 1
)
findstr /c:"SMOKE TEST PASSED (environment=%APP_ENV%)" "%RUN_LOG%" >nul || (
    echo [VERIFY] ERROR: exit code is 0, but the smoke test result for environment %APP_ENV% was not found
    exit /b 1
)
rem Verification passed: the new version stays active, rollback is no longer needed.
if exist "%DEPLOY_DIR%\deploy.pending" del "%DEPLOY_DIR%\deploy.pending"
echo [VERIFY] OK: application started with %APP_ENV% configuration and passed the smoke test
exit /b 0
