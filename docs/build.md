# 构建与模拟器验证

## 环境

- JDK 21、Python 3.10、Android SDK（platform android-37.0、build-tools 36.0.0）、网络可访问 Gradle／Maven／Chaquopy。构建工具是 Gradle 9.9.3（随仓库的 wrapper）和 Android Gradle Plugin 9.5.3（2026-12-06 起；此前是 9.1.0 和 9.0.1，被 Media3 源码的构建逻辑卡住）。
- 设置 `JAVA_HOME`、`ANDROID_HOME`、`PYTHON_BUILD`，或复制 `local.properties.example` 为未跟踪的 `local.properties` 填本机路径。
- **Media3 在 WSL 里打包（2026-12-06 起）。** 应用不再把 Media3 源码并进自己的构建，而是读一个本地 Maven 目录里的包 `androidx.media3:media3-*:1.11.1-ysc`（原生库在包里），所以应用这边的 Android Gradle Plugin 和 Gradle 可以单独升级。打包用的工具和源码都放在 WSL（Ubuntu 24.04）自己的文件系统里，和原生库的编译在一处：`~/ysc/media3/` 下有 `jdk-21`（Eclipse Temurin，校验过 SHA-256）、`android-sdk`（从原生库构建目录拷来的 platform、build-tools 和同一个 NDK）、`tree`（Media3 目录）。不装系统级的东西，不需要 root。
  - 第一次：在 WSL 里运行 `bash scripts/media3/wsl-setup.sh <原生库构建目录>`（即 [native 构建说明](../scripts/native/README.md) 里的 producer）。它装好上面三样；Media3 目录由 `scripts/prepare_media.py` 准备：经过 SHA-256 校验的官方 Media3 1.11.1 源码加本项目的 FongMi 合并补丁，已有目录不会被覆盖。
  - 原生库：按 native 构建说明编译双 ARM ABI，用 `scripts/sync_media3_native.py` 校验并导入 `~/ysc/media3/tree`（`wsl-setup.sh` 结束时会打印 `--readelf` 要用的路径）。也可在 GitHub 的 Actions 页手动运行 [.github/workflows/native.yml](../.github/workflows/native.yml)，产物 `media3-native` 覆盖到 Media3 目录前先备份同名目录。
  - Windows 这边在未跟踪的 `local.properties` 里写 `media3.dir=//wsl.localhost/Ubuntu-24.04/home/<用户>/ysc/media3/tree` 和 `media3.repo=<放包的目录>`（不写 `media3.repo` 时是检出目录下的 `.dependencies/media3-repo`；工作树各有各的 `local.properties`，要共用一份包就写绝对路径）。
  - 打包：在 Windows 运行 `python scripts/build_media3.py`。`media3.dir` 指向 WSL 时，它把构建交给 WSL 里的 `scripts/media3/wsl-build.sh`，用 Media3 自带的 Gradle 构建，再把各模块的 AAR 按 Maven 仓库的格式写进 `media3.repo`（整个目录替换）。第一次要十几分钟（下载 Gradle 和依赖），之后几分钟。**导入原生库或改动 Media3 目录之后必须重新运行**，否则应用拿到的还是旧包；`python scripts/build_media3.py --check` 会说包和目录是否一致，`scripts/release.py check` 也会核对，并拒绝没有原生库的包。没有这个目录时应用的 Gradle 一开始就报错并提示运行它。
  - 不用 WSL 也行：`media3.dir` 指向本机一个准备好的目录时，`build_media3.py` 就在本机用同样的方式构建（GitHub 的检查就是这样做的）。
- 当前 MPV/FFmpeg 使用 NDK 30.0.16248370；其他原生模块还可能需要 NDK 28.2.13676358 和 CMake。不要把旧版分拆 FFmpeg 库与新版 `libffmpeg.so` 混装。

```powershell
python scripts/check.py --with-apks
```

