# Offline Docs Reader (Android) — 实施规格

> 本文件描述当前已实现的版本，而不是最初草案。
> 包名 `com.swan.offlinedocs`，纯 View 体系（没有引入 Compose）。

## 1. 项目概述

用户通过 SAF（Storage Access Framework）选择一个文档根目录，应用递归扫描其中的一个或多个静态文档库（每个库是一个包含 `index.html` 的目录），建立“相对路径 → SAF document URI”的索引，然后用 WebView 离线浏览。

核心做法：

- 不暴露 `file://`，使用 `WebViewAssetLoader` + 自定义 `PathHandler`，把 SAF 文件映射到虚拟域名 `https://appassets.androidplatform.net/`。
- 每个库单独构建一个 loader，库根就是虚拟域名根，库内相对路径、`/` 绝对路径、Sphinx/rustdoc 生成的链接都能正常工作。
- 无 `INTERNET` 权限，不申请存储权限。

## 2. 技术栈与构建

| 项 | 值 |
| --- | --- |
| 语言 | Kotlin |
| UI | View + XML + Material Components（未使用 Compose） |
| compileSdk / minSdk / targetSdk | 36 / 31 / 36 |
| Java / Kotlin target | 17 |
| AGP / Gradle | 8.13.0 / 8.14.3 |
| Kotlin | 2.2.10 |
| applicationId | `com.swan.offlinedocs` |

依赖（`app/build.gradle.kts`）：

```kotlin
implementation("androidx.core:core-ktx:1.16.0")
implementation("androidx.appcompat:appcompat:1.7.0")
implementation("com.google.android.material:material:1.12.0")
implementation("androidx.webkit:webkit:1.11.0")
implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
implementation("androidx.activity:activity-ktx:1.12.0")
implementation("androidx.recyclerview:recyclerview:1.3.2")
```

`AndroidManifest.xml`：

- 不申请 `INTERNET`、不申请存储权限。
- `MainActivity` 使用 `launchMode="singleTask"`、`configChanges="orientation|screenSize|keyboardHidden"`、`enableOnBackInvokedCallback="true"`。

构建命令：

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:lintDebug
```

## 3. 数据模型与持久化

### 3.1 运行期模型

```kotlin
data class DocLibrary(
    val id: String,                 // "__root__" 或第一层目录名
    val name: String,               // 显示名
    val files: Map<String, String>  // 相对库根路径 -> SAF document URI
)

