# 麦动 KTV 手机版移植改造说明

本项目 fork 自上游开源 KTV 点唱应用 **麦动 KTV**（上游地址：https://gitee.com/yangyachao-X/maidong-ktv ，作者 yangyachao-X）。
上游为电视端（TV）应用，本仓库在保留全部 TV 能力的基础上，新增了一套**手机竖屏 UI 与手机专属能力**，使同一份代码可在荣耀/华为等安卓手机上作为点唱遥控 + 本机播放双形态使用。

> TV 端适配（TCL 老电视秒退/触屏修复）见姊妹仓库 `maidong-ktv-tv`。本文档只讲手机版。

---

## 一、功能总览

手机版为独立壳层（`mobileShell`），以三个 Tab 组织：

| Tab | 功能 |
|-----|------|
| 遥控 | MV 播放窗（正在演唱）、暂停/切歌/重唱、伴唱/原唱双按钮、音乐/麦克风音量、下一首提示 |
| 搜歌 | 歌曲/歌手双维度；搜索框实时搜索；500 首/页滚动浏览；本地优先；歌手详情页 |
| 已点 | 已点队列（点击任意首立即切唱并置顶）、置顶↑/删除×、下载中条目带进度线 |

另含：**DLNA 投屏**（投到电视，含断开/切歌续投）、**皮肤系统**（五套主题 + 渐变背景，设置面板一键切换、重启保留）、**设置面板**（账号/声音/存储/自动删歌）、**本地曲库模式**（含删除确认弹窗）。

![遥控页-正在演唱](images/01-remote-playing.png)

![全屏播放](images/02-fullscreen.png)

![投屏设备面板](images/03-cast-panel.png)

![歌手详情页](images/05-singer-songs.png)

![搜索结果](images/06-search-result.png)

![热歌排行](images/07-hot-songs.png)

![歌手列表](images/08-singer-list.png)

![已点歌单](images/09-queue.png)

![设置面板](images/10-settings.png)

![本地曲库](images/11-local-library.png)

---

## 二、技术坑完整复盘（按踩坑实战顺序）

以下每个坑都是真机（荣耀 Magic V5，MagicOS）实测复现、日志/录屏拆帧定位后修复的。对做"TV App → 手机移植"或"厂商 ROM 视觉异常排查"的人有直接参考价值。

### 坑 1：`mobileShell` 成员未赋值——半数功能离奇失效

`installMobileShell()` 构建了壳层视图但漏了 `mobileShell = shell` 赋值。所有依赖 `mobileShell` 判空的功能（设置面板、壳层隐藏、Tab 逻辑）全部静默失效，且现象毫无规律。
**教训**：构建型函数必须"视图与成员引用同步赋值"，声明处写清依赖关系。

### 坑 2：TV 提示浮层在手机上是"异物"——跑在所有页面之上

上游有一套 TV 遥控器场景的悬浮提示：`playbackModeNotice`（暂停/原唱/伴唱提示圆钮）、`songIntroNotice`（切歌歌名浮层）。它们挂在全屏层级，且"暂停"是 persistent 模式常驻。
投屏让位触发 `togglePlay()` → 手机上突然出现一个紫色渐变圆钮，**盖在所有页面之上**。
**修法**：这类"TV 专属视觉"在入口处统一 gate：

```kotlin
private fun showPlaybackModeNotice(mode: String, persistent: Boolean = false) {
    if (mobileShellActive) return   // 手机壳层模式不弹 TV 浮层
    ...
```

**教训**：移植时不要只看"用户报的那个浮层"，把构建处 / show 方法 / 间接触发路径（如投屏让位间接触发 togglePlay）全部枚举一遍。

### 坑 3：厂商按压色注入（"红闪"）——最难缠，代码里搜不到红色

**现象**：荣耀 Magic V5 上点控件红色闪烁；点列表首/尾行时"整片红背景闪两下"（录屏拆帧证实红区是一个左玫红→右橙的横向渐变，覆盖整个列表区域）。

