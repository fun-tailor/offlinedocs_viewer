#  Offline Docs Reader (Android)

---

## 1. 项目概述

一个极简 Android 应用：用户通过 SAF 选择一个"文档根目录"，应用递归扫描其中的**多个文档库**（每个库 = 一个包含 `index.html` 的子目录，例如 `docs/python/`、`docs/rust/`），用 WebView 离线浏览。支持书签、固定到桌面、手动重建索引、多库切换。

**核心原理**：不用 `file://`，用 `WebViewAssetLoader` + 自定义 `PathHandler` 把 SAF 里的文件按路径映射到虚拟域名 `https://appassets.androidplatform.net/`。**每次只加载当前库一个 loader**，这样库内相对路径、根绝对路径（`/xxx`）、Sphinx/rustdoc 生成的链接全部自然工作。

---

## 2. 技术栈与版本

| 项 | 值 |
|---|---|
| 语言 | Kotlin |
| UI | View 体系 + Material Components |
| compileSdk / minSdk / targetSdk | `36` / `31` / `36` |
| Java / Kotlin target | 以实施为准 |
| AGP / Gradle |  以实施为准 |
| applicationId | `com.swan.offlinedocs` |

依赖：

```kotlin
implementation("androidx.core:core-ktx:1.13.1")
implementation("androidx.appcompat:appcompat:1.7.0")
implementation("com.google.android.material:material:1.12.0")
implementation("androidx.webkit:webkit:1.11.0")
implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
```

`AndroidManifest.xml`：

- 不申请 `INTERNET`、不申请存储权限（SAF 不需要）。
- `MainActivity` 设置 `launchMode="singleTask"`、`configChanges="orientation|screenSize|keyboardHidden"`。

---

## 3. 数据模型

### 3.1 运行期模型

```kotlin
data class DocLibrary(
    val id: String,            // 唯一标识：root 库用 "__root__"，子目录库用目录名
    val name: String,          // 显示名：库目录名（root 库用根目录名）
    val files: Map<String, String>  // 相对库根的路径 -> SAF document URI 字符串
)

data class LibraryIndex(
    val treeUri: String,       // 用户选择的根目录 tree URI
    val rootName: String,      // 根目录显示名
    val libraries: List<DocLibrary>
)
```

### 3.2 持久化 JSON（`filesDir/index.json`）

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

文件大小预计几 MB 级别（Python + Rust docs 合计几万文件），JSON 可接受。读写均在 IO 线程。

### 3.3 SharedPreferences（名 `prefs`）

| key | 含义 |
|---|---|
| `last_lib` | 上次打开的库 id |
| `last_path:<libId>` | 该库上次浏览的相对路径 |
| `bookmarks` | JSON 数组：`[{"libId":"...","path":"...","title":"..."}]` |
| `pinned_items` | **（新增）** JSON 数组，App 主界面置顶卡片：`[{"libId":"...","path":"...","title":"..."}]`，最多 8 个，先到先得，新加的在最前。 |

---

## 4. 扫描规则（关键，务必按此实现）

用户通过 `ActivityResultContracts.OpenDocumentTree` 选择根目录 `R`。

1. 检查 `R` 的**直接子项**中是否有 `index.html`（按 `COLUMN_DISPLAY_NAME` 匹配）：
   - **有** → `R` 自身是一个库：`id="__root__"`、`name=R 的目录名`，递归扫描 `R` 全部文件。**此时不再把任何子目录当库**（避免重复）。
   - **无** → 进入第 2 步。
2. 遍历 `R` 的每个**直接子目录** `D`：
   - 若 `D` 的**直接子项**含 `index.html` → `D` 是一个库：`id=D 的目录名`、`name=D 的目录名`，递归扫描 `D` 全部文件。
   - 否则跳过 `D`，**不深入**（避免把库内部子页面误判为库，也避免无谓全盘扫描）。
3. 若最终库数量为 0 → 提示"未找到包含 index.html 的文档库"，不覆盖已有索引，保留原索引文件。

扫描实现要求：

- 用 `DocumentsContract.buildChildDocumentsUriUsingTree` + `resolver.query` 读取 `COLUMN_DOCUMENT_ID / COLUMN_DISPLAY_NAME / COLUMN_MIME_TYPE`，**不要用 `DocumentFile.listFiles()` 递归**（大目录下慢一个量级）。
- 递归用显式栈（`ArrayDeque`）而非函数递归，避免栈溢出。
- 全部在 `Dispatchers.IO` 执行，UI 显示 `LinearProgressIndicator`（indeterminate 即可），扫描完成前禁止交互。
- 文件路径 key 使用 `父前缀 + "/" + name`，根层文件就是 `name`，分隔符固定 `/`。
- 一个库内路径若出现重复（理论上不会），后者覆盖前者。

