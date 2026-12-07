#!/usr/bin/env bash
# Pack Media3 inside WSL (or any Linux) with the tools scripts/media3/wsl-setup.sh put there, and write the
# packages where the app reads them. scripts/build_media3.py on Windows hands over to this script when media3.dir
# names a directory inside WSL; the arguments are build_media3.py's own (--media3, --repo, --check).
set -euo pipefail
home=${YSC_MEDIA3_HOME:-$HOME/ysc/media3}
[ -f "$home/env.sh" ] || { echo "$home is not set up: run scripts/media3/wsl-setup.sh first" >&2; exit 1; }
. "$home/env.sh"
export PATH="$JAVA_HOME/bin:$PATH"
exec python3 "$(dirname "$0")/../build_media3.py" "$@"
