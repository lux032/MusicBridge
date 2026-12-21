# Design

## Context

变更背景与范围见 `proposal.md`，完整可观测行为契约见 `specs/album-favorite-tracks-filter/spec.md`。

当前专辑详情页及相关链路的关键现状：
1. **布局结构（`AlbumDetailSection.kt`）**：
   - 顶栏仅在一个 `Box` 内渲染左对齐的 `BackCircleButton`，没有滚动吸顶标题或右侧操作项。
   - Hero 内的 `AlbumActionRow` 已包含主播放键 `SplitPlayKey`（`onShuffle = null`）以及三个 48dp Tonal 次键：专辑级收藏 `FavoriteIconButton`（`album.isFavorite`）、下载键、加入队列键。
   - 宽屏（`layoutInfo.isWide`）拆分为左列 Hero（`weight(0.82f)`）与右列独立滚动曲目 `LazyColumn`（`weight(1.18f)`）；竖屏合并在单个 `LazyColumn` 内。
2. **多碟曲号计算（`AlbumDetailSection.kt` + `AlbumDiscs.kt`）**：
   - 单碟曲号取 `(track.trackNumber?.takeIf { it > 0 } ?: (index + 1)).toString()`；
   - 多碟曲号在 `albumTrackItems` 中按每张碟内的位置计算 `(indexInDisc + 1).toString()`。若在渲染阶段直接过滤 `discGroup.tracks`，会导致曲号被错误重排为 `1, 2…`。
3. **播放建队链路（`MainActivity.kt` + `AppState.kt`）**：
   - `onPlayAlbum` 调用 `state.startAlbumPlayback(albumTrackResult)` 播整张专辑；
   - `onPlayDisc` 调用 `state.playAlbumDisc(album, discGroup.tracks)`，底层即对任意 `tracks: List<MusicTrack>` 子集发起专辑播放；
   - `onPlayTrack` 在 `MainActivity.kt` 中查出单曲在 `currentTrackResult.tracks` 中的索引并调用 `state.startSingleTrackPlayback(album, currentTrackResult.tracks, trackIndex)`。
4. **收藏变更与全局提示（`AppStateLibraryCoordinator.kt` + `MainActivity.kt`）**：
   - `toggleTrackFavorite(track)` 会乐观更新本地内存与 SQLite，再异步同步服务端，完成后写入 `state.actionMessage`（仅在首页渲染，专辑页不展示 `actionMessage`），且全局共享单个 `isFavoriteMutationLoading` 布尔锁；
   - `MainActivity.kt` 根部已挂载 `PlaylistNoticeHost`（通过 `state.notifyPlaylist(message, actionLabel, isError, onAction)` 触发），以方案 D 反白 Snackbar 悬停于底栏/迷你播放条之上，天然支持「撤销」动作。

## Goals / Non-Goals

**Goals:**
- 以纯函数层把专辑曲目编号、收藏筛选、多碟过滤（含空碟裁剪）与显隐判定抽离出来，保证单碟与多碟原曲号 100% 稳定且易于单元测试。
- 在 `AlbumDetailSection` 实现符合 `DESIGN.md`（方案 D：无描边 squircle、34dp 筛选芯片、反白高亮、hairline 分隔）的方案 A 交互，同时覆盖竖屏滚过 Hero 吸顶与宽屏双栏布局。
- 让筛选态下的播放（`播放这 M 首`、点单曲行、多碟碟头）与取消收藏「撤销」在在线、离线及快速连点场景下均保持确定、无竞态。

**Non-Goals:**
- 不为专辑详情页新增曲目搜索框或「已下载」筛选芯片。
- 不修改服务端 API、数据库表结构或 `MusicTrack` 模型字段。
- 不改动 Hero 主播放键「在 X 播放」的整张专辑播放语义，不改动歌单页/作品页既有筛选实现。

## Decisions

