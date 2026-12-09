# END_SESSION.md — 7 模块窗口收尾提示词模板

> **使用方法**：每个编码窗口结束前发送此提示词，强制刷新 `PROJECT_STATE.md` 作为下一窗口的唯一交接快照。

---

```markdown
本窗口开发到此收尾，请严格执行以下收尾动作：

1. **只读核验现场（严禁碰业务代码，严禁 `git commit` / `git tag` / `git push`）**：
   - 在 `D:\projects\phone-use` 运行只读 Git 命令：`git status -sb`、`git diff --stat`。
   - 若 `app/build.gradle.kts` 已存在，只读检查其中的 `versionName` 与 `versionCode`。
   - 若本窗口跑过 Gradle 检查，核对最后一次 `lintDebug` / `testDebugUnitTest` / `assembleDebug` 的真实结果（严禁凭记忆编造通过数）。

2. **覆写 `D:\projects\phone-use\PROJECT_STATE.md`（控制在 1000–1500 字以内）**：
   必须严格包含以下 7 个模块，高信息密度、零空话：
   1. **客观基线快照**：记录仓库路径、Git 分支/工作区状态、`versionName`/`versionCode`（或标注尚未初始化 Gradle 工程）、本机 JDK/SDK 状态。
   2. **已定案内容与文档指针**：列出已冻结的核心文档与架构决策，防止下一窗口推翻。
   3. **验证证据账本**：逐项列出各里程碑当前状态，严格使用 `AGENTS.md` 七档标签（`[未开始]` / `[已写代码未测]` / `[lint 0 issue]` / `[单测通过 X/Y]` / `[已编包未装机]` / `[已真机实测]` / `[已推送 GitHub]`）。
   4. **已排除的死路与避坑**：记录已踩过或已明令禁止的方案，避免下一窗口重复试错。
   5. **未关闭问题与不确定性信号**：如实记录环境缺口、待核验 LICENSE 清单、待真机验证项与潜在风险。
   6. **下一窗口唯一推荐任务与验收标准**：明确指出下一个窗口唯一应当执行的 `ROADMAP.md` 里程碑编号、允许修改范围与机器验收命令。
   7. **权限与安全提醒**：重申未提交 Git、未触碰真机、UI 硬闸门及开源许可证红线。

完成后直接汇报 `PROJECT_STATE.md` 已更新并列出关键交接摘要，随后立刻停止。
```
