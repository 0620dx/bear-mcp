# 2B · 库存工具生产与升级

任务卡 platform/tool-lifecycle，基线 aea0402。只改 release Java 与静态资源、相关测试与演示脚本、CI 测试步骤、忽略目录和说明。原调试台、授权策略、业务模块及构建依赖不改。仅本机合成数据。

- F01-04、F02-03、F02-04：选择 OpenAPI JSON 里允许的库存 GET，生成需审批草稿。复制不带授权。模型只建议，人工审查，必须试调。
- F03-02 至 04：POST /api/lifecycle 带 name、revision、action。SA / B-100 → 24；旧 ERP sellable 切到新版 availableQty。候选不覆盖线上，试用只影响指定的已授权账号。版本切换不扩大权限。记录已知依赖、比较出入参、验证仍可用才允许回退。
- F05-03：从已授权目录搜索、看样例；HTTP 验证不同用户的实际输出，独立 MCP 客户端验证同一会话试用、发布、回退。拒绝越权、陈旧提交和失效来源。旧目录读入后初始化版本轨迹；回退代码时使用旧数据备份。

## 打开演示

JDK 17 和 Python 3.9+，在项目根目录运行：

```powershell
.\gradlew.bat -PuseHuaweiMirror test installDist
python scripts/versions.py
```

Linux 或 macOS 用 `./gradlew test installDist`、`python3 scripts/versions.py`。打开 [工作台](http://127.0.0.1:18085/) 和 [ERP](http://127.0.0.1:18086/)。仅监听本机。首次启动自动登记库存接口，发布 stock_live 并登记一个示范 Skill 依赖（不是已经运行的 Skill）。Ctrl+C 停止。重启保留版本与样例，重置模拟 ERP 的库存和故障开关。

### 先演示升级

建议开两个独立浏览器窗口，分别以 owner 和 lin 登录并在模拟 ERP 弹窗确认。初始版本为 v1。

1. **lin** 在工具工作台搜索“库存”，查看调用样例，运行 SA / B-100，输出 available = 24。卡塔尔 mei 仅可查 QA，同款 12 件。
2. **owner** 进「版本管理」，点击「同时改字段」。右侧显示上游从 sellable 改为 availableQty，下游从 available 改为 units，依赖 available 的巡检 Skill 标记“字段缺失”。这只是提示，不会自动替下游改代码。
3. 保存候选 → 回归试调 → 选择 lin 开始试用。lin 再次运行可见 units = 24，mei 仍见 available = 12。「调用审计」能区分 pilot 与 v1。试用账号须已有平台权限，实际调用仍查 ERP；不是临时提权。
4. 全量发布后为 v2。在模拟 ERP 勾选“停用旧版”，保存。回到版本管理选择 v1 并“验证并回退”，应提示旧接口已停服，**版本保持 v2**。在 ERP 恢复默认值，再回退，旧配置重新上线为 v3；审批不会倒退。
5. 再点「只换接口」，保存、试调、全量发布。上游已经换成 /inventory/v2，返回仍为 available。此时即使停用旧接口，原客户端也能照常查询。这个选择只保持当前版本的入参和输出，不会自动迁移所有历史客户端。

回归样例限 SA / B-100 或 B-200 和一个非负预期数。示例默认 24 件，库存改值后预期不匹配会阻止升级。修改样例须重新试调。试用中先停止试用才能编辑候选。回退要求没有待处置的候选版本。已发布版本只追加；工具停用按 2A 规则清理在途审批和有效授权。

### 再演示建工具

- **OpenAPI**：「工具生产 → 加载演示文档 → 解析接口」，勾选一条或两条 GET，导入后检查并试调。未选项不写入，批次有重名时全部取消。只接受 OpenAPI 3.0/3.1 JSON 的已知库存路径、合法工具标识与摘要；参数和安全输出来自本地适配器，不通用解析任意 schema，不跟随 servers、外部引用或写操作。文件上限 500 KB，最多 200 条路径。
- **复制**：选择原工具并输入新标识。复制所得草稿默认“需申请”，没有原用户授权、票据或依赖。草稿试调成功后再单独发布。
- **辅助建工具**：本地规则只识别“新版 / v2”“件数”等提示。使用模型时，先在本机提供兼容 POST /v1/chat/completions 的服务，在启动工作台前设置环境变量 BEAR_LOCAL_MODEL 为模型名、BEAR_MODEL_PORT 为端口（默认 11434）。只向 127.0.0.1 发送业务描述和固定指令，不发送会话、审批或 ERP 数据。建议必须只含 source、name、description、quantity 四项；不会自动保存、审批、发布。服务不可用时不偷偷切换成规则。测试中使用本机协议桩，未验证真实模型效果。
- **依赖**：按工具、输出字段、使用方类型、名称、负责人手工登记。界面列出同一源路径的线上工具和已登记直接依赖，不推断未登记的调用、SQL 或传递依赖。试用按一个账号，不是全组织分流。

## 接口与验证

原工作台的管理会话用于 GET /api/catalog 读取 tracks。管理写入仅限 owner；客户端票据不能管理。POST /api/import 提交 document 和 selected（空数组只解析，非空是路径列表）；POST /api/assist 提交 goal、mode（rules 或 model）。POST /api/lifecycle 携带当前工具的 revision，陈旧版本返回 409，需重读。示例：

```json
{"name":"stock_live","revision":"从 catalog.tracks.stock_live.revision 读取","action":"pilot","user":"lin"}
```

其余动作：copy、link、unlink、sample、stage、test、stop、discard、release、rollback。发布与回退会重新查 ERP 并校验预期值；操作记录、版本与候选保存在同一目录快照。测试输入见 [HTTP 验收脚本](../scripts/test_versions.py)。

构建后依次运行 `python scripts/smoke.py`、`python scripts/test_release.py`、`python scripts/test_team.py`、`python scripts/test_versions.py`。可选独立客户端：在已安装 Python MCP SDK 的环境运行 `python scripts/test_mcp_client.py`（本次 SDK 1.27.0）。脚本在临时目录和随机端口启动服务，重用同一 stdio 会话。手工连接用 [R1 LiveStdio 方法](release-guide.md)，将 BEAR_STUDIO_PORT 设为 18085，票据仅放入本机进程的 BEAR_TOOL_TICKET。未联调 Codex 或 Claude Code。

默认数据目录 .bear-versions。重录时设 BEAR_DATA 为新的空目录；不用 .bear-team 或 .bear-local。旧版目录升级前先停服务并备份，升级后不要用旧程序直接读新格式。代码恢复可在另一目录检出 aea0402、重新构建并使用升级前备份。
