<p align="center">
  <img src="docs/images/banner.svg" alt="影视仓 YingShiCang：为电视和盒子遥控设计的 Android 影视播放器，兼容 TVBox 配置" width="100%">
</p>

<p align="center">
  <a href="https://github.com/LuckyWDGS/YingShiCang/releases/latest"><img src="https://img.shields.io/github/v/release/LuckyWDGS/YingShiCang?label=%E6%9C%80%E6%96%B0%E7%89%88&color=56E0C2&labelColor=10202C" alt="最新版"></a>
  <a href="https://github.com/LuckyWDGS/YingShiCang/releases"><img src="https://img.shields.io/github/downloads/LuckyWDGS/YingShiCang/total?label=%E4%B8%8B%E8%BD%BD&color=56E0C2&labelColor=10202C" alt="下载量"></a>
  <a href="https://github.com/LuckyWDGS/YingShiCang/stargazers"><img src="https://img.shields.io/github/stars/LuckyWDGS/YingShiCang?label=Star&color=56E0C2&labelColor=10202C" alt="Star"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-56E0C2?labelColor=10202C&logo=android&logoColor=white" alt="Android 7.0+">
  <a href="LICENSE.md"><img src="https://img.shields.io/badge/License-GPLv3-56E0C2?labelColor=10202C" alt="GPLv3"></a>
</p>

<p align="center">
  <b>影视仓（YingShiCang）</b>是一款为电视和电视盒子遥控器操作设计的 Android 影视播放器。<br>
  兼容 TVBox 配置，内置点播、直播、弹幕、网盘播放、DLNA 投屏和局域网配置，免费、开源。<br>
  <sub>An Android TV / TV box media player built for the remote control. TVBox-compatible. <a href="#english">English</a></sub>
</p>

<p align="center">
  <a href="https://github.com/LuckyWDGS/YingShiCang/releases/latest"><b>⬇ 下载最新版</b></a>
  　·　<a href="#快速上手">快速上手</a>
  　·　<a href="#功能">功能</a>
  　·　<a href="#最近更新">最近更新</a>
  　·　<a href="#常见问题">常见问题</a>
  　·　<a href="#问题与反馈">反馈</a>
  　·　<a href="#从源码构建">构建</a>
  　·　<a href="#支持作者">支持作者</a>
</p>

<p align="center">
  <img src="docs/images/home.jpg" alt="影视仓电视版主页：九个分类入口、快捷按钮和五列海报卡片" width="100%">
</p>
<p align="center"><sub>电视版主页。界面为实际截图，海报和片名已换成虚构的示例。</sub></p>

## 特点

| 🎮 遥控器优先 | 🔎 多片源聚合 | ▶️ 双播放内核 |
| --- | --- | --- |
| 黑色影院风格界面，焦点清晰，为方向键和确认键操作设计 | 一次搜索查询配置里的全部片源；电影、电视筛选按各片源自己的分类浏览 | 默认 Exo / Media3，可切换 MPV；失败时自动重试、换线路、换片源 |

| ☁️ 网盘播放 | 📺 直播与投屏 | 📱 局域网配置 |
| --- | --- | --- |
| 夸克、UC、百度、阿里的登录状态一目了然，已登录的线路优先 | 频道分组、节目单、数字键换台；内置 DLNA 接收端 | 手机扫电视上的二维码就能填配置，不用在电视上打字 |

> [!NOTE]
> 影视仓只是播放器，**不包含任何影视内容和片源地址**。使用前需要自己添加一份 TVBox 格式的配置。

## 下载与安装