**排查弯路**：App 代码里搜不到任何红色状态色源；`colorControlHighlight` 透明、ListView selector 透明、行背景纯色、`defaultFocusHighlightEnabled=false` 全部做完依然闪。**华为/荣耀真机 logcat 是 HKS 加密的，抓不到明文**，只能靠 App 自己写文件日志 + 录屏拆帧。

**真凶（三层叠加）**：

1. 上游的 TV 遥控焦点树函数 `prepareTvFocusableTree()` 在 `onWindowFocusChanged` 时遍历整棵 View 树，把**所有 clickable 控件**（包括 ListView 本身）的背景**替换**成 TV 遥控器的红橙渐变按压样式（`TvFocusStyler.install`，`232,49,111 → 255,154,48`）。列表背景为 null 正好被装上；点列表边缘/divider 时 ListView 自身进入按压态 → **整片红**。而点中间行手指落在行内，行背景已被我们"全状态同色"钉死，所以中间行不闪——**"只有首尾行闪"这个特征误导了很久**。
2. 我们曾把"禁用系统默认高亮"（`defaultFocusHighlightEnabled=false`）的递归调用放在壳层**还是空壳**的时刻——所有之后加进去的 Tab/按钮/页面全部漏禁，等于没禁。
3. MagicOS 的列表**边缘滚动光晕（overscroll glow）是红色**：点首/尾行手指带一丝滑动即触发，闪的形态是"边缘一整条红光"。

**修法（组合拳）**：

```kotlin
private fun prepareTvFocusableTree(view: View) {
    if (mobileShellActive) return   // 手机模式彻底跳过遥控器焦点树
    ...
}
```
- 三个列表 `overScrollMode = View.OVER_SCROLL_NEVER`；
- 背景工厂函数 `mobileRound()` 返回**全状态同色** `StateListDrawable`（pressed/focused/selected/activated 一律同色），一处改、39 个调用点全局生效；
- 空壳时机的禁用挪到壳层组装完成后；运行时新建的列表行、各动态面板（投屏/设置/全屏 chrome/调音）在各自构建点递归禁用。

**教训**：厂商 ROM 注入的视觉不在 App 代码里，静态排查无效时直接**录屏拆帧比对**；"只影响边缘/只影响部分控件"的现象优先怀疑系统级机制（焦点树、边缘光晕）而不是自己的样式。

### 坑 4：DLNA 投屏搜不到设备——五层连环坑

**现象**：电视 DLNA 正常（其它 App 能投）、Mac 直发 SSDP 组播电视秒回，唯独荣耀手机上搜不到。

**逐层修复（按日志证据）**：

1. **组播被厂商节流**：加单播网段扫描——对本地 IP 所在 /24 网段 254 个地址逐个直发 UDP 1900 单播 M-SEARCH。普通单播不受任何省电策略限制，彻底绕开组播过滤。
2. **Wi-Fi+流量双开时组播/HTTP 走蜂窝**：`Network.bindSocket(socket)` 把 UDP socket 绑定 Wi-Fi 网络；设备描述 XML 与 SOAP 控制也用 `network.openConnection(URL)` 走 Wi-Fi。
3. **MX 与收包窗口**：MX=2 且窗口 1600ms 会漏收（设备按 0~MX 秒随机延迟响应）→ MX=3、全部搜索目标连发后统一开 5.5s 收包窗口，`receive` 超时不再提前 break。
4. **真正卡死点——XML 命名空间**：电视返回的设备描述 XML 根节点带默认命名空间 `xmlns="urn:schemas-upnp-org:device-1-0"`，Android DOM 的 `getElementsByTagName("friendlyName")` 在其上**全部匹配失败**——搜到 4 个设备的 LOCATION 全部"解析失败"。改用**标签字面量正则提取**（成熟投屏 SDK 同样做法）。
5. **controlURL 相对路径缺斜杠**：TCL 电视返回 `_urn:..._control`（无前导斜杠），按字符串拼接会得到 `http://192.168.2.31:49152_urn:...` 畸形地址——解析修好了也会在投屏点击时死。补 `/` 拼接。

