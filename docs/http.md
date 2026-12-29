# 本地 HTTP 接口 v1

只用于合成测试，**不需要登录，不可用作鉴权接口**。地址 `http://127.0.0.1:18080`。没有单独前端端口；这是普通 JSON 调试入口，不是 MCP Streamable HTTP。

| 方法 | 路径 | 返回 |
|---|---|---|
| GET | / | 调试台，切换身份或工具会自动发一次样例请求 |
| GET | /api/health | status、demo、可用样例身份 profiles |
| GET | /api/demo/{profile}/tools | demo 与 tools 数组；每项含 name、description、sites、parameter、options |
| POST | /api/demo/{profile}/tools/{name} | 成功含 demo、traceId、data；错误含 error，进入网关后还会有 traceId |

profile 为 ops、analyst、split、finance，表示四套公开样例，不是线上账号。请求体限 8192 字节，Content-Type 为 application/json。只能传 site 和该工具的一个字符串参数，不允许附加字段。成功 HTTP 200。

```powershell
$base = 'http://127.0.0.1:18080/api/demo'
Invoke-RestMethod "$base/finance/tools" | ConvertTo-Json -Depth 6
Invoke-RestMethod "$base/finance/tools/cod_reconcile" -Method Post -ContentType 'application/json' -Body '{"site":"SA","batch":"C-001"}' | ConvertTo-Json -Depth 6
# 只换模拟身份，预期 HTTP 403
Invoke-RestMethod "$base/split/tools/cod_reconcile" -Method Post -ContentType 'application/json' -Body '{"site":"SA","batch":"C-001"}'
```

| 工具 | 示例 | 核对 |
|---|---|---|
| inventory_lookup | {"site":"SA","sku":"B-100"} | available=24；B-200 返回 0；未知值返回 400 |
| ask_business_data | {"site":"SA","question":"compare_weekly_gmv"} | delta=-15000，changePct=-10，包含两个渠道 |
| cod_reconcile | {"site":"SA","batch":"C-001"} | difference=300，currency=SAR，status=REVIEW |

400 INVALID_INPUT：格式、字段或固定样例取值不正确；403 FORBIDDEN：动作或站点未授权；403 LOCAL_ONLY：非本机 Host 或跨来源请求；404 NOT_FOUND：路径、身份样例或工具未知；405 METHOD_NOT_ALLOWED：动词错误；413 BODY_TOO_LARGE：请求超限；415 JSON_REQUIRED：内容类型错误；503 UNAVAILABLE：处理器或授权源异常。示例身份和参数值是封闭集合，不能用作自由文本问数。

**测试层次**：模块单测只验证自己的返回值和错误；网关单测覆盖角色、Token、站点、撤权、异常；ToolLabTest 使用随机本地端口验证 HTTP；scripts/smoke.py 启动四个独立 stdio 进程，验证 MCP 协议，无需打开 Codex。发布前再用浏览器执行产品验收表，不用“页面能打开”代替功能检查。

**双入口一致性**：先执行 installDist 并启动调试台，在第二个 PowerShell 窗口执行 `$env:BEAR_LAB_PORT='18080'; python scripts/smoke.py`。设置这个变量才会增加 HTTP 对照，逐一比较工具名称、业务数据和拒绝结果。只测 stdio 时请移除此环境变量。