data class LibraryIndex(
    val treeUri: String,
    val rootName: String,
    val libraries: List<DocLibrary>
)
```

### 3.2 索引文件

`filesDir/index.json`，格式：

```json
{
  "version": 1,
  "treeUri": "content://...",
  "rootName": "docs",
  "libraries": [
    {
      "id": "python",
      "name": "python",
      "files": {
        "index.html": "content://...",
        "_static/basic.css": "content://..."
      }
    }
  ]
}
```

- 保存采用临时文件 + rename，避免写一半损坏。
- 读取失败返回 `null`，走首次选择目录流程。
- 扫描结果为空时不覆盖已有索引。

### 3.3 SharedPreferences（名 `prefs`）

| key | 含义 |
| --- | --- |
| `last_lib` | 上次打开的库 id |
| `last_path:<libId>` | 该库上次浏览的相对路径 |
| `bookmarks` | JSON 数组：`libId/path/title/color` |
| `pinned_items` | App 主页置顶卡片：`libId/path/title`，最多 8 个 |

### 3.4 书签颜色

```kotlin
data class Bookmark(
    val libId: String,
    val path: String,
    val title: String,
    val color: Int = IconPalette.AUTO
)
```

- `IconPalette.AUTO`（0）表示“不选颜色”。
- 新颜色以无符号 ARGB 保存（白色 `0xFFFFFFFF` 不会和 `-1` 混淆）。
- 旧版本保存的是调色板下标，读取时按固定的旧调色板顺序迁移。
- “不选颜色”的书签在列表和 App 主页统一显示为淡灰色图标。
- 置顶卡片没有独立颜色字段：如果同一 `(libId, path)` 有书签，就沿用书签颜色；没有书签时按标题哈希取色。

## 4. 文档库识别与扫描

用户通过 `ActivityResultContracts.OpenDocumentTree` 选择根目录 `R`。

### 4.1 全量扫描

1. 检查 `R` 的直接子项是否有 `index.html`：
   - 有：`R` 自身是一个库，`id="__root__"`，递归扫描 `R` 全部文件；不再把子目录当库。
   - 无：进入第 2 步。
2. 遍历 `R` 的每个**直接子目录** `D`：
   - `D` 的直接子项含 `index.html`：`D` 是一个库，`id=D 的目录名`，递归扫描 `D`。
   - 否则跳过 `D`，不深入。
3. 若库数量为 0：提示“未找到包含 index.html 的文档库”，保留旧索引。

实现要求：

- 用 `DocumentsContract.buildChildDocumentsUriUsingTree` + `ContentResolver.query` 读取 `DOCUMENT_ID / DISPLAY_NAME / MIME_TYPE`。
- 递归使用显式栈（`ArrayDeque`），不使用函数递归。
- 全部在 `Dispatchers.IO` 执行，UI 显示 indeterminate 进度遮罩。
- 文件路径 key 使用 `父前缀 + "/" + name`，根层文件就是 `name`。

### 4.2 增量更新

`SafScanner.scanIncremental(...)`：

- 保留已有库的文件列表（不重新扫描已有库内部）。
- 只查找尚未收录的顶层库目录（含 `index.html`）。
- 如果根目录当前有 `index.html` 且 `__root__` 还没收录，则把根目录作为新库扫描。
- 没有新增库时不修改现有索引，只提示“未发现新增的文档库”。

### 4.3 单库重建

`SafScanner.rescanLibrary(...)`：

- `__root__`：重新扫描根目录。
- 其他库：在根目录第一层找到同名目录，要求直接子项含 `index.html`，只重新扫描该库，替换索引中的该库。
- 当前正在浏览该库时，重建完成后重新加载当前路径；路径失效则回退到库的 `index.html`。

## 5. 模块与文件清单

```text
app/src/main/
├── AndroidManifest.xml
├── java/com/swan/offlinedocs/
│   ├── MainActivity.kt                 // UI、WebView、菜单、书签、扫描编排
│   ├── data/
│   │   ├── DocLibrary.kt
│   │   ├── LibraryIndex.kt
│   │   ├── IndexStore.kt
│   │   └── SafScanner.kt               // 全量 / 增量 / 单库重建
│   ├── web/
│   │   ├── MimeTypes.kt
│   │   └── SafPathHandler.kt
│   └── ui/
│       ├── Bookmarks.kt                // 书签 JSON + 颜色迁移
│       ├── BookmarkDialogs.kt          // 添加 / 列表 / 自定义颜色
│       ├── IconPalette.kt              // 色板、颜色兼容、图标底色
│       ├── Shortcuts.kt                // App 主页置顶 + 桌面快捷方式
│       └── RebuildDialog.kt            // 重建索引对话框
└── res/
    ├── layout/activity_main.xml
    ├── layout/item_pinned.xml
    ├── layout/item_bookmark.xml
    ├── layout/dialog_add_bookmark.xml
    ├── layout/dialog_bookmarks.xml
    ├── layout/dialog_custom_color.xml
    ├── layout/dialog_rebuild_index.xml
    ├── layout/item_rebuild_library.xml
    ├── drawable/ ...
    └── values/{colors,themes,strings}.xml
