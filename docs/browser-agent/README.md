# Browser-Agent × Bear MCP｜录制、导入与回放核查

> 本文记录旧版离线预览的实验。新版已在[工具中心](../tool-hub.md)接入受控本机回放；这里的 preview.html 仍然只预览，不可执行。

对照版本：[Browser-Agent 1.13.0](https://github.com/0620dx/Browser-Agent/tree/ae40718d9d8909ffdac727f0d38d515f5bb4c9e7) / [Bear MCP 演示工作台](https://github.com/0620dx/bear-mcp/tree/7d699f6a2f9c0ae261a5f05fb0d3bc25c81f97bf)。本次只做源码核对、原引擎实验和独立预览，不改变两边的服务。仓库只附本机合成样本，不含个人录制、浏览器资料或业务数据。

**结论：保留原来的浏览器执行器，把一整条审核过的录制封装成一个业务工具。** 不把用户的每次点击变成 MCP 工具，也不让模型直接上传动作、URL 或 JS。当前两个项目还不能直接互导。

## 1．拿哪份文件

从日常使用的 Browser-Agent 运行目录找 `data/sessions/<会话编号>/workflows.jsonl`，若设置过 DATA_DIR 则从该目录下找 sessions。GitHub 源码不含个人 data。每行一条完整记录。下载 [preview.html](preview.html) 后用 Chrome 或 Edge 在本机打开，选择此文件或单条 JSON，在下拉框切换录制。只在本机读文件，不会执行其中的操作。不要上传完整 data、浏览器配置、Cookie 或采集 ZIP。

| 文件或返回 | 作用 | 如何接入 |
|---|---|---|
| `workflows.jsonl` 或 `POST /recording/stop` 的单条返回 | 手工录制；有 id、startUrl、steps、endUrl、status 等 | 本次预览的输入。Playwright 录制可能没有 driver，兼容窗口标为 webview2 |
| `GET /workflows` | 当前会话的目录，可能混有内置示例、模型提案 | 筛选完整 recorded 记录，排除内置、异常中断、禁止回放和不支持的格式 |
| `workflow-replays.jsonl` / `GET /workflow-runs` | 某一次跑得怎样、哪一步失败、回放 ID | 判断 ok 和步骤，不把 HTTP 200 当作运行成功 |
| `tag-values.jsonl` / `GET /tag-values` | XPath 标签对应的文本数组，录制值和回放值在一起 | 严格按本次 workflowId、runId、source 和 step 过滤，不能读第一条或最后一条当结果 |
| `list-workflow.json` | 列表编排，format=list-v1 | 原面板载入时复用 plan，需对当前示范重新绑定。已保存的完整列表记录另有 steps |
| `workflow-proposals.json` | 模型提案，schemaVersion=1.0.0、workflows 数组，含 evidence 和 replaySafety | `POST /workflows/import` 是这一格式的入口。原始录制不能只在外面套数组就当作合格提案 |

文件依据：[store.js](https://github.com/0620dx/Browser-Agent/blob/ae40718d9d8909ffdac727f0d38d515f5bb4c9e7/src/store.js#L5-L26) · [录制结束与目录](https://github.com/0620dx/Browser-Agent/blob/ae40718d9d8909ffdac727f0d38d515f5bb4c9e7/src/engine.js#L495-L515) · [模型提案校验](https://github.com/0620dx/Browser-Agent/blob/ae40718d9d8909ffdac727f0d38d515f5bb4c9e7/src/replay/replay-core.js#L5-L24) · [列表编排](https://github.com/0620dx/Browser-Agent/blob/ae40718d9d8909ffdac727f0d38d515f5bb4c9e7/src/list-plan.js#L48-L58)。

## 2．本机验证：点击 → 取值 → 改数 → 回放

Node 23.11、Playwright 1.62.1。用 Git 归档副本，直接调原项目 engine.js，未改引擎代码。用临时本机页面和隔离的浏览器资料模拟 SA / B-100；不是接了真实仓库，也不是当前工作台里的 ERP。页面随测试结束关闭，文件用于核对格式，不能在其他机器直接打开当时的随机端口。

1. 新建一次录制，真实浏览器点击“查询可售库存”，为结果元素保存 XPath 标签“可售库存”。停止后输出两步：`click → extract`。比较停止返回和 JSONL 反序列化对象，一致。仅录了按钮、不加提取步骤时，不会凭空得到可供其他工具读取的结构化返回值。
2. 录制时取到 `["24"]`。把测试页数据改成 7，调用原引擎 `replayWorkflow(id)`，两步均通过，本次取值 `["7"]`。结果不是播放旧截图，也不是把录制值重新送回来。
3. 原始对象交给模型提案导入函数，拒绝：`Proposal contains no workflows`。另起一次临时 Bear MCP，用 owner 授权后分别将录制与引用草稿提交至 `POST /api/flows`，都返回 **400 INVALID_FIELDS**，未创建计划。[现有 Flows.create](https://github.com/0620dx/bear-mcp/blob/7d699f6a2f9c0ae261a5f05fb0d3bc25c81f97bf/src/main/java/dev/bearmcp/release/Flows.java#L103-L123) 只接受库存工具、SKU、阈值、通知等固定字段。
4. 切换到新 SESSION_ID 复测：当前目录没有旧 ID，直接按该 ID 回放提示“工作流不存在”。同源历史查找 `previousRecording` 能找回原记录。**不能只存 workflowId**，也不能自动替换为同站最新一条。
5. 预览页实测单条 JSON、JSONL、混合多行、WebView2 合成结构、异常 JSON、禁止回放、敏感/跨站记录、窄屏、草稿下载。WebView2 真窗口、真实第三方站点、HTTP 完整服务、飞书、模型和桌面软件自动化不在此次实测内。

**本次编号**：workflowId `8f1056f4-ac1c-46be-81e3-73354a54d1bc`；runId `63a5a389-31f5-4cc5-b210-4fbbeae48965`。对照 [录制](recorded.json)、[运行](workflow-replays.jsonl)、[标签结果](tag-values.jsonl)、[草稿](browser-reference.draft.json)。

## 3．原项目实际上有两个不同的调用出口

- **通用录制回放**：[server.js](https://github.com/0620dx/Browser-Agent/blob/ae40718d9d8909ffdac727f0d38d515f5bb4c9e7/src/server.js#L68-L97) 默认监听本机 18816。`POST /workflows/:id/replay` 传给 [replayWorkflow](https://github.com/0620dx/Browser-Agent/blob/ae40718d9d8909ffdac727f0d38d515f5bb4c9e7/src/engine.js#L551-L595)，按 driver 和 status 选择 Playwright 录制回放、WebView2 或模型提案引擎。可用 `GET /workflow-status` 看进度、`POST /replay/cancel` 申请取消。不是任意 JSON 上传后执行；该接口也没有提供任意 SKU 变量注入。WebView2 真实点击要求确认。不能将 confirmRisk 硬编码成默认同意。
- **已发布工具**：[bridge/mcp.js](https://github.com/0620dx/Browser-Agent/blob/ae40718d9d8909ffdac727f0d38d515f5bb4c9e7/bridge/mcp.js) 转调 `/tools/list` 和 `/tools/call`，仅接受 limit，面向已发布的受限工具。已有 MCP 桥不代表所有录制都能回放。不要为了接企业系统放开公开站点工具限制。
- **设备边界**：这份仓库覆盖受控浏览器和 Windows WebView2 网页窗口，现有证据不支持“任意 Windows 原生程序或手机 App 都能录”。WebView2 是网页执行环境，不等于桌面控件自动化。Bear MCP 目前在 Docker 内时，容器的 127.0.0.1 不是员工电脑桌面，不能直接这么连。

## 4．建议接入契约（尚未实现）

```text
维护人：员工电脑上的 Browser-Agent 录制 → 选择某一条 → 查验站点和动作
        → 定义输入输出 → 本人试跑 → 审批并发布固定版本
调用人：HTTP / MCP → Bear 校验用户、站点、工具版本 → 建任务 jobId
        → 本人绑定的本机执行器领取任务 → 对照录制版本并请求必要确认
        → Browser-Agent 回放 → 按本次 runId 取允许的字段
        → 网关校验字段与当前授权 → 返回结果和 traceId
```

**建议第一版**：只做一个固定站点、固定 SKU 的只读查询。工具名如 `flow_browser_stock_sa`，调用方只传 `{"requestId":"stock-001"}`。输出可约定为 `{"site":"SA","sku":"B-100","available":7}`。这是目标契约，不是已有发布接口。先固定对象，避免用户传了另一款 SKU，执行器仍照旧点 B-100，却返回错货的数字。

| 责任 | Browser-Agent 端 | Bear MCP 端 |
|---|---|---|
| 录制与版本 | 保管录制原件、页面定位器、设备和用户的独立浏览器环境；增加按固定版本精确找回能力 | 只存执行器绑定、录制引用、版本、允许站点、参数/结果映射与审批记录 |
| 执行与授权 | 本机执行器主动领任务；核对本人业务身份，登录过期时由本人处理；同一执行器串行 | 先核平台授权，限制本人、设备、站点、版本；出站前和回传时复核；禁用后旧调用也拒绝 |
| 结果 | 只回传本任务对应的标签，不返回整个会话。缺失、重复、非数字、页面漂移都报错 | 只接受已声明字段，记录 jobId ↔ workflowId ↔ runId ↔ traceId；失败不能变成库存 0 |
| 故障 | 丢回执先核对原运行状态，不能盲目重放点击；人工登录不能复用管理员会话 | 按调用人、站点、工具版本、requestId 去重。等待登录单独显示，失败或取消不发布部分结果 |

**权限难点**：平台登录名不等于 SaaS 当前登录身份。现有 Playwright 配置目录按浏览器候选划分；不能多个员工共用同一份登录态。无法可靠确认当前站点和业务账号时，不开放无人值守回放。授权时也不能凭“点击”二字判断是查询还是删除，须逐项确认。

**版本难点**：本包 draft.v0 仅用单条解析后 JSON.stringify 的 SHA-256 作内容指纹，字段顺序变化也会改变它，不是签名或授权。正式接入时应由执行器保存审核过的不可变版本、精确绑定来源和内容，核对失败就停止，不自行写入原项目会话日志。

**参数化放到下一步**：对确需变更的输入框显式声明变量名、类型和长度，固定可替换的步骤；运行后必须复核页面所示站点与 SKU。既不允许模型提交任意选择器，也不把 Cookie、原始输入、工作流整包上传到网关。

**演示时只讲一句话**：“有 API 的系统走接口；没有 API 的系统，员工示范一遍，审核后把这套操作做成工具。两种工具都要按人授权，每次返回的数据都能追溯。”最后两项属于接入目标，当前可展示的是录制、回放取新值和离线导入预览。