**诊断手段**：华为/荣耀 logcat 加密，投屏栈自带文件日志（`getExternalFilesDir/logs/cast-debug.txt`），逐包记录（发出的搜索数/收到的每个原始报文前 120 字节/解析结果），`adb pull` 一看便知断在哪一层。**收包统计 `received=0` 是发送层问题；`locations=N` 但 `parse failed` 是解析层问题**。

### 坑 5：透明热区残留——点搜索框误进全屏

切页时播放窗缩为 1×1，但 `playerTouchOverlay`（透明触摸热区）没有一起缩走，仍铺满遥控页——点搜歌页的搜索框实际点到残留热区，误触发全屏。
**修法**：`mobileHidePlayerWindow()` 里同步缩 overlay 并 GONE；`showFullScreenPlayer()` 的早退检查提前到转屏请求之前（否则出现"已转横屏但全屏没搭起来"的半状态）。

### 坑 6：列表刷新跳顶

刷新时整体换 adapter 会把列表重置回第一行。改为**持久 adapter**（持有数据集成员变量）+ `notifyDataSetChanged` + stamp 值比对（值不变不触发重绘），仅新搜索/切模式时回顶。

### 坑 7：工具链迁移后构建报错"ndk-build 路径不存在"

SDK/JDK 从旧目录迁到新目录后，Gradle 一直报旧路径的 ndk-build 不存在：
1. **Gradle daemon 缓存了旧环境变量**——改 `android-env.sh` 后必须 `./gradlew --stop` 杀 daemon；
2. `app/build/.cxx` 里的 `android_gradle_build.json` **缓存了旧绝对路径**——`rm -rf app/build .gradle` 后重编。

### 坑 8：伴唱/原唱切换慢——引擎就绪窗口内"废弃重建"

双音轨歌就绪后切换本应只做两个解码器**交叉音量**（毫秒级）。但引擎初始化完成前的窗口内用户点击切换，旧代码会**废弃正在初始化的引擎、重头再等一整轮**——歌刚起播就点切换的用户每次都慢。全屏里切换快只是因为歌已播了一会、引擎早就绪。

**修法**：
```kotlin
if (embeddedDualTrackMode && currentVocalPath == path && embeddedVocalEngine != null) {
    if (!vocalPlayerPrepared) return false   // 初始化中：不重建，就绪回调按最新 originalVocal 选轨
    applyVocalVolume()                        // 就绪后：交叉音量，毫秒级
    return true
}
```
配合：点击时按钮高亮立即切换（不等每秒 tick 刷新）+ 音频重配 `main.post` 延后一帧（不卡点击渲染）。

另修复一个历史逻辑 bug：双按钮的点击条件与视觉状态拧着（伴唱模式下点"伴唱"反而切走、点"原唱"没反应）。正确语义：**白色高亮=当前模式，点另一个（暗色）按钮切换**。

### 坑 9：`R.id` 是编译期符号

删除 UI 元素时若直接删布局里的 View，`R.id.xxx` 在 Kotlin 代码里是**编译期常量**，运行时 `findViewById` 返回 null 只是静默失败。**移除 UI 一律用 GONE 占位**，不要物理删除视图。

### 坑 10：TvFocusStyler 破坏触屏输入

`TvFocusStyler.install` 会把可点击控件设为 `focusableInTouchMode=false`——在手机上导致 **EditText 无法触摸聚焦弹输入法**。样式函数必须按设备形态分叉（手机壳层模式跳过），并放行 EditText。

### 坑 11：模拟器与真机的网络栈差异

模拟器能跑通的组播/SSDP 流程不代表真机可行（厂商节流、网络绑定差异只出现在真机）；反过来模拟器上 DNS 解析外网域名也会失败，下载功能要用真机验。**两端都要实测**。

---

## 三、皮肤系统（五套主题 + 渐变背景）

