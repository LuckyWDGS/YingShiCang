# Rebuilding the Android native engines

`sources.lock.json` pins the tested source revisions. The MPV Android commit also
pins release tarball versions and the NDK. `mpv-android.patch` pins the newer
uavs3d commit and allows reuse of architecture-independent Boost/EAR source.
`uavs3d.patch` preserves Android ARMv7's softfp ABI with the latest NEON code.
`ffmpeg.patch` is FongMi's FFmpeg work as a series of commits on the official release
the lock names (below). `mpv.patch` holds two fixes of mpv's own from after the commit the lock
names: its HTTP reader gives up after five failures without progress, not after five dropped
connections in a whole film (mpv issue 18728), and does not repeat a request that returned nothing.
Keep the original upstream licenses and source notices with redistributed builds.

Use Linux or WSL with Git, C/C++ build tools, CMake, Meson, Ninja, pkg-config,
Python, NASM, autotools and the dependencies listed by MPV Android. Prefer a Linux
filesystem for the producer; unpacking Boost on `/mnt/e` is considerably slower.

```sh
python3 /path/to/YingShiCang/scripts/native/prepare.py --destination /path/to/new-producer
cd /path/to/new-producer/buildscripts
./download.sh
cores=8 ./buildall.sh --arch armv7l mpv
# Optional: reuse the already downloaded Boost and EAR sources for the second ABI.
export ARCDAV3A_SHARED_DEPS="$PWD/deps/ffmpeg/_build_arcdav3a_armv7l/_deps"
cores=8 ./buildall.sh --arch arm64 mpv
MPV_ANDROID_NATIVE_ONLY=1 cores=8 ./buildall.sh -n
```

`signals/signals.c` is not part of that: `python scripts/build_signals.py` compiles it on Windows or Linux with the
NDK the lock names, straight into `app/src/main/jniLibs` (two files of 2 to 3 KB, kept in Git; `--check` compares
them with a new build, as `scripts/check.py` does where that NDK is installed).

Prepare Media3 from its verified archive and overlay, then import both ABIs. On this project's machine the
Media3 tree lives in WSL beside the producer (`bash scripts/media3/wsl-setup.sh <producer>` prepares
`~/ysc/media3/tree` with its own JDK and the producer's SDK and NDK, and prints the `--readelf` path):

```sh
python3 scripts/prepare_media.py --destination /path/to/media
python3 scripts/sync_media3_native.py --producer /path/to/new-producer   --media /path/to/media --readelf /path/to/ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf   --backup /path/to/new-private-backup
```

The import verifies ELF ABI, SONAME, shared dependencies, MPV JNI exports and
16 KiB segment alignment before replacing files, and backs up existing libraries. It also
holds each source of the producer against `sources.lock.json`: the commit with the patch on it and
nothing else (but what mpv's own build writes into its `meson.build`), and writes both into the tree.
An import from a producer prepared with another lock, or changed by hand, stops.
Then run `python scripts/build_media3.py` (from Windows it hands the build to WSL when
`media3.dir` in ignored `local.properties` names the tree there; `docs/build.md`): the app
reads Media3 as packages built from that directory, with the libraries inside them, so an
import reaches the app only through a new run (`scripts/release.py check` refuses packages
older than the libraries, and a tree whose libraries or Media3 source are not what the two
`sources.lock.json` name: after a changed lock, build and import again). FFmpeg is packaged once as `libffmpeg.so`; the app's FFmpeg JNI
renderer and MPV share this library. Do not mix it with the former split libraries.

## FFmpeg and FongMi's changes

FFmpeg comes from the official repository at a point release (`n9.0.3`), with `ffmpeg.patch` on
top: the 18 commits of FongMi/FFmpeg `release-9.0-fongmi` (at `bdf17191`: AV3A, AVS3, Dolby
Vision, MMT/TLV, HLS ad removal, TS segments disguised as pictures, DASH and HLS changes), each
with its author, date and message. Its nineteenth, the wavdec BEXT fix, is in 9.0.3 already. The
last commit of the file is ours: a freed address in his HLS code (`look the segment up again after
the probe`).
Until 2026-12-21 the lock named that branch itself; it had stopped at the official code of
2026-10-31 and does not follow the point releases. `prepare.py` applies the file as one patch.

To take a later point release, turn the file back into commits, move them and export them again:

```sh
git clone --filter=blob:none https://github.com/FFmpeg/FFmpeg.git && cd FFmpeg
git checkout -b fongmi n9.0.3 && git am --keep-cr /path/to/YingShiCang/scripts/native/ffmpeg.patch
git rebase --onto n9.0.4 n9.0.3        # read both sides of every conflict
git -c core.abbrev=10 format-patch --no-renames --binary --no-signature --zero-commit \
  --stdout n9.0.4..HEAD > /path/to/YingShiCang/scripts/native/ffmpeg.patch
```

Then write the new commit and the file's SHA-256 (`patchSha256`) into `sources.lock.json`, run
`prepare.py` into a new directory and compare its FFmpeg tree with the rebased branch
(`git add -A && git write-tree` against `git rev-parse HEAD^{tree}`): they must be equal.

Check the merge on a desktop build before the Android build (about 2,900 of FFmpeg's FATE tests
need no samples; `make -k fate`, a few minutes), best with `--toolchain=gcc-asan`, and play a
few HLS and DASH addresses, live ones too, with it, HLS also with `-http_persistent 0
-http_multiple 1`: MPV sets both, because its requests go through curl and not through FFmpeg's
own HTTP client (Exo's go through OkHttp). FongMi's own tests are among them
(`fate-hls_playlist`, `-hls_ad_detect`, `-hls_ad_probe`, `-hls_timestamp`, `-dash`, `-dovi-rpu`,
`-h2645-parse`, `-libavcodec-ttml`). Two fail on his branch as well and say nothing about a
merge: `fate-mmtp` (the table it feeds is shorter than it declares) and `fate-source` (the
bundled AVS3 audio library has no FFmpeg licence headers).

Successful compilation establishes build compatibility. Device decoder-path,
seek, repeated open/close, long-playback, HDR and audio tests are separate gates.
Do not use an ARM translation emulator as proof of physical ARM TV stability.

## Building on GitHub

`.github/workflows/native.yml` runs the same steps on Ubuntu when started by hand from the Actions
page (one to two hours): it prepares the locked sources, builds both ABIs,
prepares Media3 and imports the result with `sync_media3_native.py`. The `media3-native` artifact
(kept 30 days) holds the files the import writes under `libraries/` plus `native-build.json`.
To use it, back up the same folders of the local Media3 checkout (`decoder_ffmpeg/src/main/jniLibs`,
`ffmpeg/include`, `renderer-sdk`, `resources`, `mpvplayer/src/main/jniLibs`), then copy the
artifact's `libraries/` over it and run `python scripts/build_media3.py`. A green run proves the build only; device gates above still apply.
