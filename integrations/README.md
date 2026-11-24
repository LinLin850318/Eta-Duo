# integrations —— 上游开源生态（源码级集成）

本目录以 **git submodule** 形式完整引入 DSH / Voyager / Operit 生态的上游仓库，
不改写上游源码，按 `manifest.json` 中锁定的 commit 检出。

| 目录 | 上游 | 技术栈 | 在 Eta Duo 中的角色 |
| --- | --- | --- | --- |
| operit | AAswordman/Operit | Android / Kotlin | 端侧智能体与工具编排参考实现、可执行能力层 |
| dsh-std | ccch1mneyyy/dsh-std | TypeScript | 生态标准库/协议契约 |
| dsh-ecosystem-spec | ccch1mneyyy/dsh-ecosystem-spec | TypeScript | 规范与一致性测试 |
| dsh-auth | ccch1mneyyy/dsh-auth | TypeScript | 认证与凭据 |
| dsh-ops | ccch1mneyyy/dsh-ops | TypeScript/原生 | 运维与远程执行 |
| dsh-context | ccch1mneyyy/dsh-context | TypeScript | 上下文/记忆 |
| dsh-ego-browser | ccch1mneyyy/dsh-ego-browser | TypeScript | 浏览器自动化 |
| dsh-blender-plugin | ccch1mneyyy/dsh-blender-plugin | Python/TS | Blender 桥接 |
| dsh-tui-vscode | ccch1mneyyy/dsh-tui-vscode | TypeScript | 终端 TUI / VS Code |
| ds-harness-remote | ccch1mneyyy/ds-harness-remote | Node.js | 远程 harness 宿主 |
| dsh-go-market | ccch1mneyyy/dsh-go-market | TypeScript | 能力市场 |
| deepseek-bot | ccch1mneyyy/DeepSeek-Bot | Python/Docker | 服务端对话编排 |
| voyager / voyager-cli | ccch1mneyyy | TypeScript | 浏览器扩展与 CLI |
| dsh-go | ccch1mneyyy/dsh-Go | Go | 本地内核与服务 |

检出方式：

```bash
git submodule update --init --depth 1
```

应用内的「开源生态」页读取 `app/src/main/assets/integrations/manifest.json`，
展示每个上游的用途、技术栈、许可证与锁定版本；Node/Python 类插件通过
TerminalRuntime（Termux 通道）或 Shizuku 远程执行入口调用，宿主不内置 Node。
