#!/usr/bin/env bash
# Set up, inside WSL (or any Linux), the place where Media3 is packed for the app: its own JDK and Android SDK and
# the prepared Media3 tree, all under one directory in the Linux file system (default ~/ysc/media3; YSC_MEDIA3_HOME).
# Nothing is installed system-wide and nothing needs root. Safe to run again: what is there is kept.
#
#   bash scripts/media3/wsl-setup.sh <native producer directory>
#
# The producer is the directory the native build was made in (scripts/native/README.md): its Android SDK and NDK
# are copied, so Media3 is built with the NDK the libraries were built with. Afterwards import the libraries with
# scripts/sync_media3_native.py and pack with scripts/media3/wsl-build.sh (docs/build.md).
set -euo pipefail

producer=${1:?usage: wsl-setup.sh <native producer directory>}
home=${YSC_MEDIA3_HOME:-$HOME/ysc/media3}
repo=$(cd "$(dirname "$0")/../.." && pwd)
sdk_from=$producer/buildscripts/sdk
mkdir -p "$home"

# JDK 21 (Eclipse Temurin, the JDK the app is built with on Windows and on GitHub), checked against Adoptium's SHA-256.
if [ ! -x "$home/jdk-21/bin/java" ]; then
  echo "== JDK 21"
  latest=$(curl -fsSL --retry 3 'https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jdk&os=linux&vendor=eclipse')
  read -r link sum <<<"$(python3 -c 'import json, sys; p = json.load(sys.stdin)[0]["binary"]["package"]; print(p["link"], p["checksum"])' <<<"$latest")"
  [ -n "$link" ] && [ -n "$sum" ] || { echo "Adoptium did not name a JDK 21 package" >&2; exit 1; }
  curl -fL --retry 3 -o "$home/jdk-21.tar.gz" "$link"
  echo "$sum  $home/jdk-21.tar.gz" | sha256sum -c -
  rm -rf "$home/jdk-21.new" && mkdir "$home/jdk-21.new"
  tar -xzf "$home/jdk-21.tar.gz" -C "$home/jdk-21.new" --strip-components=1
  mv "$home/jdk-21.new" "$home/jdk-21" && rm "$home/jdk-21.tar.gz"
fi

# Android SDK: the producer's platform, build tools and licences, and its NDK under the version Gradle asks for.
sdk=$home/android-sdk
ndk_version=$(sed -n 's/^Pkg.Revision *= *//p' "$sdk_from/android-ndk-r"*/source.properties | head -1)
[ -n "$ndk_version" ] || { echo "No NDK in $sdk_from" >&2; exit 1; }
mkdir -p "$sdk/ndk"
for part in platforms build-tools licenses cmdline-tools; do
  [ -e "$sdk/$part" ] || { echo "== SDK $part"; cp -a "$sdk_from/android-sdk-linux/$part" "$sdk/$part"; }
done
[ -e "$sdk/ndk/$ndk_version" ] || { echo "== NDK $ndk_version"; cp -a "$sdk_from"/android-ndk-r*/ "$sdk/ndk/$ndk_version"; }

# The Media3 tree: the hash-locked source with the FongMi overlay (scripts/prepare_media.py keeps an existing one).
python3 "$repo/scripts/prepare_media.py" --destination "$home/tree"

cat > "$home/env.sh" <<ENV
# Written by scripts/media3/wsl-setup.sh; read by scripts/media3/wsl-build.sh.
export JAVA_HOME="$home/jdk-21"
export ANDROID_HOME="$sdk"
export MEDIA3_DIR="$home/tree"
ENV
echo "Ready: $home (JDK $("$home/jdk-21/bin/java" -version 2>&1 | head -1 | cut -d'"' -f2), NDK $ndk_version)"
echo "readelf for sync_media3_native.py: $sdk/ndk/$ndk_version/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
