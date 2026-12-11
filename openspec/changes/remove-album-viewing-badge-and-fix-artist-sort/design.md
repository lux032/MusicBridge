# Design

## Context

变更动机详见 `proposal.md`。本次改动涉及 MusicBridge 中两个相对独立的区域：

1. **「当前浏览」遗留标识**：`CommonComponents.kt` 中的 `AlbumCoverCard` 接收 `selected: Boolean`，唯一用途是在 `!compact && selected` 时渲染 `Strings.currentViewing`。`MainActivity.kt` 中有 5 处将 `state.selectedAlbum` 透传给 `HomeSection`、`RecentPlayedShelfSection`（未实际使用）、`albumPreviewGridItems`、`AlbumCollectionSection`、`AllAlbumsSection` 和 `ArtistAlbumsSection`。另一方面，`AppState.selectedAlbum` 在 `AppStateLibraryCoordinator` 和 `AppStatePlaybackCoordinator` 的 `resolveAlbumForTrack` 中仍承担元数据兜底职责。
2. **歌手详情页排序退化**：进入歌手页时，界面先展示由本地 SQLite 曲库（经 `/api/v1/sync/albums` 同步，含 `release_date`）构建的 `localSelectedArtist`；随后 `ensureArtistLoaded` 请求 `GET /api/v1/artists/{id}` 并写入 `state.remoteArtist`，而 `AppState.selectedArtist` 优先返回 `remoteArtist`。当服务端 `hydrateAlbums` 未查询 `release_date` 时，`releases[]` 解析出的所有专辑 `releaseDate` 均为 `null`。随后 `ArtistAlbumsSection` 调用 `sortedByRelease(newestFirst = true)`，同年作品的 `releaseSortKey()` 全部退化为 `year * 10_000` 并按 `title.lowercase()` 破平，覆盖了服务端原本按完整发行日期排好的顺序。

## Goals / Non-Goals

**Goals:**
- 彻底移除「当前浏览 / Now Viewing」UI 文案及相关无用的 `selected` / `selectedAlbum` 界面参数透传。
- 确保歌手详情页所有发行分组（专辑、单曲与 EP、精选与现场、参与作品）在连接新版或旧版 `032music-server` 时都能按完整发行日期由新到旧准确排序。

**Non-Goals:**
- 不移除 `AppState.selectedAlbum` 状态字段，不改动播放/曲库协调器中的兜底解析逻辑。
- 不改变专辑分类规则（`classifyArtistAlbum`）或「全部专辑」页面的标题破平排序行为。
- 不在本仓库内修改 `032music-server`（由服务端仓库配套 change `hydrate-album-release-dates` 处理）。

## Decisions

### 决策 1：保留 `AppState.selectedAlbum`，仅清理 UI 层展示与透传
- **方案**：删除 `AlbumCoverCard` 的 `selected` 参数和 `Strings.currentViewing` 文本块，删除 `Strings.currentViewing` 定义，并移除 `HomeSection`、`RecentPlayedShelfSection`、`albumPreviewGridItems`、`AlbumCollectionSection`、`AllAlbumsSection`、`ArtistAlbumsSection` 及其在 `MainActivity`、`SearchSection` 中的透传参数；保持 `AppState.selectedAlbum` 原样不动。
- **理由**：`AppState.selectedAlbum` 仍被 `AppStateLibraryCoordinator` 与 `AppStatePlaybackCoordinator` 用于曲目缺失专辑信息时的兜底回填。只清理 UI 层可零风险彻底去掉遗留标识和死参数。
- **备选方案**：一并删除 `AppState.selectedAlbum` 并改用 `trackResult?.album` 兜底。因超出本次优化边界且可能影响播放队列元数据回退，不采用。

### 决策 2：歌手详情页采用三层发行日期保护机制
- **方案**：
  1. **同响应回填（`Music032Client.fetchArtistDetail`）**：在解析 `releases[]` 时，若存在缺失 `releaseDate` 的条目，利用同一响应中 `albums[]`（由服务端 `albumByIDSelect` 查询，已含 `releaseDate`/`originalReleaseDate`）按 `id` 建立映射并补齐。
  2. **本地同步库回填（`AppStateLibraryCoordinator.ensureArtistLoaded`）**：构建 `state.remoteArtist` 时，对仍缺 `releaseDate` 的条目（主要为不在 `albums[]` 中的「参与作品」），从 `local?.albums` 与 `state.allAlbums`（同 `sourceId`）按 `ratingKey` 回填本地同步好的 `releaseDate`。
  3. **歌手页同键保序（`sortedByRelease` + `ArtistAlbumsSection`）**：为 `sortedByRelease` 增加可选参数（如 `preserveOrderOnTie: Boolean = false`），在 `ArtistAlbumsSection` 中启用保序模式——排序键不同仍按 `releaseSortKey` 降序排，排序键相同时保留原输入顺序，不再按 `title.lowercase()` 重排。
- **理由**：三层分别覆盖不同边界——第 1 层解决旧服务端未同步时的主唱/合作发行；第 2 层解决旧服务端参与作品的日期缺失；第 3 层保证即便某条参与作品既不在 `albums[]` 也尚未同步到本地，也不会把服务端已按完整日期排好的顺序按标题冲乱。待服务端上线 `hydrate-album-release-dates` 后，`releases[]` 直接自带完整日期，三层兜底自然平滑退为无开销保护。
- **备选方案**：在 `ArtistAlbumsSection` 中直接去掉 `sortedByRelease` 完全信任输入顺序。不采用，因为离线或首帧展示的 `localSelectedArtist` 来自 SQLite `ORDER BY year DESC, title ASC`，仍需要客户端按完整 `releaseDate` 排序。

## Risks / Trade-offs

- [在 `fetchArtistDetail` 中扫描 `albums[]` 带来的额外开销] → 仅在 `releases[]` 存在缺失 `releaseDate` 的条目时才从 `albums[]` 提取 `id -> releaseDate` 映射，新版服务端下几乎零开销。
- [本地缓存中的 `releaseDate` 可能滞后于服务端最新手动修改] → 严格遵守优先级：`releases[]` 自带日期 > 同响应 `albums[]` 日期 > 本地同步库日期，仅在前两者为空时才回退到本地缓存。
- [保序模式在两张专辑真实日期完全相同下的确定性] → 本地查询（`getArtistDiscography` / `getAlbumsByArtist`）与服务端 `ArtistDiscography` 均以标题为次级排序条件，因此保留输入顺序在真实同日情况下仍保持稳定的标题顺序。
