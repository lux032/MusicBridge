# Tasks

## 1. 专辑收藏筛选纯逻辑与多碟原曲号保留

- [x] 1.1 新增 `app/src/main/java/com/lux032/musicbridge/state/AlbumTrackFilter.kt`，实现 `NumberedAlbumTrack`、`FilteredAlbumDiscGroup`、`AlbumTrackPresentation`、`shouldShowAlbumFavoriteFilter` 与 `buildAlbumTrackPresentation`（先编号后过滤，单碟保留原 `trackNumber`/索引序号，多碟保留原碟内曲号、自动隐藏 0 收藏空碟并重算碟时长，同时输出扁平 `visibleTracks`）；新增单元测试 `app/src/test/java/com/lux032/musicbridge/state/AlbumTrackFilterTest.kt` 覆盖单碟、多碟空碟裁剪、原曲号保留、1 首单曲碟与 0 收藏/激活态显隐规则，并运行 `./gradlew :app:testDebugUnitTest --tests "*AlbumTrackFilterTest"` 验证全部通过。

## 2. 确定性单曲收藏写回与撤销提示链路

- [x] 2.1 在 `app/src/main/java/com/lux032/musicbridge/state/AppStateLibraryCoordinator.kt` 与 `app/src/main/java/com/lux032/musicbridge/state/AppState.kt` 中新增 `setTrackFavorite(track, targetFavorite, suppressActionMessage = false)` 并让现有 `toggleTrackFavorite` 委托调用，按 `sourceId:ratingKey` 取消同曲目未完成旧同步任务以保证筛选态「取消收藏 → 立即撤销」不被阻塞或乱序翻反，保留离线本地更新逻辑；补充单元测试验证显式目标态与连续取消/撤销行为，运行 `./gradlew :app:compileDebugKotlin` 与相关单测验证通过。

## 3. 专辑页方案 A 分段筛选 UI、顶栏吸顶与宽屏接线

- [x] 3.1 在 `app/src/main/java/com/lux032/musicbridge/core/Strings.kt` 中复用 `filterFavorited` 与 `playFilteredTracks`，补充专辑筛选双语文案（`全部`、顶栏快捷胶囊文案、筛选空状态标题/引导/「查看全部曲目」、多碟筛选副标题与取消收藏撤销提示），运行 `./gradlew :app:testDebugUnitTest --tests "*StringsLocaleTest"` 验证中英文切换正常。
- [x] 3.2 更新 `app/src/main/java/com/lux032/musicbridge/ui/sections/AlbumDetailSection.kt`：使用 `rememberSaveable(album.sourceId, album.ratingKey)` 维护 `favoritesOnly` 状态；新增符合方案 D 无描边 squircle 规范的 `AlbumTrackFilterBar`（`全部 N` / `♥ 已收藏 M` + 选中收藏时右侧 `▶ 播放这 M 首`，窄屏/大字号下防截断换行）与筛选空状态组件；升级竖屏顶栏在滚过 Hero 后淡入专辑标题与快捷收藏胶囊；宽屏将筛选条放在右列曲目顶部；适配单碟与多碟筛选渲染（保留原曲号、隐藏空碟、碟头副标题及 `▶`/`⋮` 作用于该碟收藏子集）并保持 Hero 主键播整张专辑；运行 `./gradlew :app:compileDebugKotlin` 验证编译通过。
- [x] 3.3 更新 `app/src/main/java/com/lux032/musicbridge/ui/MainActivity.kt` 中 `AlbumDetailSection` 的播放与收藏接线：支持按当前可见列表（全量或收藏子集）及起播索引调用 `state.startSingleTrackPlayback`，并在筛选态取消单曲收藏时调用 `setTrackFavorite(..., targetFavorite = false, suppressActionMessage = true)` 同时经 `state.notifyPlaylist` 弹出附带「撤销」的反白 Snackbar；同步在 `DESIGN.md` 补充专辑详情页收藏单曲筛选设计说明；运行 `./gradlew :app:compileDebugKotlin` 验证编译通过。

## 4. 全量回归验证

- [x] 4.1 运行完整单元测试套件 `./gradlew :app:testDebugUnitTest`，确认所有新增与既有测试全部通过且无回归。
