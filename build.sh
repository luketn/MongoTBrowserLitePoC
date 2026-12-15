#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
temp=$(mktemp -d build/stage.XXXXXX)
trap 'rm -r "$temp"' EXIT
fetch() {
  local path=$1 hash=$2 jar="$temp/${1##*/}"
  if [[ -f "$HOME/.m2/repository/$path" ]]; then
    cp "$HOME/.m2/repository/$path" "$jar"
  else
    curl -fsSL --retry 3 "https://repo.maven.apache.org/maven2/$path" -o "$jar"
  fi
  echo "$hash  $jar" | shasum -a 256 -c -
}
fetch org/apache/lucene/lucene-core/9.11.1/lucene-core-9.11.1.jar cb7a9b121bce4ce054ab690ab43ac13ee11ae516d6cef67650130066beee7c9b
fetch org/mongodb/bson/5.6.5/bson-5.6.5.jar 3608e3573b4d6bb2ab5af65e1494f98600b117c93e2e17d2466aa513d4cb7743
javac --release 21 -cp "$temp/*" -d "$temp" lite/*.java
unzip -q "$temp/bson-5.6.5.jar" 'org/*' -d "$temp"
jar ufe "$temp/lucene-core-9.11.1.jar" lite.Engine -C "$temp" lite -C "$temp" org
mv "$temp/lucene-core-9.11.1.jar" build/Lite.jar
javac --release 21 -cp build/Lite.jar -d "$temp" tests/Checks.java
java -cp "$temp:build/Lite.jar" lite.Checks
