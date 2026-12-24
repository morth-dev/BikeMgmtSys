# BikeMgmtSys — 项目与工作约定

> 本文件由 Pi 在每次会话启动时自动加载（项目级 context file）。
> 这里的规则对本项目内的所有操作**始终生效**，无需用户重复说明。

## 项目概览

- **Backend/**: Spring Boot + Maven（Java）
  - 分层：`controller / service / repository / entity / dto / config / exception`
  - 模块：车辆（Bike）、车型（BikeType）、用户（User）、AI 助手（Ai）
  - SQL 脚本：`src/main/resources/db/`
- **Frontend/**: Vue 3 + Vite + TypeScript
  - `src/api/`（`bike.js`、`ai.js`）、`src/views/home/`、`src/components/`
- **docs/**: 各模块完成情况与功能清单

## 强制规则：依赖下载速度评估（必须遵守）

任何**网络下载/安装**操作前，必须按以下流程执行。
适用范围包括但不限于：`npm install` / `pnpm add` / `yarn add`、`mvn dependency:resolve` / `mvn` 首次拉依赖、
`pip install`、`go get`、`git clone`、`curl`/`wget` 拉取大文件、docker pull、下载 JDK/Node/SDK 等。

### 1. 下载前：先评估速度

- 先做**小样测速**或**限时探测**，估算总体积与预计耗时（例：量测 registry / 仓库响应与吞吐，
  或先跑 `--dry-run`、`npm view <pkg> dist.unpackedSize`、查看依赖树总大小）。
- 若无法准确预估，按"最坏情况"估算，并在开始时记录起始时间。

### 2. 执行中：5 分钟硬上限

- 实际下载进程**最长只允许持续 5 分钟**。
- **到达 5 分钟必须强制终止**该下载进程（如 `npm install` 的 PID、`mvn` 进程），
  不得放任其在后台继续跑。
- 终止后清理不完整产物（如 `node_modules` 半成品、`target/` 残留、`*.part` / `*.tmp` 文件），
  避免污染后续操作。

### 3. 超时后：优先询问用户

- 一旦发生"预计或实际超过 5 分钟"的情况，**优先暂停并询问用户**，不要自行反复重试。
- 询问内容必须包含可选项与推荐，例如：
  - 切换国内镜像源（npm: npmmirror / taobao；Maven: 阿里云 `maven.aliyun.com`；pip: 清华 / 阿里云；
    Docker: 国内 registry mirror）
  - 换用其他下载方式（代理、离线包 / `vendor` / 本地缓存、`--offline`、分步小批量拉取）
  - 是否有本地已有的缓存或已下载的包可直接复用
- **明确告知用户哪种方式更好，并说明理由**（速度、稳定性、一致性风险、是否需要改配置）。

### 4. 唯一例外

- 若该依赖**只有这一种下载方式**（无镜像、无替代源），则不必询问，直接执行；
  但仍遵守 5 分钟上限，并在超时后如实告知用户当前状态与剩余风险。

## 通用约定

- 编辑代码前先阅读相关文件，遵循现有分层与命名；不要顺手做大范围重构。
- 回复使用中文，简洁直接；涉及文件时给出明确路径。
- 提交前确认 `git status`，注意本项目存在"文件改名"（如 `BikeContorller.java` → `BikeController.java`）。