### 决策 1：抽离纯函数模型，先编号、后筛选，多碟保留原碟曲号并裁剪空碟
- **方案**：新增纯逻辑文件 `app/src/main/java/com/lux032/musicbridge/state/AlbumTrackFilter.kt`（或在 `model`/`music` 对应包，与 `PlaylistEnhancements.kt` 同处 `state` 包保持一致），定义：
  - `NumberedAlbumTrack(val track: MusicTrack, val displayNumber: String)`
  - `FilteredAlbumDiscGroup(val discNumber: Int, val items: List<NumberedAlbumTrack>, val totalDurationMillis: Long)`（并提供 `val tracks: List<MusicTrack>` 派生属性用于构建 `AlbumDiscGroup` 或直接传给播放/队列/下载回调）
  - `shouldShowAlbumFavoriteFilter(totalTrackCount: Int, favoritedTrackCount: Int, isFilterActive: Boolean): Boolean = (totalTrackCount > 1 && favoritedTrackCount > 0) || isFilterActive`
  - `buildAlbumTrackPresentation(tracks: List<MusicTrack>, isMultiDisc: Boolean, favoritesOnly: Boolean)`：
    - 单碟：先按全量 `tracks` 为每首曲目计算 `displayNumber = (track.trackNumber?.takeIf { it > 0 } ?: (index + 1)).toString()`，再按 `favoritesOnly` 过滤；
    - 多碟：先对全量 `tracks.groupByDisc()` 按碟内原始索引计算 `displayNumber = (indexInDisc + 1).toString()`，再对每碟按 `favoritesOnly` 过滤，并丢弃过滤后 `items.isEmpty()` 的空碟，重新汇总每碟 `totalDurationMillis`；
    - 同步输出扁平化的 `visibleTracks: List<MusicTrack>`（保持碟序与曲序），供「播放这 M 首」及筛选态点击单曲行直接查找 `indexOfFirst` 起播。
- **理由**：将原曲号绑定在过滤前，彻底消除 `indexInDisc + 1` 重排缺陷；纯函数零 Android/Compose 依赖，可直接用 JUnit 覆盖所有单碟、多碟、空碟与显隐边界。
- **备选方案**：直接在 `AlbumDetailSection.kt` 的 `LazyListScope.albumTrackItems` 中内联过滤并用 `track.trackNumber` 显示曲号。不采用，因为部分多碟专辑的 `trackNumber` 可能为空或跨碟连续，与当前未筛选态的 `(indexInDisc + 1)` 规则不一致，会造成切换筛选前后同一首歌曲号跳变。

### 决策 2：采用方案 A 单行分段筛选条 + 竖屏顶栏吸顶胶囊，复刻方案 D 视觉语言
- **方案**：
  - **曲目区顶部 `AlbumTrackFilterBar`**：
    - 仅在 `shouldShowAlbumFavoriteFilter(...)` 为 `true` 时渲染。
    - 单行 `Row`（左至右）：`全部 N` 芯片 + `♥ 已收藏 M` 芯片 + `Spacer(weight(1f))` + 仅在 `favoritesOnly && favoritedCount > 0` 时显示的紧凑 tonal 播放键 `▶ 播放这 M 首`（图标用 `palette.accent`，样式对齐 `PlaylistDetailControls.kt` 的结果条播放键）。
    - 芯片采用与 `PlaylistFilterChip` 一致的 34dp 高、10dp 圆角无描边 squircle，选中态为 `KeyColors.Hi` + `keyHiInk()`，未选中态为 `KeyColors.Tonal` + `AppColors.TextPrimary`。为避免窄屏（如 360dp + 大字号）右侧按钮挤压，筛选条左半芯片允许紧凑内边距，播放键采用单行不折行（`maxLines = 1`），必要时在极端字号下退化为 `FlowRow` 或允许播放键自然换到次行而不截断文字。
  - **顶栏吸顶（竖屏）**：
    - 将 `AlbumDetailSection` 顶栏从单 `Box` 升级为 `Row`：左 `BackCircleButton`、中淡入专辑标题（`titleMedium`、`alpha` 由 `isScrolledPastHero` 驱动，与 `PlaylistSection.kt` 的 `firstVisibleItemIndex > 0 || firstVisibleItemScrollOffset > 280` 一致）、右在 `showFilterBar && isScrolledPastHero` 时淡入的快捷收藏胶囊（`♥ 收藏 M` / 反白 `♥ 已收藏 M`），点击直接切换 `favoritesOnly` 并把列表滚回筛选区顶部（或保持自然列表更新）。
  - **宽屏布局（`layoutInfo.isWide`）**：
    - 顶栏仅保留返回键（Hero 已常驻左列，无需顶栏重复标题与吸顶胶囊）；`AlbumTrackFilterBar` 作为右列 `LazyColumn` 首项展示。
  - **筛选态空状态**：
    - 当 `favoritesOnly && visibleTracks.isEmpty()` 时，在曲目位置展示紧凑空状态卡（参考 `PlaylistFilterEmptyState` 样式：48dp tonal 心形圆角方框 + 标题「暂无收藏单曲」+ 副文案 + tonal `LabelKey`「查看全部曲目」），不显示 `▶ 播放这 M 首`。