统一入口会运行 JVM 回归（TV 应用、catvod 和 quickjs 模块）、mobile 编译、接口版本检查（代码里调用了 Android 7 没有的系统接口就算失败，即 lint 的 `NewApi`；正式打包时同样会查，查到就停），`service`、`service/aliyun_fc`、`service/update_mirror` 三组服务端测试和 `scripts` 里发版脚本的测试，并核对 `AGENTS.md` 没有超过 32 KiB（Codex 只读前 32 KiB，超出的部分不提示直接丢掉）。加 `--offline` 可只用已缓存的 Gradle 依赖；不加 `--with-apks` 时不打包 APK。也可分别执行：

```powershell
.\gradlew.bat :app:testLeanbackDebugUnitTest :app:assembleLeanbackDebug :app:assembleMobileDebug --console=plain
python -m unittest discover -s service -v
python -m unittest discover -s service/aliyun_fc -v
python -m unittest discover -s service/update_mirror -v
python -m unittest discover -s scripts -v
```

**GitHub 自动检查（CI）**：[.github/workflows/check.yml](../.github/workflows/check.yml) 在推送到 `main` 和每个拉取请求（PR）时，于 GitHub 的 Ubuntu 机器上装 JDK 21、Python 3.10、Android platform 37 和 build-tools 36.0.0，用 `prepare_media.py` 准备 Media3 源码（放在检出目录之外，并缓存）。只经过 `prepare_media.py`、没导入原生库的 Media3 目录缺少 `decoder_ffmpeg` 的 `native-dependencies.properties`，Media3 的 Gradle 无法完成配置；CI 会写一个只含 `android.ndk.version` 的占位文件代替，再用 `build_media3.py` 打出 Media3 包（同样缓存，`--check` 通过时跳过构建；包里没有原生库），然后运行 `python scripts/check.py`。失败时，Gradle 的「What went wrong」和失败的测试会写进检查注释，不登录也能看到。只改 `.md` 或 `docs/` 的 PR 也会有一次检查（`main` 要求它通过），但只核对 `AGENTS.md` 的大小，跳过构建和测试；直接推到 `main` 的纯文档提交不运行。也可在 GitHub 的 Actions 页手动运行。它不用任何密钥，不签名、不打包 APK、不编译 MPV/FFmpeg 原生库，也不碰设备，所以播放和界面仍要在雷电上实测。失败时测试报告作为 `test-reports` 附件保留 7 天。

输出在 `app/build/outputs/apk/{leanback,mobile}/debug/`。两个 UI 构建目前使用相同包名，不应同机同时安装；切换测试安装覆盖前保存所需测试数据。

模拟器原生 x86_64 回归：

```powershell
.\gradlew.bat -PtestAbi=x86_64 :app:assembleLeanbackDebug
python scripts/emulator.py install -r app/build/outputs/apk/leanback/debug/app-leanback-x86_64-debug.apk
python scripts/emulator.py shell am start -n com.yingshicang.player/com.fongmi.android.tv.ui.activity.HomeActivity
python scripts/ui.py
```

`scripts/emulator.py` 同时检查 serial 前缀与 `ro.kernel.qemu=1`，拒绝操作实体机。默认端口 5580。ARM-only Spider 插件不一定支持 x86_64，必须将这类兼容失败与应用错误分开记录。

## 签名与发版

![发版与应用内更新流程](images/update-flow.svg)

Debug 仅用于测试。Release 从 `YSC_KEYSTORE/YSC_KEY_ALIAS/YSC_STORE_PASSWORD/YSC_KEY_PASSWORD` 环境变量或 `ysc.*` 本地配置读取签名；配置缺失时不能将未签名包当正式版本发布。

发版用 `scripts/release.py`（2026-12-05 起），版本号取自 `app/build.gradle`，先在那里和 README「最近更新」、`AGENTS.md` 里改成新版本并提交：

```powershell
python scripts/release.py check      # 只检查：签名、日志接收地址、更新镜像地址、Media3 包、文档里的版本号、版本是否已发布
python scripts/release.py build      # 检查后构建正式包，产物放进 Release/<版本>/
python scripts/release.py publish    # 把 Release/<版本>/ 发布到 GitHub，再同步更新镜像
```

