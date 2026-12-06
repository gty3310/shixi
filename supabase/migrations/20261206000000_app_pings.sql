-- 弦歌（时习）匿名使用人数统计。设计：docs/usage-stats/DESIGN.md
-- 在 Supabase 后台 SQL Editor 整段执行一次即可（可重复执行）。
--
-- 一张事件表：某安装编号某天出现过 = 一行。主键 (install_id, day) 保证幂等。
-- 没有任何计数器字段；人数一律由下面的视图现算。

create table if not exists public.app_pings (
  install_id    uuid        not null,
  day           date        not null,  -- 东八区日子，由 shixi-ping 函数按服务端时间填
  version_code  integer     not null,
  version_name  text        not null,
  created_at    timestamptz not null default now(),
  primary key (install_id, day)
);

create index if not exists app_pings_day_idx on public.app_pings (day);

-- 只许 shixi-ping 函数（service_role）写；App 的 publishable key 与登录用户一律读写不了。
alter table public.app_pings enable row level security;
revoke all on public.app_pings from anon, authenticated;

-- ---------- 派生视图（只读、现算；只给后台看，不对 App 开放） ----------

-- 每天有多少台手机打开过
create or replace view public.app_usage_daily
with (security_invoker = true) as
select day, count(*) as active_installs
from public.app_pings
group by day
order by day desc;

-- 总览：今天 / 近 7 天 / 近 30 天 / 累计装机
create or replace view public.app_usage_summary
with (security_invoker = true) as
with today as (select (now() at time zone 'Asia/Shanghai')::date as d)
select
  (select count(distinct install_id) from public.app_pings, today where day = today.d)            as today,
  (select count(distinct install_id) from public.app_pings, today where day > today.d - 7)       as last_7_days,
  (select count(distinct install_id) from public.app_pings, today where day > today.d - 30)      as last_30_days,
  (select count(distinct install_id) from public.app_pings)                                       as all_time;

-- 近 30 天在用的手机各自停在哪个版本（看大家升没升级）
create or replace view public.app_usage_versions
with (security_invoker = true) as
with latest as (
  select distinct on (install_id) install_id, version_code, version_name
  from public.app_pings
  where day > (now() at time zone 'Asia/Shanghai')::date - 30
  order by install_id, day desc
)
select version_code, version_name, count(*) as installs
from latest
group by version_code, version_name
order by version_code desc;

revoke all on public.app_usage_daily, public.app_usage_summary, public.app_usage_versions
  from anon, authenticated;
