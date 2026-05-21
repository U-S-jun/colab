#!/bin/sh
set -eu

MAVEN_VERSION="${MAVEN_VERSION:-3.9.6}"
MVNW_REPOURL="${MVNW_REPOURL:-https://repo.maven.apache.org/maven2}"

BASE_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
WRAPPER_DIR="$BASE_DIR/.mvn/wrapper"
MAVEN_DIR="$WRAPPER_DIR/apache-maven-$MAVEN_VERSION"
ARCHIVE="$WRAPPER_DIR/apache-maven-$MAVEN_VERSION-bin.tar.gz"
DOWNLOAD_URL="$MVNW_REPOURL/org/apache/maven/apache-maven/$MAVEN_VERSION/apache-maven-$MAVEN_VERSION-bin.tar.gz"

if [ ! -x "$MAVEN_DIR/bin/mvn" ]; then
  mkdir -p "$WRAPPER_DIR"
  if [ ! -f "$ARCHIVE" ]; then
    echo "Downloading Maven $MAVEN_VERSION..."
    curl -fsSL "$DOWNLOAD_URL" -o "$ARCHIVE"
  fi
  if [ ! -d "$MAVEN_DIR" ]; then
    tar -xzf "$ARCHIVE" -C "$WRAPPER_DIR"
  fi
fi

exec "$MAVEN_DIR/bin/mvn" "$@"
