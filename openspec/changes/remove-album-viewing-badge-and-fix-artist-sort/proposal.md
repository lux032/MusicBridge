# Proposal

## Why

当前 MusicBridge 在专辑与歌手浏览体验上存在两个问题：

1. 点击专辑进入详情页并返回后，原页面（全部专辑、收藏专辑、最近添加）的专辑卡片下方仍会残留早期开发遗留的「当前浏览 / Now Viewing」文字标识，干扰网格视觉整洁度。
2. 歌手详情页中同一年份内的作品排序异常（例如今年 1 月发行的单曲排在今年 12 月发行的单曲之前），原因是远程歌手详情接口返回的 `releases[]` 缺失 `releaseDate`，覆盖了本地已同步的完整发行日期，导致客户端执行 `sortedByRelease(newestFirst = true)` 时退化为仅按年份排序，并在同一年内按标题字母升序打散了原本的发行先后顺序。

## What Changes

- 移除 `AlbumCoverCard` 中早期遗留的「当前浏览 / Now Viewing」文字展示与 `selected` 参数，删除不再引用的 `Strings.currentViewing`，并清理各专辑浏览页面和 `MainActivity` 中无用的 `selectedAlbum` / `selected` UI 透传（保留 `AppState.selectedAlbum` 给内部播放与曲库兜底逻辑）。
- 修复并加固歌手详情页的发行日期保留与排序链路：
  - 在 `Music032Client.fetchArtistDetail` 解析 `releases[]` 时，若条目缺少 `releaseDate`，用同一响应中的 `albums[]` 按 `id` 回填。
  - 在 `AppStateLibraryCoordinator.ensureArtistLoaded` 构造 `remoteArtist` 时，对仍缺少 `releaseDate` 的条目（如不在 `albums[]` 中的「参与作品」），从本地已同步专辑回填。
  - 在歌手详情页按发行日期降序排序时，确保同一年内按完整月/日倒序排列（如 12 月在 1 月前），并在同键并列（如双方均只有年份精度）时保留输入顺序，避免按标题字母冲乱服务端已排好的顺序；同时补充单元测试。

## Capabilities

### New Capabilities
- `album-browsing-cards`: 规范曲库网格、横向货架与合集页中的专辑封面卡片呈现行为，确保进入专辑详情返回后不在卡片下方残留「当前浏览」选择标识。
- `artist-discography-sorting`: 规范歌手详情页各类发行分组（专辑、单曲与 EP、精选与现场、参与作品）的完整发行日期保留与按发行日期从新到旧排序行为。

### Modified Capabilities
<!-- 无 -->

## Impact

- 涉及 UI 文件：`CommonComponents.kt`、`Strings.kt`、`HomeSection.kt`、`ArtistSection.kt`、`SearchSection.kt`、`MainActivity.kt`。
- 涉及网络与状态文件：`Music032Client.kt`、`AppStateLibraryCoordinator.kt`、`AppModels.kt`。
- 涉及测试文件：`Music032ArtistApiTest.kt`、`AlbumReleaseSortTest.kt`。
- 可与 `032music-server` 的配套变更 `hydrate-album-release-dates` 协同工作，同时也兼容尚未升级的旧版服务端。
