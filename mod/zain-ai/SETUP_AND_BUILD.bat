@echo off
setlocal
echo === Zain AI - Forge 1.20.1 Setup ^& Build ===

where java >nul 2>nul
if errorlevel 1 (
    echo ERROR: Java 17 JDK is not installed. Install Eclipse Temurin JDK 17 first.
    pause
    exit /b 1
)

if not exist "gradle\wrapper\gradle-wrapper.jar" (
    where gradle >nul 2>nul
    if errorlevel 1 (
        echo ERROR: gradle-wrapper.jar is missing and Gradle is not installed on PATH.
        echo Install Gradle 8.5+ or open this project in IntelliJ IDEA to build automatically.
        pause
        exit /b 1
    )
    echo Generating official Gradle wrapper ^(8.5^)...
    call gradle wrapper --gradle-version 8.5
    if errorlevel 1 exit /b 1
)

call gradlew.bat build
if errorlevel 1 (
    echo Build failed. Check the error output above.
    pause
    exit /b 1
)

echo.
echo Build complete! Copy the JAR from build\libs\ into your Minecraft 1.20.1 mods\ folder.
pause