到 [Releases](https://github.com/LuckyWDGS/YingShiCang/releases/latest) 下载安装包，拷到电视或盒子上安装：

| 安装包 | 适用设备 |
| --- | --- |
| `YingShiCang-<版本>-tv-arm64-v8a.apk` | 大多数电视、盒子（64 位） |
| `YingShiCang-<版本>-tv-armeabi-v7a.apk` | 较老的 32 位电视、盒子 |

- 最低 Android 7.0（API 24）。不确定选哪个时先装 `arm64-v8a`，提示无法安装再换 `armeabi-v7a`。
- Release 提供电视版安装包，手机、平板也可以直接安装使用；手机版界面（`mobile`）目前需要从源码构建。
- 新版本可直接覆盖安装，片源配置、历史、收藏和网盘登录状态都会保留。

## 快速上手

1. **安装**：按上表选一个安装包装到电视或盒子上。
2. **添加片源配置**：在主页按「配置」，填入你自己的 TVBox 配置地址；或者按「推送」，用手机扫电视上的二维码（电脑在浏览器里打开页面上的地址），在网页里填写，保存后电视自动切换到新配置。
3. **开始看**：主页上方是九个分类入口，下面是历史和推荐；按「搜索」可以在全部片源里找片，支持拼音首字母。

<p align="center">
  <img src="docs/images/config-center-desktop.png" alt="局域网配置中心（电脑浏览器）" width="66%">
  &nbsp;
  <img src="docs/images/config-center-phone.png" alt="局域网配置中心（手机浏览器）" width="22%">
</p>
<p align="center"><sub>局域网配置中心在电脑和手机浏览器里的样子（示例数据）。无需配对码。</sub></p>

## 功能

### 首页与发现

- 九个一级入口：主页、热播电影、热播剧集、热播综艺、电影筛选、电视筛选、电影榜单、电视剧榜单、短剧漫剧。
- 观看历史直接排在首页网格里，用遥控器上下翻看；从播放页返回时焦点回到刚看的那张卡片。
- 电影筛选、电视筛选会查询当前配置里的全部片源，只列出片源用得上的筛选项；选到没有内容的组合会自动退回之前的筛选。
- 电影筛选、电视筛选、短剧漫剧会记住上次选的筛选，重新开机后也接着用；上次的选择暂时没有内容时先显示全部。
- 在主页按菜单键打开站源列表，选中一个站源可以「打开站源」，进它自己的页面看分类、文件夹和配置卡片，也可以「设为主页源」。
- 短剧漫剧独立分类，支持 AI 漫剧、AI 短剧及片源声明的细分题材和“最新”排序。
- **追剧提醒**：定期检查收藏和最近 30 天看过的剧集，有新集数时在卡片上标记“有更新”，出了新的一季时标记“新出第2季”，并在首页提示一次（设置 → 追剧提醒）。

### 搜索与详情

- 多片源聚合搜索，结果按相关度排序，分页逐步加载；输入时实时联想。
- 支持拼音首字母搜索，例如输入 `xcjc` 会同时搜索“乡村警察”等候选片名。
- 从卡片进入时自动按片名和年份匹配同一部作品，排除无关结果。
- 详情页固定预览、信息、线路区，剧集网格独立滚动；超过 50 集的线路按 30 集一段分段显示。
- 电视版自动选用片源提供的最高清晰度；明确失效的资源会被暂时过滤，连续失败的片源会暂停 30 分钟再试。

### 播放

- 默认 Exo / Media3 内核，可手动切换 MPV；硬解支持不了的格式自动用软解，也可以在播放时的「更多」里切换硬解 / 软解。
- 播放失败时自动重试、换线路，最后换片源；手动选定的线路不会被自动换走。沿用上次看的线路和集数。
- 全屏控制条常用入口：字幕、弹幕、音轨、画面比例，其余功能在“更多”菜单。字幕默认自动显示。
- 弹幕开启后切换剧集会自动加载，优先使用片源自带的弹幕，加载失败时自动重试。弹幕不对时，在“更多 › 换弹幕”里换一条或改搜索词，后面几集会跟着用你选的那一部。
- 触屏设备上长按画面右侧 2 倍速快进、左侧倒放。
- 播放错误以中文提示，网络错误显示具体的 HTTP 状态码。

<p align="center"><img src="docs/images/playback-flow.svg" alt="点播流程：打开影片、排列线路、选中剧集、开始播放；失败时重试、换线路、换片源" width="100%"></p>

### 网盘

- 设置 › 片源 › 网盘登录 列出夸克、UC、百度、阿里四个网盘各自是否已登录；按确认键可以直接打开片源插件的登录窗口扫码（需要当前配置的片源插件带有「我的云盘」）。
- 已扫码登录的网盘线路优先，线路标签上会显示 ✓。
- 网盘线路因为没有登录而播不了时，屏幕上会写明是哪个网盘没登录、去哪里登录；网盘容量不足时也会说清楚。

### 直播与投屏

- 直播：频道分组、节目单（EPG）、数字键直接换台；线路失败时自动依次尝试其他线路，遥控器左右键切换线路。
- 投屏：内置 DLNA 接收端，可从手机投屏到电视。

### 设置与更新

<p align="center">
  <img src="docs/images/settings.png" alt="影视仓电视版设置：左边分页，中间设置项，右边说明面板" width="100%">
</p>
<p align="center"><sub>电视版设置（实际截图）：左边分页，中间设置项，右边说明当前这一项是做什么的。</sub></p>

- 设置分为「片源、播放、弹幕、通用、关于与更新」五个分页，右侧面板说明每一项的作用和可选值。
- 应用内更新以本仓库的最新 Release 为准：3.6.11 起先问发布者的更新镜像（同一个 Release 的副本），连不上再问 GitHub。有新版本时主页「设置」后面会出现一个更新图标，点它自动开始下载；也可以在 设置 › 关于与更新 › 版本更新 先看更新内容。下载后校验版本、大小、SHA-256 和签名，再交给系统安装。
- 设置 › 日志上传与诊断 可上传脱敏的运行日志和设备信息（含片源数量和配置识别码），不含账号、Cookie、播放地址和片名，便于排查问题。上传（包括应用崩溃等情况下的自动上传）会附上正在使用的配置地址，方便作者测试和修复；带口令的、IP 的、指向家里网络的地址不会附上（接收服务需自行部署，见[部署说明](docs/日志上传-阿里云OSS部署.md)）。

## 最近更新

**3.9.0**
- **新一季提醒** 追的剧出了新的一季，主页会提示一次，历史和收藏的海报上写着「新出第2季」。
- **选季** 短剧漫剧的详情页多了一排「第1季 第2季 …」，按确定直接换季，每季各记各的进度；看完最后一集自动接着放下一季。
- **换弹幕** 播放时打开「更多 → 换弹幕」，可以挑别的弹幕；填过弹幕搜索接口的还能改搜索词。选过的节目，后面几集接着用。
- **打开站源** 在主页的片源列表里按确定会先问一下：「打开站源」进入这个片源自己的分类和配置，「设为主页源」才是换主页的片源。
- **播完本集停** 播放时打开「更多 → 播完本集停」，这一集放完就停下，不再自动放下一集；只管当前这一集。
- **换配置接着看** 换了配置后打开以前看过的片，会问要不要从上次看到的那一集、那个时间接着看。
- **手机遥控** 在主页按「推送」，用手机扫码，点最左边的「遥控」，能看到电视在放什么，还能暂停、上一集、下一集、退出播放。
- **上个频道** 直播的控制条里多了「上个频道」，按一下回到刚才看的台，再按一下换回来。
- **历史** 打开历史，白框直接在最近看的那部上，再按确定就接着看。
- **误按下集** 不小心按了下集，按上集或在选集里点回去，会接着原来的位置放。
- **控制条** 在「下集」上按左键直接到「更多」，在「更多」上按右键回到「下集」。
- **短剧** 你的片源里有短剧分类时，电视筛选的「类型」选「电视剧」，「形式」里就能单挑「短剧」。
- **自动弹幕** 片名、季或集数对不上时不再随便显示一条；没有自动出来的，可以在「更多 → 换弹幕」里自己挑。
- **回看** 频道不支持回看会直接说明；看回看时，正在播的节目写着「回到直播」。
- **网页解析** 解析不出地址的线路少等十几秒就换。
- **搜索** 看片时不再在后台继续启动搜索用的片源插件。
- **筛选记忆** 短剧漫剧、电影筛选和电视筛选记住上次的选择，重新开机也在。
- **哔哩哔哩** 搜索时最后才问，结果排在最后，自动换片源时也最后才试。
- **收藏** 收藏的海报上写着看到第几集、看到哪里，有更新的排在最前面。
- **打不开的影片** 退回上一页后，底部会写清片名和原因，提示停留更久，来得及看清。
- **换片源** 自己选的片源打不开时，页面留着，可以接着选别的，也能选回刚才那个。
- **网盘** 没登录时写明去哪里登录，网盘容量不足也会直接说；设置里分开写明几个已登录、几个可能失效。
- **坏线路** 服务器明确拒绝的地址不再反复问，换线更快。
- **大配置** 有上千个片源的配置，打开片源列表不再卡住。
- **换线路** 新线路没有正在看的那一集时，不再把看到的时间套到另一集上。
- **同名短剧** 短剧漫剧里两部名字一样的剧，各有各的历史卡片、集数和片头片尾，不再互相顶掉。以前已经被顶掉的找不回来。
- **换片源** 换了片源却没播成时，原来那张历史卡片不再消失。
- **搜索** 打开影片再返回，已经找到的片源不再变少。
- **自动换片源** 换到的片源也打不开时会接着试后面的，不再直接退出；年份对不上的翻拍版不会换过去。
- **硬解 / 软解** 播放时「更多」里的按钮按下立刻生效；打开「视频软解」后，影片一开始就用软解。以前开过这个开关但没感觉的，更新后会真的用上，画面不流畅就把它关掉；「音频软解」也一样。
- **后台播放** 关闭后台播放时，按主页键离开，不会再在后台自己放起来。
- **更新提醒** 已经打开看过的新集数，不会再提醒一次。
- **第一次使用** 还没添加配置时，搜索和短剧漫剧会提示先添加配置，不再说没有片源。
- **观看记录** 无痕模式下看片不再删掉原来的记录；清空历史、恢复备份之前会先问一句。
- **更换配置** 新配置加载失败时退回原来那份；恢复备份中途出错不会丢数据。

**3.8.1**
- 用 MPV 播放时，停片、换集、换台不再等 MPV 回答。以前在个别电视和盒子上，MPV 没有反应时整个应用会跟着卡住，甚至被系统关掉。
- MPV 5 秒没有反应时，自动改用 Exo 从原来的位置接着放，并提示「MPV 没有反应，先用 Exo 播放」；MPV 恢复后，下一部又用回 MPV，你的设置不变。
- 修复「渲染方式」选 Texture 时，MPV 只有声音没有画面的问题；按主页键离开再回来，画面也正常。
- MPV 没有反应时，诊断日志会记下它停在哪里，方便查找原因。

**3.8.0**
- 筛选：在已打开的分类上按确认键直接进入筛选，选中后自动收起；菜单键在海报列表深处也能打开和收起；选中的选项更醒目，电视筛选只列出当前类型用得上的「形式」。
- 详情页：只有一条线路时不再单独占一行，选集显示得更多；播放失败后再按一次这一集就会重试；修复几种一直转圈、按选集也没有反应的情况。
- 连载剧更新以后，换片源或从搜索页打开，都能接着看新的那一集，不再停在旧的集数；查找其他片源时选了别的集数，换过去也不再跳回原来那一集。
- 更换配置：搜索途中或搜完以后更换，会自动在新配置里重新搜索；播放途中更换，播放进度、收藏和观看记录不再出错。
- 主页左右键按到一行的尽头，不再跳到上面的分类标签；从海报列表深处长按上键回到标签后，海报不再一直不加载。
- 用手指点设置里的「上传日志」和测速，马上有反应；上传会显示进度和结果，失败时说明原因。

更早版本的更新说明见各版本的 [Release](https://github.com/LuckyWDGS/YingShiCang/releases) 正文。

## 常见问题

<details>
<summary><b>打开后没有内容，或者提示还没有添加片源配置？</b></summary>

影视仓不带任何片源。按[快速上手](#快速上手)第 2 步添加一份你自己的 TVBox 配置后，各个分类和搜索才会有内容。
</details>

<details>
<summary><b>两个安装包装哪个？手机、平板能用吗？</b></summary>

先装 `arm64-v8a`，提示无法安装再换 `armeabi-v7a`。手机和平板可以直接安装电视版；专门的手机版界面目前需要从源码构建。
</details>

<details>
<summary><b>怎么更新？更新会丢数据吗？</b></summary>

有新版本时主页「设置」后面会出现更新图标，点它即可；也可以下载新的安装包直接覆盖安装。片源配置、历史、收藏和网盘登录状态都会保留。
</details>

<details>
<summary><b>网盘线路播不了？</b></summary>

到 设置 › 片源 › 网盘登录 看对应网盘是否已登录，没登录就在那里按确认键打开登录窗口扫码。这个窗口由片源插件提供，需要当前配置的插件带有「我的云盘」。
</details>

<details>
<summary><b>某个片子播不出来或者很卡？</b></summary>

应用会先自动重试、换线路、换片源。仍然不行时，可以手动换一条线路，或到 设置 › 播放 › 播放引擎 换成 MPV 再试（Exo 更稳定，MPV 能播更多格式）。
</details>

<details>
<summary><b>启动后提示「已暂停加载配置」？</b></summary>

应用连续两次启动后都很快异常退出时，会暂停自动加载当前配置，通常是配置里的片源插件和这台设备不兼容。可以选「重新加载」再试一次，或者「更换配置」。
</details>

## 问题与反馈

- **使用上的疑问**（怎么配置、某个功能在哪里、某个片源播不了等）：到[讨论区的 Q&A](https://github.com/LuckyWDGS/YingShiCang/discussions/categories/q-a) 提问，别人遇到同样的问题也能查到答案。
- **闪退或功能异常**：提交 [Issue](https://github.com/LuckyWDGS/YingShiCang/issues/new)，写明设备型号、应用版本和操作步骤。先在 设置 › 日志上传与诊断 上传一次日志，并附上该页显示的「本机设备 ID」，排查会快很多。上传时会自动附上正在用的配置地址，方便查接口的问题；带口令的、IP 的、指向家里网络的地址不会附上。
- **想法和建议**：发到讨论区的 [Ideas](https://github.com/LuckyWDGS/YingShiCang/discussions/categories/ideas)。

提问和提交 Issue 需要登录 GitHub 账号。

## 从源码构建

<p align="center"><img src="docs/images/architecture.svg" alt="模块结构：界面、内容、播放、外部服务" width="100%"></p>

| 目录 | 内容 |
| --- | --- |
| `app` | 应用本体；`leanback` 为电视版，`mobile` 为手机版，`main` 为共用代码 |
| `catvod` / `quickjs` / `chaquo` | Java、JavaScript、Python 片源插件的运行环境 |
| `scripts` | 依赖准备、统一检查、模拟器验证、发版脚本和清单生成 |
| `service` | 日志接收服务；更新镜像的同步脚本（把 GitHub Release 复制到 Cloudflare R2） |
| `docs` | 构建、发版与部署文档 |

需要 JDK 21、Python 3.10 和 Android SDK（compileSdk 37）。Media3 先单独打成包，应用再引用这些包：

```bash
python scripts/prepare_media.py      # 下载并校验 Media3 源码（版本见 scripts/media3/sources.lock.json）和本项目补丁
python scripts/build_media3.py       # 把 Media3 打成本地包（local.properties 里的 media3.dir / media3.repo）
python scripts/check.py              # JVM 测试、手机版编译、服务端和发版脚本测试
./gradlew :app:assembleLeanbackDebug # 电视版调试包
```

MPV / FFmpeg 原生库需要另外编译并导入，正式包还需要配置签名。环境配置、模拟器验证、签名和发版流程见[构建说明](docs/build.md)；原生播放器的重编步骤见 [scripts/native/README.md](scripts/native/README.md)。

## 文档

- [构建说明](docs/build.md)：环境、测试、签名、发版与应用内更新
- [开发记录](docs/开发记录.md)：每个版本的改动细节、验证情况和尚未解决的问题
- [日志上传：阿里云 Function Compute + OSS 部署](docs/日志上传-阿里云OSS部署.md)
- [更新镜像（Cloudflare R2）](service/update_mirror/README.md)
- [原生播放器重编](scripts/native/README.md)

## 支持作者

影视仓由个人利用业余时间开发和维护，免费、开源。制作不易，如果它对你有帮助，欢迎点一个 ⭐ Star，或者扫码赞助，给孩子添点奶粉钱。金额随意，全凭自愿，不赞助也不影响任何功能。感谢每一位支持的朋友。

<table align="center">
  <tr>
    <td align="center"><img src="docs/images/donate-alipay.jpg" alt="支付宝收款码" height="330"><br>支付宝</td>
    <td align="center"><img src="docs/images/donate-wechat.jpg" alt="微信支付收款码" height="330"><br>微信支付</td>
  </tr>
</table>

## 致谢与许可

基于 [FongMi/TV](https://github.com/FongMi/TV) 和 [AndroidX Media3](https://github.com/androidx/media) 构建，遵循 [GPLv3 许可证](LICENSE.md)。`app/libs` 中的 forcetech、hook、jianpian、thunder、tvbus 预编译包源码见 [FongMi/TV](https://github.com/FongMi/TV) 同名目录。

本仓库不包含任何影视内容或片源地址；签名密钥、本机配置、测试输出和 APK 不纳入源码仓库。

## English

**YingShiCang (影视仓)** is a free, open-source Android media player for smart TVs and TV boxes, designed to be driven entirely with a remote control (D-pad). It is based on [FongMi/TV](https://github.com/FongMi/TV) and loads TVBox-compatible source configurations.

- **Browse and search**: nine home categories, aggregated search across every source in the configuration, pinyin-initial search, watch history and new-episode reminders.
- **Playback**: ExoPlayer (AndroidX Media3) by default with MPV as an alternative; automatic retry, line and source fallback; subtitles, audio tracks and danmaku (bullet comments).
- **More**: live TV with EPG, a built-in DLNA renderer for casting from a phone, cloud-drive lines, in-app updates, and a LAN web page for entering a configuration from a phone or computer.
- **Requirements**: Android 7.0 (API 24) or later; `arm64-v8a` and `armeabi-v7a` packages are published under [Releases](https://github.com/LuckyWDGS/YingShiCang/releases/latest).

The app ships with **no content and no source addresses**; you add your own configuration. The app interface and most of the documentation are in Chinese. Build instructions: [docs/build.md](docs/build.md). License: [GPLv3](LICENSE.md).