---

## 5. 模块与文件清单

```
app/src/main/
├── AndroidManifest.xml
├── java/com/swan/offlinedocs/
│   ├── MainActivity.kt
│   ├── data/
│   │   ├── DocLibrary.kt          // 3.1 的数据类
│   │   ├── LibraryIndex.kt        // 含 toJson() / fromJson()
│   │   ├── IndexStore.kt          // save(ctx, index) / load(ctx): LibraryIndex?
│   │   └── SafScanner.kt          // scan(resolver, treeUri, rootName): LibraryIndex
│   ├── web/
│   │   ├── MimeTypes.kt           // 扩展名 -> MIME（含 charset）
│   │   └── SafPathHandler.kt      // WebViewAssetLoader.PathHandler
│   └── ui/
│       ├── Bookmarks.kt           // 书签读写，data class Bookmark(libId, path, title)
│       └── Shortcuts.kt           // pinToHome(activity, libId, path, title)
└── res/
    ├── layout/activity_main.xml
    ├── drawable/ic_more_vert.xml
    └── values/strings.xml
```

---

## 6. 核心实现契约

### 6.1 `SafScanner`

```kotlin
object SafScanner {
    fun scan(resolver: ContentResolver, treeUri: Uri, rootName: String): LibraryIndex
}
```

按第 4 节规则实现。`rootName` 由调用方从 `DocumentFile.fromTreeUri(ctx, treeUri)?.name` 取得（这一步只调一次，可接受）。若为 null 回退 `"docs"`。

### 6.2 `SafPathHandler`

```kotlin
class SafPathHandler(
    private val files: Map<String, String>,   // 当前库的 path -> uri
    private val resolver: ContentResolver
) : WebViewAssetLoader.PathHandler
```

- `handle(path: String)`：`path` 是去掉开头 `/` 的相对路径；空串按 `index.html` 处理。
- 查 `files[path]`，未命中返回 `WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), null)`。
- 命中则 `resolver.openInputStream(Uri.parse(uri))`，返回 `WebResourceResponse(mime, null, 200, "OK", mapOf("Content-Type" to mime), stream)`。
- `mime` 由 `MimeTypes.of(path)` 提供，**charset 直接写在 MIME 字符串里**（如 `text/html; charset=utf-8`），`encoding` 参数传 `null`。
- 打开流失败（权限被撤销等）同样返回 404。

### 6.3 `MimeTypes`

至少覆盖：`html/htm`、`css`、`js/mjs`、`json`、`svg`、`png`、`jpg/jpeg`、`gif`、`webp`、`ico`、`woff`、`woff2`、`ttf`、`otf`、`txt`、`xml`、`pdf`、`wasm`。未知扩展名回退 `MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"`。

### 6.4 库切换与 loader 生命周期

- `MainActivity` 持有 `currentLib: DocLibrary?` 与 `loader: WebViewAssetLoader?`。
- `selectLibrary(lib)`：
  1. `currentLib = lib`
  2. `loader = WebViewAssetLoader.Builder().addPathHandler("/", SafPathHandler(lib.files, contentResolver)).build()`
  3. `webView.loadUrl(BASE + startPath)`，其中 `BASE = "https://appassets.androidplatform.net/"`，`startPath = prefs.getString("last_path:" + lib.id) ?: "index.html"`
  4. 更新底部栏库名显示，保存 `last_lib`
- `WebViewClient.shouldInterceptRequest` 返回 `loader?.shouldInterceptRequest(request.url)`，loader 为 null 时返回 `null`。
- `onPageFinished` 中把当前 URL 的 path 部分存回 `last_path:<libId>`。

> 切库重建 loader 的成本只是构造一个对象 + 引用 map，可忽略，换来的是"每个库根即虚拟域名根"，文档内任何 `../`、`/` 绝对路径都无需特殊处理。

### 6.5 WebView 配置

```kotlin
settings.javaScriptEnabled = true
settings.domStorageEnabled = true
settings.allowFileAccess = false
settings.allowContentAccess = false
settings.builtInZoomControls = true
settings.displayZoomControls = false
```

返回键：用 `OnBackPressedCallback`，`webView.canGoBack()` 则 `goBack()`，否则 `finish()`。

### 6.6 书签

- `Bookmark(libId, path, title)`，存于 `prefs` 的 `bookmarks`（JSON 数组）。
- 添加：取当前 `libId` + `currentPath`（从 `webView.url` 解析 path），`title` 用 `webView.title` 非空则用之，否则用 path。同 `(libId, path)` 去重。
- 列表：`AlertDialog.setItems`，点击项：若 `libId != currentLib.id` 先 `selectLibrary` 再 `loadUrl(BASE + path)`；否则直接 load。若目标文件不存在于当前索引，Toast "书签已失效"。

