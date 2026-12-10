#!/usr/bin/env bash
# 托管 MCP 通道自检：在服务器上直接跑，一次性拿到定位所需的全部证据。
# 用法： bash check-mcp.sh <token>
#   token 以 PET_ 开头 → 宠物大乐斗托管；以 SLOT_ 开头 → 老虎机托管。
# 若提示缺 python3，把第 1 步换成 jq -r '.mcpServers[<服务名>].url'

BASE="https://xiaoyan.online"
TOK="$1"

case "$TOK" in
  PET_*)
    SERVER="xiaoyan-pet-battle"
    PAGE="/p/"
    PATH_SEG="pet-battle"
    ;;
  SLOT_*)
    SERVER="xiaoyan-slot-machine"
    PAGE="/s/"
    PATH_SEG="slot-machine"
    ;;
  *)
    echo "用法：bash check-mcp.sh <PET_... 或 SLOT_... 的托管凭证>"
    exit 1
    ;;
esac

echo "===== 1. 落地页生成的 MCP 地址（关键证据）====="
echo "正确形态：$BASE/mcp/$PATH_SEG/sse?token=${TOK%%_*}_xxx"
echo "错误形态：带 :8080 / 是 http:// / 不带 ?token="
URL=$(curl -s "$BASE$PAGE$TOK?format=json" | python3 -c \
  "import sys,json; d=json.load(sys.stdin); print(d['mcpServers']['$SERVER']['url'])" 2>/dev/null)
echo "生成地址 => ${URL:-<解析失败，把 format=json 的原始输出贴出来>}"
echo

echo "===== 2. SSE 握手（带 token query，正确方式）====="
echo "正常：HTTP 200 + event: endpoint + data: /mcp/$PATH_SEG/messages?sessionId=...&token=..."
echo "异常：HTTP 500 = 后端抛异常；HTTP 401 = 凭证无效/已暂停"
curl -s -D - -N --max-time 6 "$BASE/mcp/$PATH_SEG/sse?token=$TOK" | head -20
echo

echo "===== 3. 无凭证握手（模拟 node，带真实 Accept 头）====="
echo "修复后：HTTP 401 + body 含 code 40001 和中文原因"
echo "修复前：HTTP 500 + body 空（内容协商冲突，AI 误判服务挂了）"
curl -s -o /tmp/sse_nocode_body -w "HTTP %{http_code}\n" --max-time 6 \
  -H "Accept: text/event-stream" "$BASE/mcp/$PATH_SEG/sse"
echo -n "响应体: "; cat /tmp/sse_nocode_body 2>/dev/null; echo
echo

echo "===== 4. 正确方式 POST messages（需要第 2 步拿到的 sessionId）====="
echo "把下面 SID 换成第 2 步 endpoint 事件里的 sessionId 再跑："
echo "SID=\"<第2步的sessionId>\""
echo "curl -s -w '\\nHTTP %{http_code}\\n' -X POST '$BASE/mcp/$PATH_SEG/messages?sessionId=\$SID&token=$TOK' \\"
echo "  -H 'Content-Type: application/json' \\"
echo "  -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}'"
echo

echo "===== 5. 后端日志核对 ====="
echo "重启后应看到形如：[MCP地址] scheme=https(转发头=true), host=xiaoyan.online, 容器port=8080, => https://xiaoyan.online"
echo "若完全没有 [MCP地址] 日志 => 线上是旧代码，本次所有修复都未生效，必须重新打包发布。"
