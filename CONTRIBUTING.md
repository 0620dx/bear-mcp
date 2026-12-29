# 一个任务、一个分支、一个工作目录、一个主责人

第一轮由仓库维护人负责集成。每个模块作者可以使用自己的 AI 助手。先读 [需求](docs/product.md)、[架构](docs/architecture.md)、[HTTP 契约](docs/http.md) 和 [AI 约定](AGENTS.md)。**本基线合入 main 后**再按下面命令分工；若基线还在评审，从已批准的基线提交建分支，检查时传相同的 `--base`。

## 1. 先派任务，不派整套系统

| scope | 可改目录（其余只读） | 第一轮任务示例与边界 |
|---|---|---|
| inventory | src/{main,test}/java/dev/bearmcp/tools/inventory/ | INV-01：验证库存为 0 和查无记录不能混淆，不改权限 |
| analytics | src/{main,test}/java/dev/bearmcp/tools/analytics/ | ANA-01：用样例明细计算变化值，补基期为零的模块测试，不接真实模型 |
| cod | src/{main,test}/java/dev/bearmcp/tools/cod/ | COD-01：测试部分回款与足额回款，不改变公共参数或自动催收 |
| lab | src/{main,test}/java/dev/bearmcp/lab/ | HTTP-01：补 HTTP 响应契约测试，禁止更改授权实现 |
| ui | src/main/resources/lab/、scripts/ui/ | UI-01：改进结果可读性，基于现有接口，不改 Java |
| skill | skills/weekly-review/ | SK-01：补缺少权限和缺少历史快照的回答示例 |
| 平台维护人 | 共享契约、装配、授权、构建、CI、跨模块测试与迁移 | 先发契约，再分模块并行，最后接入和回归。不得把所有人都设为平台任务 |

两个人时：你做集成与权限，另一人做一个业务工具。三个人时，第三人独立做 UI。不要同时派两张会改同一目录同一文件的卡。开发者间传递契约、测试和提交，不依赖 AI 聊天上下文。

## 2. 分支与 worktree

不同电脑各自 clone；同一台电脑上多个 AI 会话必须打开不同的 worktree 根目录，不能共享同一工作区切分支。以下命令在仓库根目录执行：

```sh
git fetch origin
git worktree add -b module/inventory/INV-01 ../bear-inventory origin/main
git worktree add -b module/analytics/ANA-01 ../bear-analytics origin/main
git worktree list
```

把库存任务交给打开 ../bear-inventory 的 AI，问数同理。多个调试台同时启动时分别设置 BEAR_LAB_PORT，例如 18081、18082。无需为并行开发拆成多个后端服务。

## 3. 复制给 AI 的任务卡

```text
任务：INV-01；负责人：填写名字；基线：填写提交 SHA；分支：module/inventory/INV-01。
只允许：src/main/java/dev/bearmcp/tools/inventory/、src/test/java/dev/bearmcp/tools/inventory/。
先读 AGENTS.md。目标：保护“零库存”和“未知 SKU”语义，写模块回归测试。
输入输出：SA / B-100 → 24，SA / B-200 → 0，未知 SKU 不能当 0。
不得改：公共契约、权限、构建、注册表、前端、其他工具和已有断言。
若需要新字段：停在接口提案，列出字段、兼容性、影响模块和测试，不自行改公共代码。
交付：变更文件、测试及退出码、未验证点、回滚方式。不要自行合并或发布。
```

## 4. 交付门槛

从任务工作区根目录运行（Windows 把 ./gradlew 换成 .\gradlew.bat，可加 -PuseHuaweiMirror）：

```sh
python scripts/check_scope.py inventory --base origin/main
git diff --check
./gradlew test installDist
python scripts/smoke.py
```

范围检查比较分叉点以来的变化，包含本地未暂存、已暂存、未跟踪的非忽略文件，移动文件按删除和新增判断。提交前再看 `git diff --cached`。检查 PR 时指定 `--base <基线> --head <提交>`。基线未知会失败，不要改成 HEAD 冒充已检查。

**提交流程**：一个 PR 只交一个模块，使用仓库模板。公共改动先开单独提案，给出旧/新输入输出、权限、迁移与回滚样例；维护人走 `platform/<task>`，评审后再让业务分支同步。冲突时只在自己的分支解决，不覆盖公共文件。合入后出现回归优先 revert 对应提交；避免重写共享历史。

## 5. 哪些是真正的限制

- 分支和 worktree 只是文件隔离，不是权限沙箱。AGENTS.md 是约定，路径检查只能发现越界，不能阻止读文件或编辑本地代码。对不可信协作者用独立环境、无生产凭据和最低仓库权限。
- PR 工作流使用目标分支上的检查脚本校验模块范围，再跑 Gradle 和 stdio 测试。平台分支只发警告，**不能靠分支名证明维护人身份**。首次引入规则的 PR 用 platform 分支；以后仓库维护人要审核公共改动，包括 CI 自身。
- 当前 CODEOWNERS 只指定仓库所有者；团队到位后再添加真实模块审核人。在 GitHub 为 main 配置 PR、必需检查、禁止强推，具备独立审核人后再开启代码所有者审批并限制绕过。不要单人开启只能本人批准的流程。配置文件不会自动改变远端分支保护。参考 [CODEOWNERS](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/about-code-owners) 和 [保护分支](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches)。
