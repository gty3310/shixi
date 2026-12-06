// shixi-ping 的纯逻辑契约（无 Deno/网络依赖，node --test 直驱）。
// 设计：docs/usage-stats/DESIGN.md

export type PingRow = {
  install_id: string;
  day: string; // YYYY-MM-DD（东八区）
  version_code: number;
  version_name: string;
};

export type Validated =
  | { ok: true; installId: string; versionCode: number; versionName: string }
  | { ok: false; error: string };

const UUID_RE =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const VERSION_NAME_RE = /^[0-9A-Za-z.\-+_]{1,32}$/;

/** 校验客户端上报体；只收三个字段，其余一律忽略、不入库。 */
export function validatePing(raw: unknown): Validated {
  if (typeof raw !== "object" || raw === null || Array.isArray(raw)) {
    return { ok: false, error: "body must be an object" };
  }
  const b = raw as Record<string, unknown>;
  const installId = b.installId;
  if (typeof installId !== "string" || !UUID_RE.test(installId)) {
    return { ok: false, error: "bad installId" };
  }
  const versionCode = b.versionCode;
  if (
    typeof versionCode !== "number" || !Number.isInteger(versionCode) ||
    versionCode < 1 || versionCode > 1_000_000
  ) {
    return { ok: false, error: "bad versionCode" };
  }
  const versionName = b.versionName;
  if (typeof versionName !== "string" || !VERSION_NAME_RE.test(versionName)) {
    return { ok: false, error: "bad versionName" };
  }
  return { ok: true, installId, versionCode, versionName };
}

/** 统计口径的「哪一天」：一律按东八区（App 用户在国内），以服务端时间为准。 */
export function dayInShanghai(now: Date): string {
  const t = new Date(now.getTime() + 8 * 3600 * 1000);
  return t.toISOString().slice(0, 10);
}

export function toRow(v: Extract<Validated, { ok: true }>, now: Date): PingRow {
  return {
    install_id: v.installId,
    day: dayInShanghai(now),
    version_code: v.versionCode,
    version_name: v.versionName,
  };
}