- `check` 和 `build` 还会核对 Media3 包：没生成过、生成之后 Media3 目录或原生库又变了、或者目录里根本没有导入原生库，都会停下并说明（先运行 `python scripts/build_media3.py`）。Media3 目录本身和两份锁定（`scripts/media3/sources.lock.json`、`scripts/native/sources.lock.json`，含各个补丁）不一致时也会停下：改了锁定，要先按新锁定编译、重新导入原生库，或用 `prepare_media.py` 另备一份目录，再重新打包。`build_media3.py` 遇到这种情况只提醒，不拦。
- `check` 和 `build` 缺任何一项都会列出来并停下，不会像以前那样悄悄打出一个只连 GitHub、或没有日志接收地址的包。签名、两个地址取自本检出或主检出里未跟踪的 `local.properties` 和 `r2-mirror.properties`（工作树里没有这两个文件时用主检出的），通过环境变量和 `-P` 交给 Gradle，不会打印。
- `build` 构建完会在两个安装包的代码里找更新镜像地址和日志接收地址，找不到就报错；然后把安装包按发布文件名复制到主检出的 `Release/<版本>/`，把 `mapping.txt` 存到 `Release/<版本>/mapping/`，再运行下面的清单生成器核对签名并生成 `release-manifest.json`。
- `build` 和 `publish` 之间在雷电上安装验证（`python scripts/ldplayer.py start` 最小化启动、不显示在屏幕上，用完 `stop`），把更新说明按[发布说明的写法](发布说明.md)写到 `Release/<版本>/RELEASE_NOTES.md`，打标签 `v<版本>` 并推送。
- `publish` 先核对安装包与清单一致、更新说明里保留了 `ysc-min-version` 和 `ysc-important` 两行且格式正确、远端已有标签、这个版本还没发布过，要求输入版本号确认，然后创建 GitHub Release（标记 Latest）并运行 `r2_sync.py`。

下面是脚本替你执行的各个步骤，需要单独做某一步或排查问题时参考。只构建：

```powershell
.\gradlew.bat :app:assembleLeanbackRelease "-PappVersionCode=130" "-PappVersionName=3.7.4"
```

**安装包里的原生库是压缩存放的**（2026-12-05 起，`app/build.gradle` 的 `useLegacyPackaging`）。3.6.11 的 arm64 包 99 MB 里有 74.6 MB 是未压缩的原生库（MPV、FFmpeg、Python、迅雷等），压缩后约 33 MB，下载量大约减半；代价是系统安装时要把它们解压出来，装好后比原来多占约 30 MB 存储，安装也稍慢。3.6.12 是第一个这样打的包：arm64 52.1 MB、armv7 49.4 MB（3.6.11 是 99.0 MB 和 83.1 MB）；在雷电上覆盖升级 3.6.11 和全新安装都正常，原生库解压出 21 个文件共 71 MB，安装目录 134 MB（同一设备上 3.6.11 是 179 MB，并没有像估算的那样变大，原因没有查）。**存储紧张的盒子和真电视还没有试过。**要对比旧方式，构建时加 `-PstoredNativeLibs`。

