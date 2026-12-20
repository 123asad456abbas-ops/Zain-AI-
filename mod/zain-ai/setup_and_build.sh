#!/usr/bin/env bash
set -euo pipefail

echo "=== Zain AI — Forge 1.20.1 Setup & Build ==="

if ! command -v java >/dev/null 2>&1; then
  echo "ERROR: Java 17 (JDK) is not installed. Please install Eclipse Temurin JDK 17 first."
  exit 1
fi

JAVA_VER="$(java -version 2>&1 | head -n 1)"
echo "Found Java: $JAVA_VER"

if [ ! -f "./gradle/wrapper/gradle-wrapper.jar" ]; then
  if command -v gradle >/dev/null 2>&1; then
    echo "Generating official Gradle wrapper (8.5)..."
    gradle wrapper --gradle-version 8.5
  else
    echo "ERROR: Neither gradle-wrapper.jar nor local 'gradle' command found."
    echo "Install Gradle 8.5+ or open this folder in IntelliJ IDEA (it downloads Gradle automatically)."
    exit 1
  fi
fi

chmod +x ./gradlew
./gradlew build

echo ""
echo "Build complete! Copy the JAR from build/libs/ into your Minecraft 1.20.1 mods/ folder."