```

## 6. 核心实现契约

### 6.1 SafPathHandler

```kotlin
class SafPathHandler(
    private val files: Map<String, String>,
    private val resolver: ContentResolver
) : WebViewAssetLoader.PathHandler
```

- `handle(path)`：去掉开头 `/`；空串或目录结尾按 `index.html`。
- 未命中返回 404。
- 命中则 `openInputStream(Uri.parse(files[path]))`。
- **MIME 关键点**：`WebResourceResponse` 的 `mimeType` 只传基础类型（如 `text/html`），`encoding` 单独传 `utf-8`；同时设置 `Content-Type: mime; charset=utf-8` 和 `Cache-Control: no-store`。
  - 不要把 `charset` 塞进 `mimeType` 再传 `encoding=null`，否则部分设备会把 HTML 当纯文本显示。

### 6.2 库切换与 loader

- `MainActivity` 持有 `currentLib` 和 `loader`。
- 切换库时用该库的 `files` 构建新的 `WebViewAssetLoader`，清空历史（跨库时），加载上次路径或 `index.html`。
- `shouldInterceptRequest` 交给当前 loader；非 `appassets.androidplatform.net` 的 URL 在 `shouldOverrideUrlLoading` 中拦截并提示离线模式。
- `onPageFinished` 保存当前路径到 `last_path:<libId>`。

### 6.3 WebView 配置

```kotlin
javaScriptEnabled = true
domStorageEnabled = true
allowFileAccess = false
allowContentAccess = false
builtInZoomControls = true
displayZoomControls = false
```

### 6.4 返回键

`OnBackPressedCallback`：

- 扫描中：忽略。
- WebView 可见且 `canGoBack()`：后退。
- 否则：`finish()`。

### 6.5 书签

- 菜单或长按底部标题打开“添加到书签”。
- 对话框可编辑名称、查看库/路径、选择图标颜色：
  - 第一个色块是“不选颜色”（淡灰 + 虚线框）。
  - 预设色板 + 自定义 RGB 滑杆颜色。
- 保存时按 `(libId, path)` 去重：存在则更新，不存在则新增。
- 列表对话框使用 `RecyclerView`，超过一定数量可滚动；长按条目删除，删除不弹 Toast。
- 点击书签：目标库不存在或路径失效时提示；否则切库并加载。

### 6.6 固定功能

- **固定到 App 主界面**：`pinned_items`，最多 8 个，重复项移到最前；主页卡片点击打开页面，长按取消。
- 卡片颜色：有同路径书签则使用书签颜色；书签为“不选”时统一淡灰；没有书签时按标题哈希取色。
- **固定到桌面**：`ShortcutManagerCompat.requestPinShortcut`，携带 `EXTRA_LIB_ID` / `EXTRA_PATH`。不支持的桌面提示“当前桌面不支持固定快捷方式”。
- `onCreate` / `onNewIntent` 收到上述 extra 时直接打开对应库和路径。

## 7. UI 与交互

### 7.1 主布局

`activity_main.xml` 是 `FrameLayout`：

1. WebView：铺满，默认隐藏。
2. 主页 `homeLayout`：`RecyclerView` + `GridLayoutManager`（3 或 4 列），空状态提示。
3. 状态栏白色遮罩 `statusBarScrim` + 3dp 顶部阴影。
4. 底部工具栏 `bottomToolbar`：`56dp` + 导航栏 inset，白色/夜间深色背景。

### 7.2 底部工具栏

从左到右：后退、前进、主页、标题/库名、更多。

- 短按主页：回到 App 主页。
- 长按主页：跳转到当前库的 `index.html`；在 App 主页（WebView 不可见）时长按无效。
- 短按标题：库数量大于 1 时切换文档库。
- 长按标题：当前有页面时添加到书签。
- 更多：弹出菜单。

菜单项：

1. 添加到书签
2. 书签…
3. 固定到 App 主界面
4. 固定到桌面（部分启动器不支持）
5. 切换文档库（多于一个库时显示）
6. 重建索引
7. 更换文件夹

### 7.3 重建索引对话框

点击“重建索引”打开自定义对话框，分两层：

- 上层卡片：`索引更新`，三个按钮：`增量更新`、`全量更新`、`取消`。
- 下层：`自定义刷新`，列出库名 + 刷新图标：
  - 默认显示前 3 个库，更多时显示“更多（N）”。
  - 点击“更多”展开全部；条目多时可滚动。
  - 点击刷新图标或整行只重建该库。

### 7.4 主题与状态栏

- 使用显式中性灰 Material 3 颜色 token；不依赖 Material3 默认紫色调色板。
- 阅读区背景保持白色（夜间为深色）。
- 弹出菜单使用 `androidx.appcompat.widget.PopupMenu`，并显式设置灰底 `popupMenuStyle`，避免框架 `PopupMenu` 继续使用淡紫色背景。
- Edge-to-edge：WebView 和主页通过 `topMargin = 状态栏高度` 让页面真正位于状态栏下方；底部预留导航栏 + 工具栏高度。只加 padding 不够，页面里的 `position: fixed` 标题仍可能顶到状态栏。

### 7.5 对话框与输入法

- 添加书签对话框根部是 `ScrollView`，输入法弹出、窗口被压缩时仍可滚动到颜色选择区。
- 窗口软键盘模式为 `ADJUST_RESIZE | STATE_ALWAYS_VISIBLE`。
- 书签列表、重建索引列表均使用受限高度的 `RecyclerView` 滚动。

## 8. 启动流程

1. `enableEdgeToEdge`，绑定布局、WebView、工具栏、主页。
2. 读取 `index.json`：
   - 没有有效索引：显示空主页，并自动打开系统目录选择器（首次启动）。
   - 有索引：显示 App 主页（不是自动恢复上次页面）。
3. 如果启动 Intent 带 `EXTRA_LIB_ID` + `EXTRA_PATH`（桌面快捷方式/通知等）：
   - 索引已加载：直接打开对应库和页面。
   - 索引未加载：先暂存，加载完成后再打开。
4. 正常启动始终显示主页；上次库/路径仅用于后续切换或打开卡片时恢复。

## 9. 边界与错误处理

| 场景 | 处理 |
| --- | --- |
| 权限被撤销 / 文件打不开 | handler 返回 404；页面可能空白，由用户更换文件夹 |
| 索引 JSON 损坏 | 返回 `null`，重新选择目录 |
| 扫描中旋转屏幕 | `configChanges` 避免重建，扫描继续 |
| 书签/卡片路径失效 | 点击时提示“页面已失效”/“书签已失效” |
| 根目录无 `index.html` 且第一层子目录也没有 | 提示 0 个库，保留旧索引 |
| 增量扫描没有新库 | 提示“未发现新增的文档库”，不改索引 |
| 单库目录被删除 | 提示扫描失败，原索引保持不变 |
| 桌面不支持固定快捷方式 | Toast 提示，不崩溃 |
| 外部链接 | 拦截并提示离线模式 |

## 10. 非目标

- 不做目录列表 / 文件浏览器。
- 不做实时文件监听（`ContentObserver`）。
- 不做应用内搜索 UI（文档自带搜索页可用即可）。
- 不做下载、导入、压缩包解压。
- 不做多窗口/分屏特殊适配。
- 不支持 `file://`。
- 不引入 Room / DataStore / Hilt。

