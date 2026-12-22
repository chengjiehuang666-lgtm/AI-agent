#!/usr/bin/env bash
# Knova 前端重新部署（只换 nginx 静态文件，不动后端/数据库/容器配置）
# 前置：本地已 npm run build；SSH 密钥 ~/.ssh/nexora_aws 可用。
# 用法：KNOVA_SSH_HOST=ubuntu@服务器IP KNOVA_BASE_URL=http://服务器IP bash deploy/deploy-frontend.sh
set -euo pipefail
cd "$(dirname "$0")/.."

HOST="${KNOVA_SSH_HOST:-ubuntu@YOUR_SERVER_IP}"
SSH="ssh -i $HOME/.ssh/nexora_aws -o BatchMode=yes"

test -f frontend/dist/index.html || { echo "frontend/dist 不存在，先 npm run build"; exit 1; }

echo "== 备份服务器旧 dist 到 ~/knova/frontend/dist.bak-prev"
$SSH "$HOST" 'rm -rf ~/knova/frontend/dist.bak-prev && cp -r ~/knova/frontend/dist ~/knova/frontend/dist.bak-prev'

echo "== 同步新 dist"
rsync -az --delete -e "$SSH" frontend/dist/ "$HOST:~/knova/frontend/dist/"

echo "== 修权限（上次联调 nginx 403 就是 dist 权限问题）"
$SSH "$HOST" 'chmod -R a+rX ~/knova/frontend/dist'

echo "== 验证页面与新包"
curl -sf ${KNOVA_BASE_URL:-http://YOUR_SERVER_IP}/ -o /tmp/knova-index.html
ASSET=$(grep -o 'assets/index-[^"]*\.js' /tmp/knova-index.html | head -1)
echo "线上 JS: $ASSET"
curl -sf "${KNOVA_BASE_URL:-http://YOUR_SERVER_IP}/$ASSET" -o /tmp/knova-online.js
if grep -q '/api/chat' /tmp/knova-online.js; then
  echo "新包已上线（含真接口路径 /api/chat）"
else
  echo "警告：线上包未包含 /api/chat，检查同步"; exit 1
fi
echo "部署完成：${KNOVA_BASE_URL:-http://YOUR_SERVER_IP}/"