- **理由**：严格遵循 `DESIGN.md` 按键层级（每屏只有一个主色 `SplitPlayKey`，筛选芯片作为 ToggleKey 仅在选中时反白），在默认态与长专辑滚动态之间达到清晰度与呼吸感平衡。
- **备选方案**：方案 B（单芯片 + 展开第二行结果条）激活后多占一行高度；方案 C（入口仅放顶栏右侧）在 0 收藏与单手触达体验上均弱于方案 A。

### 决策 3：筛选态播放回调与多碟碟头行为统一走可见子集
- **方案**：
  - `AlbumDetailSection` 扩展回调：
    - 保留 `onPlayAlbum: (AlbumTracksResult) -> Unit`（Hero 主键及封面长按菜单始终传完整 `currentTrackResult`）。
    - 新增 `onPlayFilteredTracks: (MusicAlbum, List<MusicTrack>, Int) -> Unit`（或调整 `onPlayTrack` 接收 `(MusicAlbum, List<MusicTrack>, Int)`，由 `AlbumDetailSection` 在全部态传全量 `tracks` 与全量索引、在筛选态传 `visibleTracks` 与子集索引）。采用统一回调 `(album, queueTracks, startIndex)` 可同时服务「播放这 M 首」（`startIndex = 0`）与点击单曲行，减少重复接线。
    - `MainActivity.kt` 中 `onPlayTrack` 直接调用 `state.startSingleTrackPlayback(album, queueTracks, startIndex)`，复用已有本机 ExoPlayer 与 Sonos 队列路由逻辑。
  - 多碟碟头 `AlbumDiscHeaderRow`：
    - 接收过滤后的 `FilteredAlbumDiscGroup`（构造为 `AlbumDiscGroup`）及 `isFiltered: Boolean`。
    - `isFiltered == true` 时，碟头副标题显示 `已收藏 K 首 · 时长`（英文 `K favorites · duration`），碟头 `▶`、`⋮` 加入队列、添加到歌单、下载/删除离线均天然作用于该碟的 `filteredDiscGroup.tracks`。
- **理由**：零新增播放引擎状态，本机播放、Sonos 队列与相似电台续播全部自动兼容。
- **备选方案**：在筛选态下隐藏多碟碟头的 `▶` 和 `⋮` 仅作纯分组标题。不如直接作用于该碟收藏子集直观（用户常只想听「Disc 1 里的收藏人声曲」）。