### 6.7 固定功能（桌面 & App 主界面）

```kotlin
ShortcutInfoCompat.Builder(ctx, "doc_" + libId.hashCode() + "_" + path.hashCode())
    .setShortLabel(title.take(20))
    .setLongLabel(title)
    .setIcon(IconCompat.createWithResource(ctx, R.mipmap.ic_launcher))
    .setIntent(Intent(ctx, MainActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        putExtra(EXTRA_LIB_ID, libId)
        putExtra(EXTRA_PATH, path)
    })
```

`ShortcutManagerCompat.requestPinShortcut` 返回 false 时 Toast "当前桌面不支持固定快捷方式"。

`onCreate` 与 `onNewIntent` 中若 intent 带 `EXTRA_LIB_ID`：按该 libId 选中库并加载 `EXTRA_PATH`（若 libId 在当前索引不存在，Toast "文档库已变更" 并回退默认库）。

提供两种固定方式：
1. **固定到桌面**（ShortcutManager，同原逻辑）。
2. **固定到 App 主界面**（快捷卡片，逻辑如下）：
   - 数据存入 `prefs` 的 `pinned_items`，去重规则：同 `libId` 且同 `path` 视为同一个。
   - **图标生成规则**：取 `title` 的首个字符（若为空或非字母数字，取 `?`），转为大写；背景色根据 `title` 的 hashCode 对预设的 Material 色板数组取模选择（如红、蓝、绿、黄等）。
   - 点击卡片：等效于打开 `MainActivity` 并携带 `EXTRA_LIB_ID` 和 `EXTRA_PATH`。


### 6.8 索引刷新

菜单项"重建索引"：重新调用 `SafScanner.scan`（用当前 `treeUri`），成功则覆盖 `index.json`、重建 loader、刷新库列表、Toast "索引已更新：N 个库 / M 个文件"。失败或 0 库则保留旧索引并 Toast 原因。书签不随索引重建清空（失效项点击时提示）。

---

## 7. UI 规格

### 7.1 布局 `activity_main.xml`

根布局改为 `FrameLayout`，包含三个层级：
1. **WebView**：铺满，默认 `visibility="gone"`（启动时先展示主页）。
2. **主页视图（新增）** `id=homeLayout`：
   - 铺满，内部为一个 `RecyclerView`（或 `GridLayoutView`，推荐 `RecyclerView` + `GridLayoutManager`，列数根据屏幕宽度设为 3 或 4）。
   - 每个卡片：上方 64dp x 64dp 圆角图标（首字母居中，动态背景色），下方 `TextView` 显示截断的标题。
   - 无数据时，居中显示提示文字：“点击右下角菜单选择文件夹”或“暂无置顶”。
3. **底部工具栏（重写）** `id=bottomToolbar`，固定在最下方，`elevation="8dp"`，背景 `?attr/colorSurface`，水平 `LinearLayout`，高度 `56dp`：
   - **后退** `id=btnBack`：`ImageButton`，Icon 为左箭头。
   - **前进** `id=btnForward`：`ImageButton`，Icon 为右箭头。
   - **主页** `id=btnHome`：`ImageButton`，Icon 为房子。
   - **当前库名/标题** `id=tvTitle`：`layout_weight=1`，单行，文字居中（若在主页，显示“离线文档”）。
   - **菜单** `id=moreButton`：竖三点。

### 7.2 菜单弹出项

点击 `moreButton` 弹出 `PopupMenu`，顺序更新为：
1. 添加到书签
2. 书签…
3. **固定到 App 主界面**
4. 固定到桌面
5. 切换文档库（仅库数量 > 1 时显示）
6. 重建索引
7. 更换文件夹

### 7.3 状态切换逻辑（主页 <-> WebView）

- 点击底部 `btnHome`：隐藏 `webView`，显示 `homeLayout`，同时 `btnBack` 和 `btnForward` 设为不可点击（`alpha=0.3`）。
- 点击主页上的快捷卡片，或点击书签：显示 `webView`，隐藏 `homeLayout`，加载对应 URL。
- `webView.canGoBack()` / `canGoForward()` 状态变化时，动态更新底部 `btnBack` / `btnForward` 的 `enabled` 状态和透明度。


### 7.4 Edge-to-edge（targetSdk 36 必须处理）

`onCreate` 调用 `enableEdgeToEdge()`。然后：

- 底部栏：`ViewCompat.setOnApplyWindowInsetsListener(bottomBar) { v, insets -> v.updatePadding(bottom = insets.getInsets(systemBars()).bottom); insets }`
- `WebView`：`ViewCompat.setOnApplyWindowInsetsListener(webView) { v, insets -> v.updatePadding(top = insets.getInsets(systemBars()).top); insets }`

