// 运行：node --test --experimental-strip-types supabase/functions/shixi-ping/contract.test.ts
import test from "node:test";
import assert from "node:assert/strict";
import { dayInShanghai, toRow, validatePing } from "./contract.ts";

const ID = "3f2b8c1e-9a4d-4e7f-8b21-0c5d6e7f8a9b";

test("合法上报通过", () => {
  const v = validatePing({ installId: ID, versionCode: 73, versionName: "1.47.0" });
  assert.deepEqual(v, { ok: true, installId: ID, versionCode: 73, versionName: "1.47.0" });
});

test("多余字段被丢弃，不进入行", () => {
  const v = validatePing({ installId: ID, versionCode: 73, versionName: "1.47.0", phone: "x" });
  assert.equal(v.ok, true);
  if (v.ok) {
    const row = toRow(v, new Date("2026-12-06T00:00:00Z"));
    assert.deepEqual(Object.keys(row).sort(), ["day", "install_id", "version_code", "version_name"]);
  }
});

test("非法 installId 拒收", () => {
  for (const bad of [undefined, "", "abc", ID.toUpperCase(), ID + "0", 123]) {
    assert.equal(validatePing({ installId: bad, versionCode: 1, versionName: "1" }).ok, false);
  }
});

test("非法版本拒收", () => {
  assert.equal(validatePing({ installId: ID, versionCode: 0, versionName: "1" }).ok, false);
  assert.equal(validatePing({ installId: ID, versionCode: 1.5, versionName: "1" }).ok, false);
  assert.equal(validatePing({ installId: ID, versionCode: "73", versionName: "1" }).ok, false);
  assert.equal(validatePing({ installId: ID, versionCode: 73, versionName: "" }).ok, false);
  assert.equal(validatePing({ installId: ID, versionCode: 73, versionName: "<script>" }).ok, false);
  assert.equal(validatePing({ installId: ID, versionCode: 73, versionName: "x".repeat(33) }).ok, false);
});

test("非对象拒收", () => {
  for (const bad of [null, [], "s", 1]) assert.equal(validatePing(bad).ok, false);
});

test("日子按东八区切", () => {
  assert.equal(dayInShanghai(new Date("2026-12-06T15:59:59Z")), "2026-12-06");
  assert.equal(dayInShanghai(new Date("2026-12-06T16:00:00Z")), "2026-12-07");
  assert.equal(dayInShanghai(new Date("2026-12-31T16:30:00Z")), "2027-01-01");
});
