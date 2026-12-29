# Bear MCP：AI 开发边界

1. 开始前阅读任务卡、CONTRIBUTING.md 和相关契约，先看 `git status -sb` 与当前分支。一个会话只做一张任务卡。先列允许修改的路径、接口样例和验收项；不要覆盖他人未提交内容。
2. `module/<scope>/<task>` 分支按 scripts/check_scope.py 的目录白名单工作，只改自己的实现、测试或前端目录。不允许顺手改共享文件、全项目格式化、改依赖、改全局配置或放宽测试。遇到缺失契约，先给出最小变更提案并交维护人，不自行扩权。
3. `platform/<task>` 只供维护人处理已批准的共享改动。ToolHandler、Capability、DemoAssembly、DemoSession、Grant、Gateway、BearMcp、Gradle、CI 和数据库迁移均为共享区。修改要能解释对现有工具的影响。
4. 工具模块不导入其他工具模块，不拼接任意 URL/SQL，不接收调用者声明的身份。真实账号、凭据、企业数据及内部工作材料不进仓库。实验接口只允许合成数据。
5. 提交前检查 `git diff` 和未跟踪文件；模块执行 `python scripts/check_scope.py <scope>`，再运行约定测试。报告改了什么、测试结果、未验证项、回滚方式。范围检查失败先解决越界，不能改检查器绕过。不要自行合并到 main、强推或发布。
