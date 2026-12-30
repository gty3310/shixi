# 怎么把一个 Java 类转进 shared

样板：提交里 `PassMonitor.kt`、`SentenceCoord.kt`、`LoopMode.kt` 三个文件。

## 准备

- JDK 17（21 也能跑检查，但打安装包只能用 17）、Python 3、curl。不需要 Android SDK，也不需要装 Gradle。
- 先跑一次 `tools/check_all.sh`，确认起点是绿的。首次要下载约 140 MB，之后约半分钟。

## 步骤

1. 看清类的调用方：`grep -rnw 类名 app/src tools shared/src --include=*.java --include=*.kt`。
2. 在 `shared/src/commonMain/kotlin/com/ti/songdu/`（`recite` 子包同理）建同名 `.kt`，**逐行对照着转**。不趁机改逻辑，看着像 bug 的也照搬，记进交接。
3. 注释原样带过去，里面记着规则的来历。`{@link X}` 改 `[X]`。
4. `git rm` 掉旧 Java 文件。同名类两边都在会冲突。
5. `tools/check_all.sh 相关字样` 快速看，最后不带参数全跑一遍，再跑 `tools/kmp/build_shared.sh --ios`。
6. 有状态或算法复杂的类要**新旧对拍**：照 `tools/kmp/PassMonitorDiff.java` 写随机输入程序，用 `tools/kmp/diff.sh` 跑。对拍程序一起提交。

## Java 怎么照旧调用 Kotlin

| Java 里的用法 | Kotlin 里要写 |
|---|---|
| `X.foo()` 静态方法 | `companion object` 里加 `@JvmStatic`；整类都是静态的用 `object` ＋ `@JvmStatic` |
| `x.field` 直接读字段 | `@JvmField val/var` |
| `X.CONST` | `const val`；非基本类型用 `@JvmField val` |
| 少传参数 | 写出重载，或 `@JvmOverloads` |
| 可能传 `null` | 参数写成 `String?`。漏了会在运行时崩溃，编译不报 |
| `x.name()` 这种方法 | 写 `fun name()`，不要改成属性，否则 Java 那边变成 `getName()` |

## 换掉 java.*

| 原来 | 换成 |
|---|---|
| `UUID.randomUUID().toString()` | `Uuid.random().toString()`（`kotlin.uuid`） |
| `String.format`、`Locale` | 手写拼接。保留几位小数要自己取整，**对拍确认进位一致** |
| `BigDecimal` HALF_UP | 用整数算，对拍 |
| `java.util.regex` | `Regex`。两边引擎不同：别用占有量词，`\w`、`\b` 对中文的表现要写用例 |
| `org.json`、`LocalDate` | 见任务 04 定下的写法 |
| `File`、`InputStream` | 不进 shared。把读写留在安卓侧，规则部分只收发字符串或字节 |
| `System.currentTimeMillis()` | 由调用方传进来 |

## 容易踩的坑

- 整数除法、`(int)` 截断与 Java 相同；但 `long`→`int` 要写 `.toInt()`，`max(0, 长整数)` 要写 `0L`。
- `==` 在 Kotlin 是比内容。原 Java 若用 `==` 比对象本身，要写 `===`。
- `switch` 漏写 `break` 的贯穿要保留原效果。
- `char` 与 `int` 互转写 `.code` / `.toChar()`。遍历汉字时注意生僻字占两个 `char`，两边一致即可。
- `HashMap` 的遍历次序不能依赖；原来是 `LinkedHashMap` 的用 `linkedMapOf`。
- 可变字段判空后不能直接用，先存进局部变量。
- 换行开头的 `+`、`-` 会被当成新语句，运算符留在上一行末尾。`&&`、`||` 没这个问题。

## 出错怎么看

`check_all.sh` 只打结论，细节在 `build/check/logs/名字.log`。下载遇到 429 是官方源限流，脚本会自动改用镜像，过一会儿重跑即可。
