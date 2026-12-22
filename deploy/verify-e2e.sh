#!/usr/bin/env bash
# Knova 前端接真接口后的端到端验证（部署后运行）：
# 注册临时账号 → 普通用户建库应 403 → 数据库提升管理员 → 重新登录
# → 建知识库 → 上传文档 → 轮询到 DONE → 模型配置保存/回读（Key 不回显）
# → 清理（删知识库/模型配置/临时账号）→ 内存账。
# 临时密码随机生成、不打印；数据库口令只在服务器 .env 内读取、不回显。
# 用法：bash deploy/verify-e2e.sh
set -euo pipefail

BASE="${KNOVA_BASE_URL:-http://YOUR_SERVER_IP}"
HOST="${KNOVA_SSH_HOST:-ubuntu@YOUR_SERVER_IP}"
SSH="ssh -i $HOME/.ssh/nexora_aws -o BatchMode=yes"
TMP_USER="knova_e2e_$(date +%s)"
TMP_PASS="$(openssl rand -hex 12)"
KB_ID=""

json_get() { python3 -c "import sys,json;d=json.load(sys.stdin);print(eval(sys.argv[1]))" "$1"; }

psql_remote() {
  $SSH "$HOST" "cd ~/knova && set -a && . ./.env && docker exec -e PGPASSWORD=\"\$POSTGRES_PASSWORD\" knova-postgres psql -U \"\${POSTGRES_USER:-knova}\" -d \"\${POSTGRES_DB:-knova}\" -tAc \"$1\""
}

cleanup() {
  echo "== 清理测试数据"
  if [ -n "$KB_ID" ] && [ -n "${TOKEN:-}" ]; then
    curl -sf -X DELETE "$BASE/api/knowledge-bases/$KB_ID" -H "Authorization: Bearer $TOKEN" >/dev/null || true
  fi
  psql_remote "DELETE FROM model_configs WHERE model_name='knova-e2e-test';" >/dev/null || true
  psql_remote "DELETE FROM users WHERE username='$TMP_USER';" >/dev/null || true
  echo "临时账号/知识库/模型配置已删除"
}
trap cleanup EXIT

echo "== 1. 注册临时账号 $TMP_USER"
REG=$(curl -sf -X POST "$BASE/api/auth/register" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$TMP_USER\",\"password\":\"$TMP_PASS\"}")
TOKEN=$(echo "$REG" | json_get "d['data']['token']")
ROLE=$(echo "$REG" | json_get "d['data']['role']")
echo "注册成功 role=$ROLE"

echo "== 2. 普通用户建知识库应被拒（403）"
CODE=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$BASE/api/knowledge-bases" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"e2e-should-fail","description":""}')
echo "HTTP $CODE（期望 403）"; [ "$CODE" = "403" ]

echo "== 3. 数据库提升为管理员后重新登录"
psql_remote "UPDATE users SET role='ADMIN' WHERE username='$TMP_USER';" >/dev/null
LOGIN=$(curl -sf -X POST "$BASE/api/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"$TMP_USER\",\"password\":\"$TMP_PASS\"}")
TOKEN=$(echo "$LOGIN" | json_get "d['data']['token']")
echo "登录成功 role=$(echo "$LOGIN" | json_get "d['data']['role']")"

echo "== 4. 建知识库"
KB=$(curl -sf -X POST "$BASE/api/knowledge-bases" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"e2e验证库","description":"验证后自动删除"}')
KB_ID=$(echo "$KB" | json_get "d['data']['id']")
echo "知识库 id=$KB_ID"

echo "== 5. 上传文档并等处理 DONE"
DOC_FILE=$(mktemp /tmp/knova-e2e-XXXX.txt)
printf '退货政策：质量问题退货运费由商家承担，非质量问题七天无理由退货运费由买家承担。\n保修政策：整机保修一年，非人为故障免费换新。\n' > "$DOC_FILE"
curl -sf -X POST "$BASE/api/documents/upload" -H "Authorization: Bearer $TOKEN" \
  -F "knowledgeBaseId=$KB_ID" -F "file=@$DOC_FILE;filename=e2e售后政策.txt" >/dev/null
rm -f "$DOC_FILE"
for i in $(seq 1 60); do
  DOCS=$(curl -sf "$BASE/api/documents?knowledgeBaseId=$KB_ID" -H "Authorization: Bearer $TOKEN")
  STATUS=$(echo "$DOCS" | json_get "d['data'][0]['status']")
  echo "  第 $i 次轮询 status=$STATUS"
  [ "$STATUS" = "DONE" ] && break
  [ "$STATUS" = "FAILED" ] && { echo "文档处理失败"; exit 1; }
  sleep 2
done
[ "$STATUS" = "DONE" ]
echo "文档 DONE，分片数=$(echo "$DOCS" | json_get "d['data'][0]['chunkCount']")"
echo "向量分片行数=$(psql_remote "SELECT count(*) FROM document_chunks WHERE knowledge_base_id=$KB_ID;")"

echo "== 6. 模型配置保存/回读（Key 不回显）"
PUT=$(curl -sf -X PUT "$BASE/api/model-configs" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"type":"CHAT","provider":"custom","modelName":"knova-e2e-test","baseUrl":"https://example.invalid/v1","apiKey":"e2e-dummy-not-a-real-key","enabled":false}')
echo "hasApiKey=$(echo "$PUT" | json_get "d['data']['hasApiKey']")"
echo "$PUT" | grep -q 'apiKey' && { echo "警告：响应回显了 apiKey 字段"; exit 1; } || echo "响应不含 apiKey 字段 OK"

echo "== 7. 内存账"
$SSH "$HOST" 'free -m | head -2; docker stats --no-stream --format "{{.Name}} {{.MemUsage}}"'
echo "全部验证通过"
