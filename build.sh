#!/bin/bash
echo "================================"
echo "Subtract Background Plus - Build"
echo "================================"
echo

if ! command -v mvn &> /dev/null; then
    echo "ERROR: Maven is not installed"
    echo "  macOS:  brew install maven"
    echo "  Ubuntu: sudo apt install maven"
    exit 1
fi
if ! command -v java &> /dev/null; then
    echo "ERROR: Java (JDK 8+) is not installed"
    exit 1
fi

echo "Building plugin..."
echo
mvn clean package

if [ $? -eq 0 ]; then
    echo
    echo "BUILD SUCCESSFUL"
    echo "JAR: target/Subtract_Background_Plus-0.1.2.jar"
    echo
    echo "Install:"
    echo "  cp target/Subtract_Background_Plus-0.1.2.jar /path/to/Fiji.app/plugins/"
    echo "  then restart Fiji -> Plugins > Background > Subtract Background Plus"
else
    echo
    echo "BUILD FAILED"
    exit 1
fi
