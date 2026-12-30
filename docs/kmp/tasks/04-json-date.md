状态：待做
依赖：01

# 04 JSON 与日期的共用底子

06–09 都等这一张。先定写法，再拿 `Playlist` 做样板。

## 定下的方向

- JSON 用 `kotlinx-serialization-json` 的 `JsonObject` 手动读写，不用自动映射：旧数据缺字段、类型不对时，要和原来 `org.json` 的 `optXxx` 表现一样。
- 日期用 `kotlinx-datetime` 的 `LocalDate`。安卓侧还拿着 `java.time.LocalDate` 的，在调用处用库自带的转换函数。
- shared 对外只收发 JSON **字符串**，不把 `JsonObject` 露给 Java。

## 要做

1. `shared/build.gradle.kts` 加这两个库，选与 Kotlin 2.4.21 相配的稳定版。确认 `check_all.sh` 与 iOS 编译照过。
2. 写 `JsonCompat.kt`：`optString/optInt/optLong/optDouble/optBoolean/optObject/optArray`。逐个核对 `org.json` 的宽容规则：字符串 `"3"` 读成数字、数字读成字符串、`null`、缺字段。写成 harness。
3. 转 `Playlist`。现在是 `toJson(): JSONObject` 和 `fromJson(JSONObject)`，改收发字符串，并改调用方 `PlaylistStore`、`AiPassPlanner` 等。
4. `ChapterStatLine`、`SuggestBadgePolicy` 只用到日期，一并转，作日期的样板。
5. 把最终写法补进 `../recipe.md` 的表里。

## 验收

- 旧版写出的列表 JSON，新版读得出，再写回去旧版也读得出。键名、嵌套、数字类型一致，键的次序可以不同。
- PlaylistHarness、ChapterStatHarness 全过。harness 因签名改动需要改调用方式的，只改调用，不改预期。

## 交接
