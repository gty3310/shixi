// shixi-ping — 弦歌（时习）App「匿名使用人数统计」的接收函数（Supabase Edge Function）
//
// 设计：docs/usage-stats/DESIGN.md。
// App 每天第一次打开时 POST 一次 { installId, versionCode, versionName }：
// installId 是 App 首次打开随机生成的 UUID，与人、设备都对不上。
// 本函数校验后往 public.app_pings 插一行（主键 install_id + day，东八区日子）：
// 同一天重复上报只更新版本号，不会多出一行——幂等，没有任何计数器；
// 日活／月活／总装机量全部由视图从这张表现算。
//
// 隐私：不存 IP、不存 User-Agent、不在日志里打 installId；
// 只收上面三个字段，请求里多出来的字段一律丢弃。
//
// 部署：
//   1) 在 Supabase SQL Editor 执行 supabase/migrations/20261206000000_app_pings.sql
//   2) supabase functions deploy shixi-ping --no-verify-jwt
//      （与 shixi-chat 同口径：App 带的是 publishable key，不是 JWT）
// 依赖的环境变量（Supabase 自动注入，无需手配）：SUPABASE_URL、SUPABASE_SERVICE_ROLE_KEY。
// service_role 只在本函数里用，永不进 App、永不进仓库。

import { toRow, validatePing } from "./contract.ts";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const MAX_BODY = 1024;

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers":
    "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS, "Content-Type": "application/json" },
  });
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { headers: CORS });
  if (req.method !== "POST") return json({ ok: false, reason: "method" }, 405);
  if (!SUPABASE_URL || !SERVICE_ROLE_KEY) {
    console.error("shixi-ping: missing SUPABASE_URL / SERVICE_ROLE_KEY");
    return json({ ok: false, reason: "not_configured" }, 500);
  }

  const text = await req.text();
  if (text.length > MAX_BODY) return json({ ok: false, reason: "too_large" }, 413);
  let raw: unknown;
  try {
    raw = JSON.parse(text);
  } catch {
    return json({ ok: false, reason: "bad_json" }, 400);
  }
  const v = validatePing(raw);
  if (!v.ok) return json({ ok: false, reason: v.error }, 400);

  const row = toRow(v, new Date());
  const res = await fetch(
    `${SUPABASE_URL}/rest/v1/app_pings?on_conflict=install_id,day`,
    {
      method: "POST",
      headers: {
        "apikey": SERVICE_ROLE_KEY,
        "Authorization": `Bearer ${SERVICE_ROLE_KEY}`,
        "Content-Type": "application/json",
        "Prefer": "resolution=merge-duplicates,return=minimal",
      },
      body: JSON.stringify(row),
    },
  );
  if (!res.ok) {
    console.error(`shixi-ping: insert failed status=${res.status}`);
    return json({ ok: false, reason: "store_failed" }, 502);
  }
  return json({ ok: true, day: row.day });
});