应用从 [GitHub 最新正式 Release](https://github.com/LuckyWDGS/YingShiCang/releases/latest) 检查更新，使用 Release 正文作为更新说明。构建带有更新镜像地址时（3.6.11 起），检查、取清单和下载安装包每一步都先问镜像，失败再问 GitHub 官方主机；没有镜像地址的构建只连 GitHub，3.6.2–3.6.10 也只连 GitHub。镜像里放的是 GitHub 自己的版本信息和附件（见[更新镜像](../service/update_mirror/README.md)），所以版本、清单和安装包仍按 GitHub 声明的大小和 SHA-256 校验，安装前核对签名。

镜像地址取自未跟踪的 `r2-mirror.properties` 里的 `r2.publicUrl`（模板 `r2-mirror.example.properties`），或构建时加 `-PupdateMirrorUrl=...`（优先）；同一文件里的密钥只给同步脚本用，不会进入 App。**正式构建前确认主目录有这个文件**，否则打出的包只连 GitHub。自定义更新清单已从 App 移除，`local.properties` 里的 `ysc.updateMirror*`（已停用的旧 VPS 镜像）不再被构建读取。

启动时只在后台检查一次：有新版本时主页快捷按钮一行的末尾（「设置」后面）多出一个只有图标的更新按钮（向下的箭头落进托盘，细线条，底色和焦点框与其他快捷按钮相同），没有新版本时不显示；点它弹出更新窗口并自动开始下载，按返回或「取消」即停止（3.6.7 是「设置」按钮后面的「新版本」标签，3.6.8 起改为独立图标，3.6.10 到 3.7.8 是圆环里一个向上的箭头）。第一次发现该版本时屏幕底部提示一次「发现新版本 X，按主页的「更新」即可更新」。设置页仍直接停在「关于与更新」并聚焦「版本更新」，这一行显示当前版本和带新版本号的标签，点它检查并弹出同一个更新窗口，需要再按「下载并安装」。只有 Release 声明的 `ysc-min-version` 高于本机版本时，启动才直接弹出更新窗口。

以上命令对应当前本地源码 3.7.4 / code130；以后每次发版继续递增 `versionCode` 和 `versionName`，沿用相同正式签名。Gradle 构建不会生成 GitHub 聚合清单；将已签名的两个 TV APK 放进新的发布目录，再运行生成器：

```powershell
New-Item -ItemType Directory -Path Release/3.7.4
Copy-Item -LiteralPath app/build/outputs/apk/leanback/release/leanback-arm64_v8a.apk -Destination Release/3.7.4/YingShiCang-3.7.4-tv-arm64-v8a.apk
Copy-Item -LiteralPath app/build/outputs/apk/leanback/release/leanback-armeabi_v7a.apk -Destination Release/3.7.4/YingShiCang-3.7.4-tv-armeabi-v7a.apk
python scripts/github_release_manifest.py --arm64 Release/3.7.4/YingShiCang-3.7.4-tv-arm64-v8a.apk --armv7 Release/3.7.4/YingShiCang-3.7.4-tv-armeabi-v7a.apk --output Release/3.7.4/release-manifest.json
```

生成器需要 Python 3.10+、Java 和 Android SDK build-tools。默认从 `ANDROID_HOME` / `ANDROID_SDK_ROOT` 选择最新稳定 build-tools，从 `JAVA_HOME` / `PATH` 找 Java；可用 `--sdk` 或 `--aapt`、`--apksigner-jar`、`--java` 显式指定工具。它实际检查包名、两个 TV 架构、正式签名及非 debug、相同版本与最低系统要求，读取真实大小和 SHA-256，只生成本地清单。默认拒绝覆盖已有清单；仅重新生成尚未发布的本地清单时使用 `--overwrite`。APK 在生成清单后不得修改或改名。

GitHub 发版流程：

1. 新建草稿 Release，标签使用与 APK `versionName` 对应的 `v版本号`，例如 `v3.7.4`，不要添加 alpha 等后缀。Release 正文填写本版更新内容，App 直接使用正文显示更新说明。
2. 上传上述两个 APK 和 **release-manifest.json**。不能只上传 APK，也不能上传旧单包格式的清单。清单读取附件的实际文件名，不要求固定 APK 名称。
3. 等全部附件上传完成后，发布为正式版本，并标记 **Latest**。不要勾选预发布。已发布附件保持不变；修复安装包时递增版本重新发版。
4. 发布后立即把这个版本复制到更新镜像：`python service/update_mirror/r2_sync.py`。它核对每个文件与 GitHub 声明的大小和 SHA-256，再像电视那样从公开地址完整取一遍，最后才更新 `latest.json`；看到「镜像已更新到 vX，公开地址核对通过」才算完成。它说在等 404 过期时不用管，最多几分钟（见[更新镜像](../service/update_mirror/README.md)）。漏掉这一步时，能连上 GitHub 的设备仍会发现新版本（App 会向 GitHub 再确认一次），连不上 GitHub 的设备则一直看不到。

**普通版本与重要版本**：从 3.6.2 起，普通版本启动时不弹窗，只在主页显示更新提示（3.6.2–3.6.6 是「设置」后的下载图标，3.6.7 是「新版本」标签，3.6.8 起是独立的更新图标按钮），设置里的「版本更新」也显示新版本，用户随时手动更新；3.6.1 及以前的版本仍按旧规则在启动时提示一次（选择「暂不更新」后该版本不再提示）。需要强制更新时，在 Release 正文任意位置加入 GitHub 不显示的隐藏标记：

```markdown
<!-- ysc-min-version: 1.3.0 -->
<!-- ysc-important: 旧版本无法播放网盘资源，请更新后继续使用 -->
```

低于 `ysc-min-version` 的设备每次启动都会弹窗，并显示「重要更新」提示（第二行是可选原因，省略时显示默认文案）；弹窗没有「暂不更新」，返回键退出应用。只有下载失败或网络无法下载安装包时才提供「暂时继续使用」，下次启动仍会提示。最低版本不能高于本次 Release 的版本号，否则不生效；它对以后的版本同样有效，例如 1.4 声明最低 1.4、之后 1.5 不再声明时，仍在 1.3 的设备看到 1.5 不会被强制——需要持续强制时，在之后的 Release 正文里继续保留该标记。只有包含此功能的版本（1.4.0 及以后）能识别标记。

所有附件名（包括额外说明文件）只能使用 ASCII 字母、数字、点、下划线、连字符，首字符必须是字母或数字，总长不超过200，且不能含 `..`。附件必须非空、上传完成，单文件不超过300MB；例如可用 `INSTALL.txt`，不要使用中文附件名。

提交代码或 `git push` 本身不会发布 APK。仓库没有自动发布流程；需要按上述流程在 [GitHub Releases](https://github.com/LuckyWDGS/YingShiCang/releases) 发布，也可以用 GitHub CLI：`gh release create v3.7.4 --verify-tag --title "影视仓 3.7.4" --notes-file Release/3.7.4/RELEASE_NOTES.md --latest` 后面加两个 APK 和 `release-manifest.json`。此聚合生成器面向 TV `leanback`，不能用作手机版更新清单。

应用内更新从 1.0.7 起提供（更早的版本需手动安装一次新版）。设备按支持的 ABI 顺序选择附件；发现更高 `versionCode` 才提示更新。用户确认后显示下载进度，核验 APK 的版本、包名、大小、SHA-256、系统要求及当前签名，再由 Android 系统确认安装。Android 8 及以上首次更新可能需要允许此应用安装未知来源，返回应用后继续。

`scripts/publish_manifest.py`（自定义服务的单包版本清单）只对 3.6.1 及以前填了自定义更新地址的设备有用；3.6.2 起 App 不再支持自定义更新地址，只读 GitHub Releases 和发布者自己的更新镜像。

## 本地日志／升级闭环测试

```powershell
python service/receiver.py --storage .codex/session/server-data --artifacts .codex/session/releases
```

模拟器调试包的日志接口可配置 `http://10.0.2.2:8765/logs`；正式日志接口要求 HTTPS。应用更新只连 GitHub 官方主机和构建时写入的更新镜像地址（必须是 HTTPS），不能用本地接收器测试；要测更新流程，用低于最新正式版的版本号打包（例如 `-PappVersionName=3.6.0 -PappVersionCode=113`），它会把最新正式版当作新版本。要测镜像这条路，再加 `-PupdateMirrorUrl=https://...` 指向要测的地址；`-PupdateMirrorUrl=` 留空则这个包只连 GitHub。该接收器是本地验收服务：云端部署需要 HTTPS 入口、短期上传凭据或服务端配对、限流、访问控制与运维配置，不能把本地无认证模式直接暴露到公网。正式日志接收服务见[阿里云部署说明](日志上传-阿里云OSS部署.md)。
