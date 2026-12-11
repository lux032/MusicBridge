# Tasks

## 1. 移除「当前浏览」专辑卡片遗留标识

- [x] 1.1 在 `app/src/main/java/com/lux032/musicbridge/ui/components/CommonComponents.kt` 中移除 `AlbumCoverCard` 的 `selected` 参数及 `Strings.currentViewing` 文本渲染块，并在 `app/src/main/java/com/lux032/musicbridge/core/Strings.kt` 中删除未使用的 `currentViewing`；验证全仓库不再存在 `currentViewing` 引用。
- [x] 1.2 清理 `HomeSection.kt`（`HomeSection`、`RecentPlayedShelfSection`、`albumPreviewGridItems`、`AlbumCollectionSection`、`AllAlbumsSection`）、`ArtistSection.kt`（`ArtistAlbumsSection`）、`SearchSection.kt` 与 `MainActivity.kt` 中无用的 `selectedAlbum` / `selected` UI 透传参数，同时保留 `AppState.selectedAlbum`；运行 `./gradlew :app:compileDebugKotlin` 验证编译通过。

## 2. 保留完整发行日期并修复歌手详情页排序

- [x] 2.1 修改 `app/src/main/java/com/lux032/musicbridge/music/Music032Client.kt` 的 `fetchArtistDetail`，在 `releases[]` 缺失 `releaseDate` 时用同响应 `albums[]` 按 `id` 回填，并在 `app/src/test/java/com/lux032/musicbridge/music/Music032ArtistApiTest.kt` 补充单元测试验证缺失回填与 `releases[]` 自带日期优先逻辑；运行 `./gradlew :app:testDebugUnitTest --tests "*Music032ArtistApiTest"` 验证通过。
- [x] 2.2 修改 `app/src/main/java/com/lux032/musicbridge/state/AppStateLibraryCoordinator.kt` 的 `ensureArtistLoaded`，在构建 `remoteArtist` 时从本地同步专辑（`local?.albums` / `state.allAlbums`）回填仍缺失的 `releaseDate`；更新 `app/src/main/java/com/lux032/musicbridge/model/AppModels.kt` 的 `sortedByRelease` 与 `app/src/main/java/com/lux032/musicbridge/ui/sections/ArtistSection.kt` 的 `ArtistAlbumsSection`，在同键并列时保留输入顺序；并在 `app/src/test/java/com/lux032/musicbridge/model/AlbumReleaseSortTest.kt` 补充同一年 12 月排在 1 月之前及同键保序的单元测试，运行 `./gradlew :app:testDebugUnitTest --tests "*AlbumReleaseSortTest"` 验证通过。

## 3. 全量回归验证

- [ ] 3.1 运行完整单元测试套件 `./gradlew :app:testDebugUnitTest`，确认所有测试全部通过且无回归。