### 决策 4：显式 `setTrackFavorite` 与 `PlaylistNoticeHost` 撤销条，消除竞态与重复提示
- **方案**：
  - 在 `AppStateLibraryCoordinator` 中补充 `setTrackFavorite(track: MusicTrack, targetFavorite: Boolean, suppressActionMessage: Boolean = false)`（原有 `toggleTrackFavorite` 委托给它），并通过 `TrackFavoriteMutationController` 按 `sourceId:ratingKey` 严格串行化每首曲目的本地 SQLite 写回与远程 HTTP 同步（已派发的远程请求等其完成后再派发最新目标态，派发前的连续翻转合并为最终目标态），外部 `replaceTrackInState` 的本地持久化也经由同一串行通道执行而不重复发远程请求；同时显式处理本地持久化失败结果并按跨曲目最新反馈序号避免旧请求覆写新反馈。
  - 在 `AlbumDetailSection` 中，当用户于 `favoritesOnly == true` 且 `track.isFavorite == true` 时点击某首单曲的 `♥`：
    1. 触发 `setTrackFavorite(track, targetFavorite = false, suppressActionMessage = true)`（乐观移出列表，且不写 `state.actionMessage` 避免冲突）；
    2. 通过回调调用 `state.notifyPlaylist(message = Strings.trackUnfavoritedNotice(track.title), actionLabel = Strings.undo, onAction = { state.setTrackFavorite(track, targetFavorite = true, suppressActionMessage = true) })` 弹出反白撤销条。
  - 若用户在「全部」视图下操作单曲收藏，保持现有 `toggleTrackFavorite` 行为不变。
- **理由**：直接复用全应用统一的 `PlaylistNoticeHost` 反白 Snackbar 视觉规范（见 `DESIGN.md` 歌单编辑与今日推荐撤销约定），避免在专辑页自建第二套 Toast/Snackbar；显式目标态 `targetFavorite` 也杜绝了连续点击时把状态翻反的问题。
- **备选方案**：继续调用 `toggleTrackFavorite` 并在回调里再调一次 `toggleTrackFavorite` 作为撤销。不采用，因为 `toggleTrackFavorite` 会在 `isFavoriteMutationLoading == true` 时直接 `return` 吞掉快速点击的「撤销」，且基于 `!track.isFavorite` 的取反逻辑在极端竞态下可能翻错状态。

### 决策 5：筛选状态生命周期与双语文案
- **方案**：
  - 在 `AlbumDetailSection` 中使用 `rememberSaveable(currentTrackResult.album.sourceId, currentTrackResult.album.ratingKey) { mutableStateOf(false) }` 持有 `favoritesOnly`。
  - 当切换打开另一张专辑时，键变化自动重置为 `false`；停留在同一专辑页旋转屏幕或配置变更时保留当前筛选态；通过 `NavigationEntry` 重新进入时自然从 `false` 开始。
  - 在 `Strings.kt` 中复用已有 `Strings.filterFavorited`（「已收藏 / Favorites」）与 `Strings.playFilteredTracks(count)`（「播放这 N 首 / Play these N」），新增专辑筛选专用中英双语文案（如「全部」「收藏」「查看全部曲目」「暂无收藏单曲」、空状态引导语、多碟筛选碟头副标题与取消收藏撤销提示语）。

## Risks / Trade-offs

- **[快速取消收藏并立刻点「撤销」引发并发网络请求乱序]** → 在 `TrackFavoriteMutationController` 中按 `sourceId:ratingKey` 串行化远程写入并在派发前合并中间翻转，确保已派发请求结束后再以最终 `targetFavorite` 落库与同步；独立远程取消/超时按失败返回而不无限重试，本地持久化失败也会显式上报。
- **[极窄屏或超大字体下，方案 A 单行「全部 N」「已收藏 M」「播放这 M 首」横向拥挤]** → 芯片保持紧凑内边距（`horizontal = 10.dp`）、单行文本不折行；如宽度仍不足，使用 `FlowRow` 允许右侧「播放这 M 首」平滑折到次行而不发生文字截断或按钮挤压。
- **[筛选态中通过通知栏/播放页同步改变曲目收藏状态]** → `AlbumTrackFilterBar` 与列表完全派生自 `currentTrackResult.tracks` 中的 `track.isFavorite`，任何入口的收藏更新都会通过 `replaceTrackInState` 自动反映到计数与筛选列表中；若筛选已开启且收藏数因外部操作归零，同样落入空状态保护而不崩溃。
- **[多碟专辑过滤后只剩 1 张碟时是否仍保留碟头]** → `isMultiDisc` 依据原始整张专辑 `currentTrackResult` 计算而非过滤后子集，因此即使只剩 Disc 3 有收藏曲目，仍保留 `Disc 3` 碟头，让用户清楚这些收藏曲目来自哪一张碟，避免突然丢失碟片上下文。