手机版内置五套皮肤：**暗夜黑**（默认）、**阳光亮丽**、**日落紫**、**海洋蓝**、**樱花粉**，每套自带专属渐变背景，设置面板一键切换、重启保留。

### 实现要点

- **主题定义**：`MobileThemeSpec`（label + 渐变双色底 bgTop/bgBottom + 卡片 surface / 软底 soft / 主色 accent / 文字 fg / 次文字 muted / 分隔线 divider / 幽灵底 ghost），五套规格集中在 `mobileThemes` 列表——新增皮肤只需追加一个 Spec。
- **色板变量**：手机壳层全部为程序化构建（无 XML 布局），所有颜色都走运行时色板变量（`mobileBg` / `mobileSurface` / `mobileSoft` / `mobileAccent` / `mobileWhite` / `mobileMutedColor` / `mobileDivider` / `mobileGhost`），`applyMobileTheme(index)` 一次赋值即可整体换色。
- **渐变背景**：`mobileBackgroundDrawable()` 用 `GradientDrawable(TOP_BOTTOM, [bgTop, bgBottom])` 生成皮肤专属渐变；纯色主题（bgTop == bgBottom）退化为纯色。
- **切换与生效**：设置面板 → `mobileShowThemePicker()`（普通 AlertDialog，弹窗 decorView 过 `TvFocusStyler.disablePlatformHighlightTree` 禁掉厂商红涟漪）→ 写入 SharedPreferences 键 `mobile_theme` → `applyMobileTheme` → `mobileRebuildShell()` 整壳重建。
- **为什么整壳重建**：所有 View 在构建时就固化了色板颜色，逐个反查刷新既易漏又繁琐；直接复用既有的壳层重建链路（成员清空 → `installMobileShell()` 重读数据重建）最可靠。启动时 `installMobileShell()` 从 prefs 读回皮肤，实现重启保留。

各主题预览（遥控页 / 已点页，模拟器实测）：

<p align="center">
  <img src="images/themes/sunny-remote.png" width="230" alt="阳光亮丽-遥控页">
  <img src="images/themes/purple-remote.png" width="230" alt="日落紫-遥控页">
  <img src="images/themes/blue-remote.png" width="230" alt="海洋蓝-遥控页">
  <img src="images/themes/pink-remote.png" width="230" alt="樱花粉-遥控页">
</p>

<p align="center">
  <img src="images/themes/sunny-queue.png" width="230" alt="阳光亮丽-已点页">
  <img src="images/themes/purple-queue.png" width="230" alt="日落紫-已点页">
  <img src="images/themes/blue-queue.png" width="230" alt="海洋蓝-已点页">
  <img src="images/themes/pink-queue.png" width="230" alt="樱花粉-已点页">
</p>

---

## 四、构建说明

```bash
# 环境要求：JDK 17 + Android SDK（含 NDK）
source android-dev-tools/android-env.sh
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

设备安装：`adb install -r app-release.apk`（包名 `com.local.ktv.mobile`）。

## 五、目录速览

```
app/src/main/java/com/local/ktv/
├── MainActivity.kt        # 主 Activity；手机壳层/三 Tab/投屏集成在 MobileUi 段
├── DlnaCast.kt            # DLNA 投屏协议栈（SSDP 搜索 + SOAP 控制 + 设备描述解析）
├── TouchBridge.kt         # TV 触屏修复（仅 TV 形态启用）
├── IgebaApiClient.kt       # i歌霸云接口
├── IgebaCatalog.kt         # 内置曲库查询（SQLite）
└── player/KtvPlaybackEngine.kt  # 播放引擎封装（ExoPlayer/FFmpeg 双内核）
```

## 六、与上游的同步

- 上游仅发布 TV 形态；本仓库的 `origin` 指向 Gitee 上游，手机版改动集中可辨认（壳层 + 投屏 + gate 判断），与上游 TV 逻辑解耦，同步上游版本时冲突面小。
- 版本号跟随上游（当前 2.1.9），不自行起号。

> AI生成
