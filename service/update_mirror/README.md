# 更新镜像（Cloudflare R2）

很多国内网络能连上 `api.github.com`（版本检查），却连不上 `github.com`（安装包清单和安装包）。3.6.11 起，App 在检查更新、取清单、下载安装包时，每一步都先问发布者自己的镜像，失败再问 GitHub。镜像是一个绑定了自定义域名的 Cloudflare R2 存储桶，里面只有 GitHub Release 的原样副本：

```
latest.json                          GitHub API 对最新正式版本的回答，逐字节相同
download/<标签>/release-manifest.json
download/<标签>/<安装包>.apk
```

版本信息仍以 GitHub 为准：App 用 `GitHubRelease` 照常校验 `latest.json`，再用其中 GitHub 声明的大小和 SHA-256 校验清单和安装包，安装前还核对签名。镜像只提供文件。

- 镜像回答「没有更新」时，App 会向 GitHub 再确认一次（一个 10 秒内结束的请求），所以忘记同步不会让能连 GitHub 的设备错过新版本。
- 镜像连不上时很快让位：连接 5 秒超时，版本信息和清单各重试一次。旧 VPS 镜像停机后，3.6.1 及更早版本每次检查都要先等 45 秒。
- 镜像下载 20 秒后平均低于 128 KB/s 时改用 GitHub；GitHub 也下不了，再回到镜像按它的速度下完。
- 日志里：`update_download source=mirror|github … kbps=`、`update_mirror_failed release|manifest|download …`、`update_mirror_stale mirror= github=`。

## 一次性设置（Cloudflare 控制台）

1. 域名接入 Cloudflare（免费套餐即可）。
2. 开通 R2，新建存储桶（位置自动，存储类别「标准」）。**这个桶是公开的**，只放安装包和更新清单，不要放日志或其他私有文件。
3. 桶 → 设置 → 自定义域，绑定一个子域名；不要开启 `r2.dev` 公共开发 URL。
4. R2 → 管理 API 令牌 → 创建：权限「对象读和写」，范围只限这个桶。
5. 域名设置：安全性 → 自动程序里的 Bot Fight Mode 保持关闭（App 不是浏览器）；SSL/TLS 的最低 TLS 版本保持默认。

## 本地配置

把 `r2-mirror.example.properties` 复制为主目录下的 `r2-mirror.properties` 并填写（账户 ID、桶名、公开地址、两个密钥）。该文件被 Git 忽略，不要提交，也不要把密钥发到别处。

- 同步脚本读全部五项；先找当前检出，再找主检出（工作树共用主目录那一份）。
- 构建只读其中的 `r2.publicUrl`，写进 `BuildConfig.UPDATE_MIRROR_URL`；密钥不会进入 App。没有这个文件的构建（CI、他人的构建）只连 GitHub。

## 发版后

GitHub 上发布完成后运行：

```bash
python service/update_mirror/r2_sync.py
```

它取 GitHub 最新正式版本，逐个核对并上传清单和安装包（`Release/<版本>/` 里与 GitHub 一致的文件直接用，其余从 GitHub 下载），再像电视那样从公开地址把每个文件完整取一遍，核对大小和 SHA-256（约 100 MB、半分钟），**最后**才写 `latest.json`，读回核对，并清理旧版本（保留最新两个）。重复运行是安全的，已在镜像里的文件会跳过；每个网络请求失败后会自动再试（最多 4 次），本机到 GitHub 的连接时通时断时不用手动重跑。

同步时可能会停下来等几分钟：GitHub 一公开，就可能有设备来镜像取还没传完的安装包，Cloudflare 会把那次「找不到」（404）缓存 3 分钟，这期间文件传好了，取的人得到的仍是 404（App 会改从 GitHub 下载）。脚本认得这种回答，会等它过期（最多 5 分钟）再写 `latest.json`。3.7.8 发布时出现过；旧脚本用 HEAD 核对，HEAD 不经过这个缓存，所以误报了通过。

发布之后又改了 Release 的正文或附件，或者撤回了一个版本，也要再运行一次：镜像回答「有新版本」时 App 不再向 GitHub 确认，镜像上的旧内容会一直发到下一次同步。同名的安装包换过内容时，节点上的旧文件最多还会留一天，脚本会报告大小或 SHA-256 不对、不更新 `latest.json`：到 Cloudflare 控制台清除这个文件的缓存后再运行。

只检查、不写入：

```bash
python service/update_mirror/r2_sync.py --check
```

依次确认密钥和桶可用、公开地址可访问、镜像与 GitHub 是否同一个版本；是同一个版本时，再从公开地址把每个文件完整取一遍核对。脚本只用 Python 标准库。

读取 GitHub 版本信息时，本机有 GitHub 令牌就带上：环境变量 `GH_TOKEN`、`GITHUB_TOKEN`，或已登录的 GitHub CLI（`gh auth token`）。不带令牌的请求和同一出口地址上的其他请求共用每小时的额度，用完后 GitHub 回答 HTTP 403。令牌只发给 `api.github.com`，不会打印；被拒绝（401、403）时自动改为不带令牌再问一次。下载附件不带令牌。

## 旧 VPS 镜像（已停用）

2.0.0–3.6.1 使用过一台自建服务器作镜像（钉住公钥、独立端口 18443），2026-11 服务器异常后停用。`sync.py`、`ysc-update-sync.service`、`ysc-update-sync.timer`、`ysc-update.nginx.conf` 是当时的部署文件，只留作记录；那些旧版本连不上它时会自动回落到 GitHub。
