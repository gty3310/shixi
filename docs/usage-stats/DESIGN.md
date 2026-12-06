# 匿名使用人数统计（v1.47.0）

需求：用户 2026-12-06 提出「别人装了以后，不登录也想知道有多少人在用」，选定「匿名心跳」方案。

## 做法

1. App 第一次需要时随机生成一个**安装编号**（UUID，例如 `3f2b8c1e-…`），存在本机偏好 `usage_stats`。它与人、手机型号、账号都对不上。
2. 每天第一次打开 App，后台向云端函数 `shixi-ping` 发一次：

   ```json
   {"installId":"3f2b8c1e-9a4d-4e7f-8b21-0c5d6e7f8a9b","versionCode":73,"versionName":"1.47.0"}
   ```

   失败静默、不打扰；只有云端回 2xx 才记「今天发过了」，否则下次打开再试。
3. 云端往 `public.app_pings` 插一行，主键 `(install_id, day)`，`day` 是**服务端**按东八区算的日子。同一天重发只会更新版本号，不会多一行。
4. 人数全部由视图现算：`app_usage_summary`（今天／近 7 天／近 30 天／累计）、`app_usage_daily`（每天）、`app_usage_versions`（大家停在哪个版本）。

## 口径与红线

- 与红线一同一思路：表里只记「事件」（某编号某天出现过），**没有任何计数器字段**；去重靠主键，天然幂等。
- 它不是练习统计，不碰 `records.json` / `chapter_stats.json` / `PassCounter`，`tools/check_single_writer.sh` 绿灯。
- 数字是「大概」：卸载重装、清除数据会生成新编号（算成新的一台）；关掉开关的人不计入。Android 备份恢复到新手机时编号会跟着走（同一人仍算一台）。

## 隐私

- 只发编号、versionCode、versionName 三样；云端多出来的字段一律丢弃。
- 不存 IP、不存 User-Agent，函数日志不打编号。
- 表与视图对 App 的 publishable key 和登录用户一律 `revoke`，只能在 Supabase 后台看。
- 设置 → 关于 →「匿名统计使用人数」可关，默认开；帮助页常见问题里写明会发什么。

## 部署状态

**2026-12-06 已部署**（Claude 经 Supabase 管理接口代操作，令牌只限 shixi 项目）：建表 SQL 已执行（`anon`/`authenticated` 对表与视图零权限已核）；`shixi-ping` 已部署（verify_jwt 关）；线上实测——合法上报 200 并落行、同日重发不多行、坏编号 400、GET 405；测试行已删，表为空。

## 部署（所有者在 Supabase 后台做一次）（以下留作重建参考）

和 AI 记遍数是**同一个 Supabase 项目**、同一把 publishable key，App 端不需要任何新密钥。

1. Supabase 后台 → SQL Editor，整段执行 `supabase/migrations/20261206000000_app_pings.sql`。
2. 部署函数：`supabase functions deploy shixi-ping --no-verify-jwt`（`SUPABASE_URL` 与 `SUPABASE_SERVICE_ROLE_KEY` 由平台自动注入，不用配）。
3. 自测：`curl -X POST <项目URL>/functions/v1/shixi-ping -H 'Content-Type: application/json' -d '{"installId":"00000000-0000-4000-8000-000000000000","versionCode":1,"versionName":"test"}'` 应回 `{"ok":true,...}`；测完在 SQL Editor 删掉这行：`delete from app_pings where install_id='00000000-0000-4000-8000-000000000000';`

函数没部署前，App 发出的请求会得到 404，静默失败、不影响任何功能；部署后第二天起数据就会进来。

## 看人数

Supabase 后台 → SQL Editor：

```sql
select * from app_usage_summary;          -- 今天 / 近7天 / 近30天 / 累计
select * from app_usage_daily limit 30;   -- 每天多少台
select * from app_usage_versions;         -- 各版本有多少台
```

## 验收

- `tools/usage_harness/UsagePingHarness.java`：25/25（编号合法性、今天发不发、东八区日子、2xx 判定、请求体逐字与转义）。
- `node --test --experimental-strip-types supabase/functions/shixi-ping/contract.test.ts`：6/6（字段校验、多余字段丢弃、东八区切日）。
- 云端线上实测通过（见「部署状态」）。
- 未验（如实）：本机无 Android SDK，未整包构建；`UsageReporter` 仅对 Android 桩类做了编译检查，待发版构建后真机确认 App 端确实上报（打开 App 后查 `app_usage_summary` 的 today 应 +1）。
