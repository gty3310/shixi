#!/bin/bash
# 书仓双推：本地书仓克隆先推 Gitee 主仓，再把文字侧快照同步到 GitHub 公开镜像仓。
#
# 用法：bash tools/push_books_mirror.sh [仓名…]（缺省三仓全推）
# 本地布局（2026-12-06 建）：
#   ~/workspace/shixi-mirror/<仓名>                 Gitee 主仓克隆（origin=gitee, github=镜像仓）
#   ~/workspace/shixi-mirror/.github-mirrors/<仓名> GitHub 镜像快照仓（origin=github）
# Gitee 推送走操作者自己的推送凭据（见 WORKFLOW.md「令牌工作流」），本脚本不含任何令牌。
#
# 红线：诵读音频是他人录音、授权未定——audio/ 与 *.mp3 只进 Gitee 私有仓，
# 绝不进 GitHub 公开镜像。镜像仓另有自有文件 MIRROR.md 与 LICENSE，每次同步后按模板恢复。
set -eu
BASE="$HOME/workspace/shixi-mirror"
if [ $# -gt 0 ]; then REPOS="$*"; else REPOS="shixi-catalog shixi-lunyu shixi-zhongyong"; fi

write_templates() {
  cat > "$1/MIRROR.md" <<'EOF'
# 弦歌（时习）书库 · GitHub 镜像

这是「弦歌（时习 Shixi）」App 在线书库的 GitHub 镜像仓，供海外用户下载书包。
主仓在 Gitee（私有），本镜像与主仓的文字侧文件逐字节一致，由双推脚本同步保鲜。

- 经典原文属公有领域；内容包、字幕、注释等整理成果遵循 CC BY-NC-SA 4.0（见 LICENSE）。
- 诵读音频是他人录音、授权未定，按作者定下的规矩不进入公开镜像：本仓不含 audio/ 下的录音文件。
- App 本体开源在 https://github.com/gty3310/shixi
EOF
  cat > "$1/LICENSE" <<'EOF'
本仓库内容遵循 Creative Commons 署名—非商业性使用—相同方式共享 4.0 国际许可协议
（CC BY-NC-SA 4.0）。

您可以自由地：
- 分享：以任何媒介或格式复制、发行本作品
- 改编：重新编排、转换本作品，或以本作品为基础进行创作

但须遵守以下条件：
- 署名：您必须给出适当的署名（郭天宇 / Ti Guo），提供指向本许可的链接，
  并标明是否对原作品作了修改
- 非商业性使用：您不得将本作品用于商业目的
- 相同方式共享：若您改编本作品，必须按本许可协议分发您的改编成果

其中经典原文（如《论语》《中庸》本文）属公有领域，不受上述条件限制；
本许可适用于本仓库的整理成果（内容包、字幕切分、注释汇编等）。

完整许可文本见：
https://creativecommons.org/licenses/by-nc-sa/4.0/legalcode
中文概要见：
https://creativecommons.org/licenses/by-nc-sa/4.0/deed.zh-hans

源代码仓库：https://github.com/gty3310/shixi
EOF
}

for repo in $REPOS; do
  src="$BASE/$repo"
  dst="$BASE/.github-mirrors/$repo"
  echo "== $repo → Gitee 主仓"
  git -C "$src" push origin master
  echo "== $repo → GitHub 镜像（仅文字侧）"
  rsync -a --delete --exclude='.git' --exclude='audio/' --exclude='*.mp3' "$src"/ "$dst"/
  write_templates "$dst"
  git -C "$dst" add -A
  if git -C "$dst" diff --cached --quiet; then
    echo "   镜像无变化"
  else
    git -C "$dst" commit -q -m "镜像：与 Gitee 主仓文字侧内容同步（不含诵读音频，授权未定不公开）"
    git -C "$dst" push -q origin master
    echo "   镜像已同步并推送"
  fi
done
echo "双推完成"
