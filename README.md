# Bear MCP

面向电商团队的 MCP 企业能力网关演示。把订单、物流、库存等只读 API 和网页录制发布为工具，按员工本人 ERP 权限调用，再把使用步骤、提示词与业务口径交给同事。HTTP、MCP stdio、版本管理和权限校验实际运行；账号、库存和销量均为合成示例。只监听本机，不用于生产。

## 先看这里 · 接口调试与工具中心

Windows 双击 `start-lab.cmd`，进入 [工作台 18112](http://127.0.0.1:18112/) → owner 授权 → 工具中心 → 订单详情。先试不带凭据的 401，再切回本人授权看 200 和脱敏响应。想直接体验四个已发布示例，启动后另开终端运行 `python scripts/seed_lab.py`。这会在本机创建并发布示例，不覆盖同名工具。

[完整操作与数据流](docs/api-lab.md) · [模拟 ERP 权限 18113](http://127.0.0.1:18113/) · [MCP 创建草稿](docs/api-lab.md#让-ai-建工具)

![工具模板和已发布示例](docs/api-lab.png)

## 另一套独立数据 · 工具中心

Windows 双击 `start-hub.cmd`，看到 Ready 后打开 [工具中心所在工作台](http://127.0.0.1:18102/)，选 **owner** 并在模拟 ERP 确认授权。左侧进入 **工具中心 → 新建工具**：

- **API 工具**：使用内置商品信息、库存 GET 或已登记的本机只读接口。点击「发送请求」调通，配置参数与返回字段，保存草稿 → 试调 → 发布。
- **Browser-Agent 工作流**：载入库存样本或核对 JSON / JSONL，使用原引擎回放。需另备 Browser-Agent、Node、Playwright 和 Chrome。仅限已登记的本机静态单页点击与 XPath 提取。默认 Docker 镜像不含浏览器执行器。

[安装、来源登记和完整示例](docs/tool-hub.md) · [模拟 ERP 18103](http://127.0.0.1:18103/) · [早期独立离线预览](docs/browser-agent/README.md)

## 快速开始 · 统一工作台

**[演示手册：75 秒分镜、操作台词、两张数据流图与复拍步骤](docs/showcase.md)** · [工作台 18092](http://127.0.0.1:18092/) · [模拟 ERP 18093](http://127.0.0.1:18093/)

JDK 17、Python 3.9+。Windows 双击 `start-demo.cmd` 或运行 `.\start-demo.cmd`；Linux / macOS 运行 `sh ./start-demo.sh`。首次构建需要下载依赖。看到 Ready 后打开工作台，允许本机授权弹窗。

1. 用沙特运营 lin 登录，确认同名 ERP 账号，在「工具工作台」运行 stock_live，SA / B-100 返回 24 件。
2. 在模拟 ERP 改为 7 件再查。随后撤销 lin 的库存权限并保存；**不刷新原窗口**再次运行，预期 403 ERP_REVOKED，而非 0 件。
3. 另开无痕窗口用 owner 登录，在「工作概览」点击最近调用编号，核对审计。录完在 ERP 恢复默认值。新场次可停机后运行 `.\start-demo.cmd --take take02`。

![维护人工作概览](docs/console.png)

也可使用 Docker Compose（与上述启动方式二选一）。在源码根目录先构建运行依赖，再启动；镜像不复制本机数据。容器端口只映射到 127.0.0.1，模拟机器人仅在容器内部接收。

```powershell
.\gradlew.bat -PuseHuaweiMirror test installDist
docker compose -p bearshow up -d --build --wait
# 停止并保留数据
docker compose -p bearshow stop
```

默认数据目录为 `.bear-console`，Docker 使用独立命名卷。调用审计使用 SQLite，目录和任务仍使用 JSON，重启后重新授权。构建后可运行 `python scripts/test_console.py` 验证预置数据、授权、旧票据、审计与重启。下方分阶段入口仍可独立运行，不必同时启动。

## 2D 工作流与通知（独立入口）

JDK 17、Python 3.9+。在项目根目录运行：

```powershell
.\gradlew.bat -PuseHuaweiMirror test installDist
python scripts/flow_demo.py
```

Linux / macOS 用 `./gradlew test installDist` 和 `python3 scripts/flow_demo.py`。打开 [工作台 18089](http://127.0.0.1:18089/)，用维护人 owner 登录并授权，在「工作流」提交一次巡检。B-200 为零库存，触发一条脱敏摘要。试试勾选“模拟机器人拒收”，再重新确认发送：**只重试通知，不重跑库存查询**。

![库存工作流与本机机器人回执](docs/workflow.png)

[操作、测试及边界](docs/phase-2d.md) · [模拟 ERP 18090](http://127.0.0.1:18090/)。工作台使用独立的本机收件箱，不需要真实群聊或模型。旧入口继续保留，运行目录互相独立。

## 2C 技能与资料

需要 JDK 17、Python 3.9+。Windows 在仓库根目录执行：

```powershell
.\gradlew.bat -PuseHuaweiMirror test installDist
python scripts/library_demo.py
```

Linux / macOS 使用 `./gradlew test installDist` 和 `python3 scripts/library_demo.py`。打开 [工作台 18087](http://127.0.0.1:18087/)，选沙特运营 lin，点「登录并授权 ERP」并确认。进入「技能与资料 → 大促前库存巡检」，点击「开始巡检」。不需要模型密钥。

![库存巡检页面：示例库存、零库存与无匹配 SKU](docs/inspection.png)

修改 [模拟 ERP 18088](http://127.0.0.1:18088/) 的库存再查一次，观察已授权工具如何返回新的结果。七天销量由用户填写，不接销售系统。切换维护人 owner 可发布 Skill、编辑中英模板、管理 SOP 与口径。[查看操作、权限及限制](docs/phase-2c.md)。

## 2B · ERP 换字段，原来的 AI 工具还能用吗？

执行 `.\gradlew.bat -PuseHuaweiMirror test installDist`，再运行 `python scripts/versions.py`。打开 [工作台 18085](http://127.0.0.1:18085/) 和 [模拟 ERP 18086](http://127.0.0.1:18086/)。维护人授权后，进「版本管理」对比「只换接口」和「同时改字段」，查看下游影响、按账号试用、发布或验证回退。「工具生产」提供可直接加载的 OpenAPI 演示文档。

[2B 操作与验收](docs/phase-2b.md) · 本地模拟，非通用 API 代理。未配置本机模型时可选规则生成，规则不是 AI。与下面两个版本使用独立端口、独立数据目录。

## 2A · 谁能让 AI 查库存？

[团队权限演示](docs/phase-2a.md)：在两个窗口中分别扮演运营和维护人。申请 1 小时、只批 15 分钟、查询 24 件，再撤权重试。模拟 ERP 仍决定每个人能查哪个站点，平台不能替人提权。

JDK 17 和 Python 3.9+。先按下方命令执行一次 `installDist`，再运行 `python scripts/team.py`，打开 [工作台 18083](http://127.0.0.1:18083/) 和 [模拟 ERP 18084](http://127.0.0.1:18084/)。首次启动自动试调并发布两个示例，不需要先操作 R1。仅本机，所有身份、账号与库存均为模拟数据。

## R1 库存工具工作台

从独立模拟 ERP 接入库存查询 → 映射参数和返回字段 → 试调发布 → 切换运营账号 → 修改库存、撤销权限 → 按调用编号查审计。无需 Codex 或模型密钥。真实 HTTP 调用和 MCP stdio，**数据、账号和授权系统均为合成演示，不用于生产**。

```powershell
.\gradlew.bat -PuseHuaweiMirror test installDist
python scripts/studio.py
```

Linux / macOS 可用 `./gradlew test installDist` 和 `python3 scripts/studio.py`。要求 JDK 17、Python 3.9+，两个服务只监听本机。

- [工具工作台 18081](http://127.0.0.1:18081/) · [模拟 ERP 18082](http://127.0.0.1:18082/)
- [首次运行、接口和故障演示](docs/release-guide.md) · [研发计划](docs/release-plan.md) · [评审结果](docs/feature-list.md)
- 独立回归：`python scripts/test_release.py` 自动启动隔离环境，不会修改演示数据。

下方是旧版静态示例。这两个入口相互隔离，旧版调试台不会显示 R1 发布的工具。

## 原有固定样例

**一个面向电商运营的 MCP 工具网关原型。** 在同一个 MCP Server 中接入库存查询、经营问数、COD 回款核对，并演示为什么“有订单权限”和“有财务权限”不一定等于“可以对账”。

Java 17 · Spring Boot 3.5 · Spring AI 1.1 · MCP stdio · Gradle

> **v0.1 本地演示。** MCP 握手、工具发现、调用、参数校验、权限计算和审计输出均实际执行。业务数据全部为合成样例，问数使用确定性适配器，无需模型密钥、数据库或企业账号。它不是可直接上线的多用户授权服务。

## 先打开调试台（无需 Codex）

在项目根目录执行 `./gradlew lab`，Windows PowerShell 可用 `.\gradlew.bat -PuseHuaweiMirror lab`。打开 [本机调试台](http://127.0.0.1:18080/)，按 Ctrl+C 关闭。端口被占用时先设置环境变量 `BEAR_LAB_PORT`。此入口只绑定本机、仅使用样例，不是面向客户端的 MCP HTTP 服务。

试试：财务专员 → COD 回款核对 → 切换到站点错配；再试库存查询 → 试用无权站点 QA。页面和 HTTP 请求都能验证权限，不需要安装插件。

**开发入口**：[需求与里程碑](docs/product.md) · [架构和数据设计](docs/architecture.md) · [HTTP 接口和验收](docs/http.md) · [多人协作](CONTRIBUTING.md) · [AI 工作约定](AGENTS.md)

## 验证 MCP 标准输入输出

准备 JDK 17。执行端到端测试还需要 Python 3.9+，无第三方包。首次构建会下载 Gradle 和依赖。

**Windows PowerShell**

```powershell
.\gradlew.bat clean test installDist
python scripts/smoke.py
```

**Linux / macOS**

```sh
./gradlew clean test installDist
python3 scripts/smoke.py
```

默认使用 Maven Central。若本地网络无法连接，可在 Gradle 命令上追加 `-PuseHuaweiMirror` 选择镜像。测试脚本启动四个独立 Java 进程，逐一发送 MCP 的 `initialize`、`tools/list` 和 `tools/call` 请求。成功时最后一行为 `PASS: four independent MCP stdio sessions`。

| BEAR_DEMO_PROFILE | 库存 | 经营问数 | COD 对账 | 原因 |
|---|:---:|:---:|:---:|---|
| ops（默认） | ✓ | — | — | 平台角色只允许库存 |
| analyst | ✓ | ✓ | — | 模拟 Token 只选了两项工具 |
| split | ✓ | ✓ | — | 订单仅 SA，财务仅 QA，缺少共同站点 |
| finance | ✓ | ✓ | ✓ | 三个来源均授权 SA |

## 接入本地 MCP 客户端

先执行 `installDist`，然后在支持 stdio 的客户端配置下列服务器。将路径换成**项目所在绝对路径**，保留末尾的 `/*`；Windows 也可以使用正斜杠。客户端需能找到 JDK 17 的 java 命令。

```json
{
  "mcpServers": {
    "bear-mcp": {
      "command": "java",
      "args": [
        "-Dfile.encoding=UTF-8",
        "-cp",
        "/absolute/path/bear-mcp/build/install/bear-mcp/lib/*",
        "dev.bearmcp.BearMcp"
      ],
      "env": { "BEAR_DEMO_PROFILE": "analyst" }
    }
  }
}
```

这是 stdio 服务，不监听 HTTP 端口。若手动启动后停在空白终端，是在等待客户端发送 JSON-RPC。标准输出只用于 MCP 协议；工具执行的 trace、状态和耗时写到 stderr。

### 可试的三个请求

| 工具 | 参数 | 预期结果 |
|---|---|---|
| `inventory_lookup` | `{"site":"SA","sku":"B-100"}` | 当前样例可售 24 件；B-200 为 0 件 |
| `ask_business_data` | `{"site":"SA","question":"compare_weekly_gmv"}` | 固定样例两周对比：App 减少 20,000，Web 增加 5,000，合计下降 10% |
| `cod_reconcile` | `{"site":"SA","batch":"C-001"}` | finance 可见；应结 1,000 SAR，已入账 700，差额 300 待核实 |

配套 [经营巡检 Skill](skills/weekly-review/SKILL.md) 提供示例任务。**试问：沙特站样例周销售下滑，能否断定是缺货造成的？** 当前库存不能证明历史缺货；正确输出应把已知金额与待核实原因分开。

## 核心机制

```mermaid
flowchart LR
  A[客户端与 Skill] --> B[Spring AI MCP stdio]
  B --> C{平台角色与 Token 都允许?}
  C -->|是| D{各来源站点有交集?}
  C -->|否| X[发现时隐藏 / 执行时拒绝]
  D -->|否| X
  D -->|是| E[校验具体站点与参数]
  E --> F[库存样例]
  E --> G[问数适配器]
  E --> H[COD 复合查询样例]
```

- [Capability](src/main/java/dev/bearmcp/Capability.java) 定义工具契约和所需的业务动作。客户端只能传业务参数，不能传入身份或授权范围。
- [Grant](src/main/java/dev/bearmcp/Grant.java) 要求同一工具的每项必需动作在同一站点有效。[Gateway](src/main/java/dev/bearmcp/Gateway.java) 调用时重新取授权快照，而非信任已返回的列表。
- [AnalyticsAgent](src/main/java/dev/bearmcp/tools/analytics/AnalyticsAgent.java) 是问数适配器接口。当前只支持一个固定的演示问题，没有调用大语言模型或执行 SQL。
- [测试](src/test/java/dev/bearmcp/GatewayTest.java) 通过替换授权提供者模拟撤权、权限服务不可用及跨站请求。演示进程本身在启动时绑定固定身份，切换配置需重启。**能够启动进程的人可以任选演示身份，不能将此设计当作生产认证。**

### 后续接入顺序

1. 接入企业身份与逐用户的 ERP 委托凭据，按源系统实时判权，并在 ERP 内部复核真实记录、站点和字段。多租户范围应使用授权元组，不分别拼接公司和站点。
2. 接入真实问数 Agent：独立的数据权限、只读分析库、澄清与异步结果、调用预算。不要授予子 Agent 调用自身的权限。
3. 扩展工具版本、依赖回归、异步工作流和受控通知。接第三方系统前优先考虑正式 API 或授权导出。

参考：[Spring AI MCP Server](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-server-boot-starter-docs.html) · [MCP Tools](https://modelcontextprotocol.io/specification/2025-11-25/server/tools)
