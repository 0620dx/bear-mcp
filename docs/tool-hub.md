# 工具中心 · 只读 API 与 Browser-Agent

任务卡 platform/tool-hub，基线 be2f858。范围：release 网关及静态资源、演示执行脚本、测试、文档和本地数据忽略项。不改 Browser-Agent、旧目录的数据格式或 main。

新版本先看 [接口调试指南](api-lab.md)。GET 工具须先由维护人 POST /api/hub/probe 调通相同来源，工作流仍需先核对录制。

契约：维护人在 /api/hub/save 保存 hub_ 草稿，/api/hub/test 带 name、revision、arguments 试调，同一 revision 才能发布。GET /api/tools 与 POST /api/tools/{name} 供 HTTP 和 MCP 共用。验收：API 投影、原引擎回放、未试调禁止发布、票据隔离、重启、撤权后拒绝。只接经登记的本机合成数据。

## 两分钟上手

**工具中心** 用来创建新 API 工具和 Browser-Agent 录制工具。**工具工作台** 保留旧库存工具；**工作流** 仍是原来的批量库存巡检。三者共用 HTTP / MCP 目录，但目前新工具不参与旧库存流程编排、临时审批或旧版灰度管理。

### 启动

1. 准备 JDK 17、Python 3.9+。在 Bear MCP 仓库根目录运行 `.\start-hub.cmd`，看到 Ready 后打开 [工作台](http://127.0.0.1:18102/)；[模拟 ERP](http://127.0.0.1:18103/) 在另一个进程。模拟通知使用 18104。数据目录 `.bear-console/hub`。已有的 18092 Docker 演示可继续运行，两边不共享授权和数据。
2. 选「维护人 · owner」→「登录并授权 ERP」→ 弹窗内确认同名账号。左侧点「工具中心」，右上角「＋ 新建工具」。首次进入已经展示两个选项，选一个即可。
3. 下面两个例子都默认仅维护人可用。希望 lin 一起验证，保存前选择「维护人 + 沙特运营」。另开无痕窗口用 lin 登录，点击「工具中心」选已发布工具运行。SA 专用来源不会向 QA 站开放。

普通 `start-demo.cmd` 和 `sh ./start-demo.sh` 也提供工具中心，默认端口为 18092。Docker 默认不打包 Node、Chrome 和 Browser-Agent。缺执行器可以看步骤、保存草稿和使用 GET 工具，但回放明确报错，不会假装成功。非 Windows 用户可将 BEAR_STUDIO_PORT、BEAR_ERP_PORT、BEAR_BOT_PORT、BEAR_DATA 设为上述值后执行 start-demo.sh。

### A. 发布一个商品查询接口

1. 选择「API 工具」→「商品信息」。这是模拟 ERP 独立的 GET /products 接口，另有库存 v1、v2。连接地址由维护人预登记，员工不能输入地址或凭据。
2. 用本人 ERP 授权和 B-100 点击「发送请求」，看到 HTTP 200 后保留 `hub_product`，填用途说明、开放范围。在输入映射把 sku 改为 code；输出只勾选 product.title，将它命名为 title。
3. 「保存草稿」→ code 填 `B-100` →「试调草稿」。应看到 `data.title = 棉质短袖`，无内部字段。修改配置后必须重存重试；试调失败不会保留上次通过状态。
4. 「发布工具」→「运行工具」。同名工具需先停用，再保存、试调和发布。授权用户也可以调用 `POST /api/tools/hub_product`，请求体 `{"code":"B-100"}`。站点由 ERP 本人授权自动提供，不能在参数里指定用户或站点。

### B. 发布一条网页查询录制

执行器用 [Browser-Agent 1.13.0](https://github.com/0620dx/Browser-Agent/tree/ae40718d9d8909ffdac727f0d38d515f5bb4c9e7) 的原引擎。需 Node 22.13+、本机 Chrome 或 Playwright Chromium。手头有运行环境直接将 BEAR_BROWSER_AGENT_HOME 指向项目根目录，不用启动 Browser-Agent 控制台。没有依赖时可在单独的可信 Browser-Agent 副本里安装：

```powershell
# 在 bear-mcp 目录，假定 Browser-Agent 在同级目录
$env:BEAR_BROWSER_AGENT_HOME = (Resolve-Path ..\Browser-Agent).Path
# 已安装 Playwright 则跳过
npm --prefix "$env:BEAR_BROWSER_AGENT_HOME" install --no-save --package-lock=false playwright
.\start-hub.cmd
```

启动脚本优先使用显式环境变量；未指定时如同级有 bear-browser-runtime 会用该目录，否则默认查找同级 Browser-Agent。执行器使用该路径下的本机代码，只能指向可信版本。

1. 「Browser-Agent 工作流」→「载入库存样本」。或选 [workflows.jsonl](browser-agent/workflows.jsonl) / [单条 JSON](browser-agent/recorded.json)，多条时选所需记录 →「核对录制」。不是上传 JS、模型提案或引用草稿。
2. 查看步骤：点击 #query → XPath 提取「可售库存」。示例绑定到 [模拟库存网页](http://127.0.0.1:18103/stock)，只读 SA / B-100；原录制里临时端口不作为请求目标。输出 field1 对外命名为 available。
3. 保存并试调，看到 `data.available = "24"`（网页提取的是文本），点击发布。到 ERP 将数量改为 7，保存模拟条件，再运行工具应看到 `"7"`。从「调用审计」用 traceId 可查到 workflowId 与本次 runId。完成后恢复 ERP 默认值。
4. 客户端：点「复制 MCP 票据」。按 [LiveStdio 使用说明](release-guide.md) 配置本地进程，将 BEAR_STUDIO_PORT 设为 18102、BEAR_TOOL_TICKET 设为临时票据，刷新列表，调用 `hub_browser_stock`，入参 `{}`。票据只给本机进程，不要发进聊天。新工具为同步执行，单个浏览器任务限 28 秒；忙时拒绝，不自动重试。

![工作流试调结果，截图为隔离测试端口](tool-hub-browser.png)

## 怎样登记新的来源

不是所有网址都允许访问。维护人准备仓库外的 UTF-8 JSON 数组，设置 `BEAR_HUB_SOURCES` 指向该文件，再启动服务。仅限自己控制的本机合成数据服务。下面示例需要另有 18880 的测试接口；没有该服务时请使用内置示例。

```json
[
  {
    "id": "local_order",
    "title": "演示订单",
    "url": "http://127.0.0.1:18880/order",
    "site": "SA",
    "inputs": {"ref": "X-100"},
    "paths": ["order.units"]
  }
]
```

- GET：精确地址，不允许 URL 参数、重定向、任意请求头或传入身份。服务收到 `?site=SA&ref=X-100`，可返回 `{"site":"SA","order":{"units":0}}`。必须回显授权站点。最多 8 个必填字符串参数（1–64 位英文字母、数字、下划线或连字符）；最多 16 条点分路径，只映射布尔、数字和短字符串。可登记 SA 或 `*`（跟随本人站点）。网关不会把 ERP 令牌转发给自定义来源。
- 网页：同样填写 id、title、url、site，site 固定 SA；去掉 inputs 和 paths，改为 `recording`，值为人工审核过的一条完整 recorded 对象，不是路径。该对象的 startUrl、endUrl 和步骤 URL 都必须是登记的同一个本机地址。上传时按 ID、起点和动作投影匹配，不执行用户传入的 URL。仅支持单页、最多 16 步、点击 #id 与 XPath 标签提取，至少一个输出；不支持输入、跨页、登录态、验证码、动态 JS、WebView2 或生产站点。
- 原引擎每次使用临时独立配置。执行器只加载登记的静态 HTML，禁用站点脚本及子资源，重放已批准的步骤，只读当前 runId 对应的单值标签。上游异常、步骤变化、未安装执行器都不会用旧数据兜底。执行器需要本机可信环境，并非恶意站点沙箱。
- 本机样例没有接入真实企业身份体系。站点判断依赖模拟 ERP，运行前后都要复核；自定义只读来源不代表真实 SaaS 已授权。站点账号隔离、真实生产授权及变更审批仍是上线前工作。

## 开发与验证

```powershell
.\gradlew.bat -PuseHuaweiMirror test installDist
python scripts/test_hub.py
# 需已配置上述执行器
python scripts/test_hub.py --browser
```

测试在临时目录启动独立服务，覆盖未调试禁止发布、字段投影、零值、无法伪造站点、旧版本被拒、停用、票据隔离、重启、撤权及 MCP stdio。浏览器模式另测录制 24 → 改数 → MCP 取 7，以及审计关联。

持久化：hub.json 存定义、字段映射、来源指纹与修订号，不保存上传的原始录制或用户凭据。来源变化需重新核对。停机后备份整个数据目录；回退用基线代码配原目录备份。原项目、旧库存目录和 Docker 数据无需迁移。
