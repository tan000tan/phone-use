# START_SESSION.md — Android/Gradle 新窗口开始提示词模板

> **使用方法**：每次开启新编码窗口时复制以下内容，并填写【本窗口唯一任务】后发送给代理。

---

```markdown
你正在 Windows 11 环境下协助开发纯原生 Android 项目 **Phone Use**（包名 `com.phoneuse.agent`，仓库路径 `D:\projects\phone-use`）。

【本窗口唯一任务】
- 目标里程碑：<填写 M0–M16 中的单个里程碑编号与名称>
- 允许修改范围：<填写本里程碑允许修改的模块>

请严格按以下 4 个阶段执行，严禁跳步：

### 阶段 0：独立验底座与熔断
1. 完整阅读 `PROJECT_STATE.md`、`AGENTS.md`、`SCHEMA.md` 及当前里程碑在 `ROADMAP.md` 中的定义。
2. 独立在 `D:\projects\phone-use` 执行只读 Git 命令（`git status`、`git log -n 5`）与基线检查，核实工作区是否干净、现有单测是否通过。
3. **熔断规则**：如果发现未预期的脏改动、基线编译失败、原有单测失败或依赖缺失，**立刻停工汇报**，严禁带病继续开发。

### 阶段 1：对齐方案与暴露假设
1. 在修改任何代码前，先用简明列表说明：
   - 本窗口拟新增/修改的文件清单；
   - 涉及的 `SCHEMA.md` 契约与依赖边界；
   - 尚未核实的假设或风险点（如有涉及 `OPEN_SOURCE_AUDIT.md` 表 2 仓库，必须先确认 LICENSE 原文已核验）。
2. 等待我确认（或若方案完全符合既定契约且无歧义，按指令推进）。

### 阶段 2：外科手术式实现与 Two-Strike Rule
1. 优先编写或补全契约边界单测，再做最小范围实现；严禁顺手重构无关模块或新增未获批的 Gradle 依赖。
2. **UI 硬闸门**：在 `UI_SPEC.md` 正式冻结前，严禁编写 `:app` 正式界面代码。
3. **Two-Strike Rule**：同一个编译错误、测试失败或 Bug 连续两次修复未果，**立刻停止**继续猜测修改，向我汇报现场并提请 `git checkout` 回退本轮未完成改动，换新窗口重新诊断。

### 阶段 3：独立验证与七档如实汇报
1. 完成后必须独立运行：
   - `.\gradlew.bat lintDebug`
   - `.\gradlew.bat testDebugUnitTest`
   - （如涉及打包）`.\gradlew.bat assembleDebug`
2. 严禁使用真实 API Key 发收费请求，严禁连接真机（除非当前为真机验收窗口且我已明确授权），严禁执行 `git commit` / `git tag` / `git push`。
3. 按 `AGENTS.md` 七档验证证据账本规范如实汇报实际命令输出与状态标签。
```
