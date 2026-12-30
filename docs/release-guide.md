# R1 · 从一个 API 到可撤权的库存工具

这是可重复运行的本地演示，不是生产登录系统。两个独立 Java 进程、库存改值、权限查询、发布、HTTP / MCP 调用和审计均实际运行。操作的数据全是合成样例。

## 启动和一次完整演示

在项目根目录用 JDK 17 执行 `./gradlew test installDist`（Windows 可用 `.\gradlew.bat -PuseHuaweiMirror test installDist`）。然后用 Python 3.9+ 运行 `python scripts/studio.py`。保持窗口开启，Ctrl+C 关闭本次启动的两个子进程。只使用下列 127.0.0.1 地址，不通过代理对外开放。

| 顺序 | 操作 | 预期 |
|---|---|---|
| 1 | 打开 [工作台](http://127.0.0.1:18081/)，默认维护人 owner，点“登录并授权 ERP”，在弹窗确认 | 绑定同名测试账号，授权用于本次会话 |
| 2 | 点击“验证并登记”，保留 stock_live 和默认映射，点“保存草稿” | 只接已批准的 GET /inventory；草稿在普通工具列表中不可见 |
| 3 | 用 SA、B-100 试调，再点“发布工具” | 显示 24 件及数据时间，成本与供应商字段不返回；无需重启或重新打包 |
| 4 | 切换沙特运营 lin 并重新授权，点击“运行工具” | 看到同一工具，结果为 24；输入 B-200 得 0，UNKNOWN 得 404。尝试 QA 得 403 |
| 5 | 在 [模拟 ERP](http://127.0.0.1:18082/) 把数量改为 7 并保存，回到工作台重新运行 | 得到 7；若开启慢响应，则 504，不能将其解释为缺货 |
| 6 | 在 ERP 勾选“沙特运营”撤权并保存。先不要刷新目录，直接重发刚才的请求 | 得 403 ERP_REVOKED。记下 traceId 再点“刷新目录”，工具消失 |
| 7 | 切回维护人并授权，打开“调用审计” | 用刚才的编号可查到 lin、SA、工具、拒绝原因和耗时；审计不显示 ERP 票据和业务原文 |
| 8 | 在 ERP 点“恢复默认值” | 恢复 24 件、清除撤权和慢响应。不会删除配置和审计 |

如果弹窗受限，在 ERP 的“本人账号授权”中选同一账号并确认，复制一次性码到工作台“手动绑定或连接 MCP”。码限时 120 秒且只用一次。切换身份会退出本标签页原会话；如需同时观察两个人，请分别在独立浏览器上下文登录。mei 为卡塔尔测试运营，对应 QA，B-100 固定 12 件。

再次演示已有工具时可直接运行，或停用后修改映射、保存并重新试调发布。仅调整未保存的表单不会影响调用。配置、撤权、重启和浏览器刷新是不同操作：
- 保存草稿使之前的试调通过状态失效。停用立即阻止新调用，重新启用需再次试调。
- 工作台重启保留已登记连接、草稿、发布状态和调用记录；本机登录与绑定票据不持久化。ERP 重启重置模拟库存、权限与授权，需重新绑定。
- “撤权”表示 ERP 取消该测试账号的库存权限；“解除绑定”只切断当前网关会话的关联，同时注销其客户端票据。

## 开发者验证

`python scripts/test_release.py` 在临时目录和随机回环端口启动独立 ERP、网关、MCP 客户端与服务进程，使用合成账号。运行前须先 installDist。脚本覆盖同一 stdio 会话发布前后、改数、拒绝、停用、重新绑定、客户端范围、重启恢复和 ERP 不可用。命令不需要 Codex，也不需要启动 18080。

- **HTTP 管理**：POST /api/login → POST /api/bind → POST /api/connect → POST /api/drafts → POST /api/preview → POST /api/publish 或 /api/disable。GET /api/catalog 为维护人配置视图，并不代表可以执行业务查询。测试登录、一次性授权码等完整输入见 [可执行样例](../scripts/test_release.py)。
- **HTTP 工具**：GET /api/tools，POST /api/tools/{name}。请求头 Authorization: Bearer 加当前会话凭据。默认查询体为 `{"site":"SA","sku":"B-100"}`。自定义参数名后应从目录的 inputSchema 读取。角色、账号、票据不能写入工具参数。
- **审计**：维护人 GET /api/audit 返回最近 60 条；GET /api/audit/{traceId} 可按编号查更早的记录。覆盖试调和进入执行器的业务调用，不是全站访问日志；本期没有配置变更审计。
- **MCP**：选择已发布的工具，在工作台复制临时票据，仅放入新进程环境变量 BEAR_TOOL_TICKET，避免写入代码或持久配置。命令为 `java -cp "build/install/bear-mcp/lib/*" dev.bearmcp.release.LiveStdio`。该进程只实现 [MCP 生命周期](https://modelcontextprotocol.io/specification/2025-06-18/basic/lifecycle) 及 [工具接口](https://modelcontextprotocol.io/specification/2025-06-18/server/tools) 的本地子集，支持 ping、tools/list、tools/call。需主动刷新列表，不依赖客户端主动丢弃旧缓存。票据仅可读工具，不能管理。工作台默认按选中工具发票；集成测试还覆盖不限工具名称的测试客户端，此时仍受员工及来源授权约束。
- **独立模拟 ERP**：GET /status、POST /code、POST /exchange、GET /permissions、GET /inventory、POST /unlink；POST /fixture 仅用于本地模拟控制台。控制台故意开放合成数据修改能力，不应接入生产或与非受信任用户共用机器。

## 实现与边界

同一网关内由 Studio 处理会话和授权，Catalog 维护工具定义，Source 只访问固定地址的库存与权限接口。LiveStdio 每次请求都经工作台执行器，不缓存业务权限。原来 18080 的角色切换不会获得新接口权限。客户端票据不是 ERP 访问凭据；绑定时校验测试账号一致。发布的工具按照平台开放范围、客户端票据、ERP 现行权限和站点逐层限制，最终由 ERP 再次核查。权限源故障时返回空目录及原因，调用拒绝，不自动换账号。

| 组件 | 配置 | 说明 |
|---|---|---|
| Studio | BEAR_STUDIO_PORT=18081 | 管理、HTTP 调用、审计；更换端口时 LiveStdio 也使用同值 |
| SimErp | BEAR_ERP_PORT=18082 | 另一个 JVM，仅使用合成数据 |
| 数据目录 | BEAR_DATA=.bear-local | 单写入进程锁；catalog.json 原子替换，audit.db 保存调用索引，已有 calls.jsonl 首次迁移后保留原文件。目录由 Git 忽略 |

首版只允许一个库存连接和一个业务动作，不支持任意 URL、任意方法或通用表达式。允许给站点和 SKU 改入参名称，调整对外返回字段名；源字段只允许 sellable、asOf、warehouseSku、region，前两项必需。维护人有工具管理权，仍需拥有 ERP 本人的读取权才能读数据。测试账号和演示口令公开，预填便于演示，**不构成真实企业身份认证**。真实接入前需替换登录授权体系，并补齐正式数据隔离、审计存储、容量测试和部署治理。本版没有接生产 ERP、真实 SQL、问数服务或网页回放项目。