## 11. 验收标准

1. 首次启动弹出目录选择器；选择含多个库的根目录后打开第一个库的 `index.html`。
2. 页面内相对链接、`/` 绝对链接、`_static/` CSS/字体正常加载，无 404、无样式丢失。
3. `重建索引` 对话框：增量能发现新增库；全量能刷新所有库；单库重建只刷新一个库。
4. 添加书签可改名、选预设色/自定义色/不选颜色；列表可滚动；长按删除且不弹“已删除”Toast。
5. App 主页卡片颜色与同路径书签一致；书签为“不选”时卡片和列表都是统一淡灰色。
6. 短按/长按标题和主页图标的行为符合 7.2。
7. WebView 内容在状态栏下方，底部不被导航栏遮挡，页面内固定标题也不压状态栏。
8. 菜单、对话框、按钮为中性灰主题，无淡紫色背景。
9. 正常启动回到主页；快捷方式/书签 Intent 直接进页面。
10. 支持固定快捷方式的桌面上可创建快捷方式；MIUI 等不支持时给出提示。
11. `assembleDebug` 与 `lintDebug` 通过；扫描在 IO 线程执行，不 ANR。

## 12. 已知限制

- 桌面快捷方式依赖启动器；MIUI 实测无反应，功能保留但列为低优先级。
- 增量更新只发现新库，不刷新已有库内部文件变化；需要时用全量更新或单库重建。
- 文档若引用在线 CDN 资源，离线时仍会缺失。
- 正常启动不恢复上次阅读页（产品选择），只回到 App 主页。

## 13. 构建与签名（更紧凑的 release 包）

Debug APK 约 14.8 MB。更小的包不是“签名”本身带来的，而是 `release` 构建 + R8 代码压缩 + 资源压缩带来的；签名只是让 release 包能安装。

### 13.1 生成 keystore（只做一次）

```powershell
keytool -genkeypair -v `
  -keystore "$env:USERPROFILE\offline-docs.jks" `
  -alias offlinedocs `
  -keyalg RSA -keysize 2048 -validity 10000
```

把 keystore 放在项目目录之外，不要提交到仓库。

### 13.2 `keystore.properties`（放项目根目录，加入 .gitignore）

```properties
storeFile=C:/Users/your-name/offline-docs.jks
storePassword=你的密码
keyAlias=offlinedocs
keyPassword=你的密码
```

### 13.3 `app/build.gradle.kts`

```kotlin
import java.io.FileInputStream
import java.util.Properties

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        FileInputStream(keystorePropsFile).use { load(it) }
    }
}

android {
    signingConfigs {
        if (keystorePropsFile.exists()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (keystorePropsFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}
```

### 13.4 构建

```powershell
.\gradlew.bat :app:assembleRelease
```

产物：

```text
app/build/outputs/apk/release/app-release.apk
```

如果只是自己安装，不需要上架，保持默认的 `versionCode`/`versionName` 即可；以后更新时递增 `versionCode`。
