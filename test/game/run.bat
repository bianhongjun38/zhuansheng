@echo off
rem Word-tower pure-JVM test suite (no Android device needed).
rem Run from anywhere:  mobile\test\game\run.bat
rem Requires JDK17 + json-20240303.jar (verify.py downloads it on CI).
setlocal
set JAVA=D:\AndroidDev\jdk17\bin
set JSON_JAR=D:\AndroidDev\libs\json-20240303.jar
cd /d %~dp0..\..

if not exist "%JSON_JAR%" (
    echo Missing %JSON_JAR% - run "python verify.py" once so it downloads the jar.
    exit /b 1
)

echo [1/2] Compile (game sources + android stubs + tests)
"%JAVA%\javac.exe" -encoding UTF-8 -cp "%JSON_JAR%" -d build\gameout ^
  src\com\zsb\plan\GCard.java src\com\zsb\plan\GameData.java ^
  src\com\zsb\plan\GQuiz.java src\com\zsb\plan\GBattle.java ^
  src\com\zsb\plan\GStore.java src\com\zsb\plan\GEvents.java ^
  test\game\android\content\Context.java ^
  test\game\android\content\SharedPreferences.java ^
  test\game\android\content\res\AssetManager.java ^
  test\game\android\util\Log.java ^
  test\game\GameSimTest.java
if errorlevel 1 exit /b 1

echo [2/2] Run
"%JAVA%\java.exe" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dzsb.assets=assets ^
  -cp "%JSON_JAR%;build\gameout" com.zsb.plan.GameSimTest
endlocal
