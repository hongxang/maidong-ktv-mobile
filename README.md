<p align="center">
  <img src="app/src/main/res/drawable-nodpi/ktv_logo.png" width="140" alt="麦动 KTV Logo">
</p>

<h1 align="center">麦动 KTV · 手机版</h1>

<p align="center">开源 KTV 点唱应用的安卓手机移植：手机点唱 · 本机播放 · DLNA 投屏</p>

<p align="center">三 Tab 界面 · 歌曲搜索 · 点播队列 · 下载管理 · 电视投屏 · 五套皮肤主题</p>

## 项目说明

本仓库是开源点唱应用 **麦动 KTV** 的手机版移植仓库。上游为电视端（Android TV）应用：

- **上游项目**：https://gitee.com/yangyachao-X/maidong-ktv （作者：杨家三郎）
- 手机版在上游基础上新增独立壳层（三 Tab 竖屏 UI）与手机专属能力，**保留上游全部 TV 逻辑与曲库能力**（内置 81,801 首歌曲、4,807 位歌星目录）。

## 手机版功能

| 模块 | 说明 |
|------|------|
| 遥控 | MV 播放窗、暂停/切歌/重唱、伴唱/原唱一键切换（毫秒级）、音乐/麦克风音量 |
| 搜歌 | 歌曲/歌手双维度、实时搜索、单页 500 首滚动、本地已下载优先、歌手详情页 |
| 已点 | 点任意首立即切唱并置顶、置顶↑/删除×、下载中条目带进度线 |
| 投屏 | DLNA 投到电视（自动发现、断开续投、切歌无缝续投） |
| 皮肤 | 暗夜黑 / 阳光亮丽 / 日落紫 / 海洋蓝 / 樱花粉，每套专属渐变背景，设置面板一键切换，重启保留 |
| 设置 | i歌霸账号、声音、保存位置、预留空间、自动删歌 |

## 界面截图

<p align="center">
  <img src="docs/images/01-remote-playing.png" width="270" alt="遥控页-正在演唱">
  <img src="docs/images/02-fullscreen.png" width="460" alt="全屏播放">
</p>

<p align="center">
  <img src="docs/images/08-singer-list.png" width="270" alt="歌手列表">
  <img src="docs/images/05-singer-songs.png" width="270" alt="歌手详情页">
  <img src="docs/images/09-queue.png" width="270" alt="已点歌单">
</p>

<p align="center">
  <img src="docs/images/07-hot-songs.png" width="270" alt="热歌排行">
  <img src="docs/images/03-cast-panel.png" width="460" alt="投屏面板">
  <img src="docs/images/10-settings.png" width="270" alt="设置面板">
</p>

## 皮肤主题

内置五套皮肤（含默认「暗夜黑」），每套自带专属渐变背景与配色，设置面板一键切换、重启保留：

<p align="center">
  <img src="docs/images/themes/sunny-remote.png" width="240" alt="阳光亮丽">
  <img src="docs/images/themes/purple-remote.png" width="240" alt="日落紫">
  <img src="docs/images/themes/blue-remote.png" width="240" alt="海洋蓝">
  <img src="docs/images/themes/pink-remote.png" width="240" alt="樱花粉">
</p>

## 更新记录

### 2026-11-11 · 登录修复版（versionCode 4）

- **登录 403 修复**：i歌霸服务端于 2026-11-10 封禁非官方客户端 UA，登录/取播放地址全部 403。随上游 2.1.11 同步：UA 改为官方 Delphi 客户端的 Indy 标识（`Mozilla/3.0 (compatible; Indy Library)`）并覆盖登录与目录请求。荣耀真机验证登录恢复。
- **登录框截屏限制解除**：移除账号对话框的 `FLAG_SECURE`（此前对话框内截屏为黑块，影响问题反馈留证）。
- **首次安装闪旧画面修复**：原实现未授权存储权限即渲染 TV 老 XML 并 `return`，首启会在权限弹窗后整屏闪现未初始化的 TV 首页；现在未授权时显示授权引导页，授权后直接进入手机三 Tab 界面。

### 2026-11-15 · 禁更新版（versionCode 5）

- **禁用应用内更新**：应用内更新器拉取的是上游原版 APK，安装会覆盖本地全部移植与适配修复。启动自动检查静默拦截；设置内"检查更新"改为提示「本版本为修改版，已禁用应用内更新，新版请从 GitHub 仓库获取」。
- **登录会话 403 自动处理**：i歌霸服务端风控收紧后旧登录会话一律 403（退出重登即恢复）。取播放地址等会话类请求遇 403 时自动退出账号并提示「登录状态已过期，已自动退出账号，请重新登录」，不再反复无效请求。

## 技术文档

完整的移植改造说明、**11 个实战技术坑复盘**（荣耀 MagicOS 红闪三层根因、DLNA 投屏五层连环坑、TV 浮层异物、双音轨引擎废弃重建等）与**皮肤系统实现说明**见：

**[docs/PHONE-PORTING-GUIDE.md](docs/PHONE-PORTING-GUIDE.md)**

## 构建

```bash
# JDK 17 + Android SDK（含 NDK）
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

## ⚠️ 严正声明 (Important Notice)

本软件（含上游）是**完全免费且公开源码**的个人学习与技术交流项目。

- **【禁止任何形式的营利性使用】**：本软件（包括源码和编译后的 APK）严禁任何商家或个人进行打包售卖、硬件预装、收费技术支持或商业运营。
- **【侵权必究】**：如果您是付费购买的本软件，说明您已被骗，请立即向平台举报商家并退款。
- 完整授权条款请参见项目根目录下的 [LICENSE](./LICENSE) 文件。

## 致谢

- 上游项目、TV 端全部基础实现与曲库能力：[杨家三郎](https://gitee.com/yangyachao-X/maidong-ktv)
- 手机版壳层、DLNA 投屏与厂商适配：本仓库 `phone-port` 分支

> AI生成