---

## 8. 启动流程（`onCreate`）

```
enableEdgeToEdge
setContentView / 绑定控件 / setupWebView / setupBottomToolbar / setupHome

val idx = IndexStore.load(this)
if (idx == null) { 
    showHomeLayout() // 显示空主页
    pickDir.launch(null)
    return 
}

// 判断是否通过快捷方式/书签意图启动
val intentLib = intent?.getStringExtra(EXTRA_LIB_ID)
val intentPath = intent?.getStringExtra(EXTRA_PATH)

if (intentLib != null && intentPath != null) {
    // 通过外部快捷方式启动，直接进内容
    val lib = idx.libraries.find { it.id == intentLib }
    if (lib != null) {
        selectLibrary(lib, intentPath)
        return
    }
}

// 正常启动，进入主页
showHomeLayout()
// 刷新主页卡片
renderPinnedItems()
```

*(注：`onNewIntent` 同理，如果从桌面卡片/快捷方式点击且 App 已在后台，则切换回 `webView` 并加载对应内容)*

---

## 9. 边界与错误处理

| 场景 | 处理 |
|---|---|
| 用户选目录后权限被系统撤销 | `openInputStream` 抛异常 → handler 返回 404；`onCreate` 加载失败时 Toast "目录权限已失效，请重新选择文件夹"（可在 `onPageFinished` 检测到 `index.html` 404 时触发，简单实现：忽略，由用户手动更换） |
| 索引 JSON 损坏 | `IndexStore.load` 捕获异常返回 null，走首次流程 |
| 扫描中旋转屏幕 | `configChanges` 已声明，Activity 不重建，扫描继续 |
| 目标文件不存在（书签/快捷方式失效） | handler 404，页面空白；书签点击前先查当前库 `files` 含该 path，否则 Toast "书签已失效" |
| 库目录名重复（root 下两个同名目录不可能，忽略） | — |
| 无 `index.html` 的根目录 | 第 4 节规则 3 处理 |
| 库数量为 1 | 隐藏"切换文档库"菜单项；底部左侧 `libName` 点击无操作（或 Toast 库名） |

---

## 10. 非目标（不要做）

- 不做目录列表页 / 文件浏览器。
- 不做实时文件监听（`ContentObserver`）。
- 不做搜索 UI（文档自带的 Sphinx/rustdoc 搜索页在 WebView 内可用即可）。
- 不做下载、导入、压缩包解压。
- 不做多窗口、分屏特殊适配。
- 不支持 `file://`。
- 不引入 Room / DataStore / Hilt。

---

## 11. 验收标准

1. 首次启动弹出系统目录选择器；选一个含 `python/`、`rust/` 子目录（各自含 `index.html`）的根目录后，底部显示第一个库名，WebView 打开该库 `index.html`。
2. 底部左侧点击可切换库；切到 Rust 库后，页面内 `../` 相对链接、`/` 绝对链接、`_static/` 下的 CSS/字体均正常加载，无 404、无样式丢失。
3. 菜单"重建索引"后，若用户新增了 `go/` 库（含 `index.html`），库列表出现 `go`。
4. "添加到书签"后，打开"书签…"能跳回该页；切到别的库再点该书签，自动切库并跳转。
5. "固定到桌面"后，桌面出现快捷方式；冷启动 App 通过该快捷方式直接进入对应库的对应页面。
6. 杀进程重启，App 直接打开上次的库与路径，无需重新选择目录。
7. Android 15/16 设备上，底部栏不被导航栏遮挡，WebView 内容不被状态栏遮挡。
8. 首次扫描 3 万文件级别的目录在 10 秒内完成（中端机，IO 线程，不 ANR）。
9. 关闭网络后，Python/Rust 文档的页面、CSS、字体、文档内搜索全部可用（除文档自身引用的在线 CDN 资源外）。

---

## 12. 给 agent 的实现顺序建议

1. 建工程、Manifest、依赖、主题（`Theme.Material3.DayNight.NoActionBar`）。
2. `DocLibrary` / `LibraryIndex` / `IndexStore` / `MimeTypes`。
3. `SafScanner`（先只支持 root 自身为库，跑通后再加子目录库规则）。
4. `SafPathHandler` + `MainActivity` 的 WebView + loader + 单库加载。
5. 底部栏、库切换、`last_lib` / `last_path` 持久化。
6. 书签、PopupMenu。
7. `Shortcuts` + intent extra 处理。
8. edge-to-edge inset、进度条、错误 Toast。
9. 用 Python Docs 与 Rust Docs 两个真实包做第 11 节验收。















