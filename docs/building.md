# TeamViewRelay Mod 构建指南

[返回首页](../README.md)

首次构建前，在仓库根目录执行 `git submodule update --init --recursive`。

Fabric Loader、Fabric API 和 NeoForge 的精确下限由
[`gradle/minecraft-versions.properties`](../gradle/minecraft-versions.properties) 锁定，并写入对应
Jar 的 Loader 元数据。不要通过修改依赖元数据把某个独立版强行用于文件名范围之外的版本。
`neoforge_version` 是可复现的构建 pin，`neoforge_version_range` 是玩家可用范围，`stability`
只用于标记发布渠道。维护者可用 `latest-neoforge-runtime-matrix` 查询每条 beta 线的最新官方版本。

## 从源码构建

```bash
./gradlew build
```

该命令保持原行为，默认构建 Fabric 1.21.8。构建单个其他 Fabric 家族时使用
`fabric_target`；26.x 的 Gradle 本身也必须运行在 Java 25 上：

```bash
JAVA_HOME=/path/to/jdk-25 ./gradlew -Pfabric_target=26.1.2 :fabric:build
JAVA_HOME=/path/to/jdk-25 ./gradlew -Pfabric_target=26.2 :fabric:build
```

使用 Task 一键完成全矩阵构建：

```bash
task build
```

该任务会从版本清单读取全部 Fabric 发布家族和精确 Minecraft runtime，构建全部
NeoForge 目标、组装 Fabric 与 NeoForge 两个 All-in-One，最后按同一份规范化清单校验发布文件。
Adapter 构建和精确 Fabric runtime 检查会按 CPU 和可用内存自动并行。Linux 还会计入当前 cgroup
及其父组的内存余量，macOS 和 Windows 读取系统可用物理内存。自动并发按每路 7 GiB 估算，
另为系统预留 2 GiB，最多启动 8 路，每路最多使用 2 个 Gradle worker。内存探测失败时使用单路。
公共 runtime 准备及两个 All-in-One 的组装保持串行。可以显式调整并发数，低内存或排障时用
`JOBS=1` 恢复串行。

```bash
task build JOBS=4
task build JOBS=1
```

每个子任务的完整输出保存在 `build/parallel-logs/adapters/` 和
`build/parallel-logs/fabric-runtimes/`；控制台只显示开始、结束、耗时和失败日志末尾。并行目标还使用
各自的 `build/parallel-project-cache/`，防止不同版本的同名 Gradle 任务互相清理输出。
使用 `minecraft_targets.py list-*` 命令查询当前数量和范围，避免文档复制易过期的版本表。

本机至少需要 JDK 21、25；JDK 17 是可选的。Java 17 目标会优先使用精确的 JDK 17，
找不到时可由更高版本 JDK 运行 Gradle，并通过 `--release 17` 保持产物兼容 Java 17。
任务会优先读取 `JAVA17_HOME`、`JAVA21_HOME`、`JAVA25_HOME`，也会自动检查当前
`JAVA_HOME` 和常见系统 JDK 目录。例如：

```bash
JAVA21_HOME=/path/to/jdk-21 \
JAVA25_HOME=/path/to/jdk-25 \
task build
```

若系统已经能自动发现 JDK 21，也可以只把当前环境切到 JDK 25：

```bash
JAVA_HOME=/path/to/jdk-25 task build
```

所需 Gradle JDK 版本由同一份 Minecraft 目标清单生成，CI 也使用该命令安装对应的 JDK：

```bash
python3 scripts/minecraft_targets.py list-gradle-java
python3 scripts/minecraft_targets.py latest-neoforge-runtime-matrix
```

`build-artifacts` 最终包含清单定义的全部可发布 Jar；实际数量由目标清单推导，文件名直接写明
Loader 和 Minecraft 支持范围：

- Fabric 多版本家族：`TeamViewRelay-Fabric-MC1.18-to-1.18.2-<mod_version>.jar`
- Fabric 单版本家族：`TeamViewRelay-Fabric-MC1.20.2-<mod_version>.jar`
- NeoForge 单版本目标：`TeamViewRelay-NeoForge-MC1.20.2-<mod_version>.jar`
- Fabric 全版本包：`TeamViewRelay-Fabric-MC1.18-to-26.4-All-in-One-<mod_version>.jar`
- NeoForge 全版本包：`TeamViewRelay-NeoForge-MC1.20.2-to-26.4-All-in-One-<mod_version>.jar`

同一 Loader 的独立版和 All-in-One 二选一安装，不能同时放入 mods 目录。`build/adapter-artifacts`
和 `build/neoforge-adapter-artifacts` 下的 slim adapter 仅供打包使用，不是玩家可安装产物。

维护者发布版本时应按 [`docs/releasing.md`](releasing.md) 完成版本、测试、校验和、标签和
GitHub Release 检查，不要直接发布单个默认 Gradle 构建产物。

Loader 公开 Mod ID 分别为：Fabric `team-view-relay`、NeoForge `team_view_relay`。NeoForge 使用下划线
是因为 FML 的 Mod ID 语法不允许连字符；配置文件名、协议身份和功能行为不因此改变。

开发调试客户端：

```bash
./gradlew runClient
```

## GitHub Actions 构建

常规推送、PR 和定时检查不上传 Artifact。需要下载 CI 构建结果时，在手动运行
`Team View Relay Mod CI` 时勾选 `upload_release_jars`，只保留通过校验的正式 Jar 和
`SHA256SUMS`，有效期 1 天。此操作不会创建 Release。

同一次构建在一台 runner 上依次处理 Fabric、现代 NeoForge 和旧版 NeoForge。
每组先联网预取依赖，再离线编译和校验，完成后清理本组游戏文件。只有公共 Gradle
依赖使用跨运行缓存。定时任务仍检查精确运行版本，不组装发布包。

## 开发与构建

常用命令：

```bash
./gradlew build
task build-target TARGET=1.21.8
task build-neoforge-target TARGET=1.21.8
task check-fabric-runtime RUNTIME=1.21
./gradlew runClient
```

需要直接调用 Gradle 时，Fabric 使用 `-Pfabric_target=<版本>`，NeoForge 使用
`-Pneoforge_target=<版本>`；Taskfile 会自动选择目标需要的 JDK。

主要代码目录：

- `common-sdk`：平台无关的 Adapter SDK 编译边界（snapshot、事件、UI/HUD/世界渲染命令和插件端口）
- `common/src/main/java`：网络、配置、同步、战局地图、HUD/世界渲染规划等唯一业务实现
- `client-bootstrap/src/main/java`：Java 17 Loader 中立启动编排和 Adapter TCK
- `fabric-bootstrap/src/main/java`：Java 17 Fabric Loader 薄入口
- `fabric/src/shared`：所有 Fabric adapter 共用的默认实现
- `neoforge-adapter/src/shared`：modern ModDev 与 legacy UserDev 共用的 NeoForge 默认实现；
  两个 Gradle 工程只是编译前端，不拥有第二份源码
- `fabric/src/compat` / `neoforge-adapter/src/compat`：按 HUD、网络、渲染、Screen 等真实 API 边界复用的兼容层，
  每层通过 `layer.properties` 声明适用 adapter
- `fabric/src/version/<adapter>` / `neoforge-adapter/src/version/<adapter>`：adapter 身份文件及单版本最终覆盖
- `fabric/src/main/resources`：Fabric 公共资源与语言文件
- `universal`：Fabric All-in-One 元数据、组装和产物守卫
- `neoforge-aio`：Java 17 NeoForge AIO 外壳、目标选择、Mixin 选择与 JarJar 组装
- `adapter-relocator`：按实际 adapter class 精确重定位 NeoForge slim adapter 的构建工具

使用 `python3 scripts/minecraft_targets.py source-plan <目标> [--loader neoforge] [--format json]` 可以查看
每个有效文件来自 shared、compat 还是具体版本。版本代码只能实现 Common Adapter SDK，
不得复制业务逻辑。完整边界与打包约束见
[`docs/adapter-sdk.md`](adapter-sdk.md) 和
[`docs/multi-version-packaging.md`](multi-version-packaging.md)。

## 协议 / 版本兼容

当前版本基线：

- Minecraft 支持范围以 `gradle/minecraft-versions.properties` 为唯一来源；运行
  `python3 scripts/minecraft_targets.py list-fabric`、`list-neoforge` 或 `list-official` 查询
- Mod：`v0.10.0-proto0.9.2`
- 协议版本：`0.9.2`
- 最低兼容协议版本：`0.6.1`

子模块与协议仓库：

- 推荐使用 `git clone --recursive`
- 已有仓库可执行 `git submodule update --init --recursive`
- 当前依赖锁定在 `third_party/TeamViewRelay-Protocol` 的指定 commit，不会自动跟随远端更新

升级协议版本的常规流程：

```bash
git -C third_party/TeamViewRelay-Protocol fetch --tags
git -C third_party/TeamViewRelay-Protocol checkout proto/v0.9.2-alpha.1
git add third_party/TeamViewRelay-Protocol
./gradlew build
```

版本号采用“双版本号”约定，例如 `v0.10.0-proto0.9.2`：

- 前半段是程序版本号，用于表示 Mod 自身功能迭代
- 后半段是网络协议版本号，用于表示可与哪些配套组件互通

只有协议版本兼容的 Mod、后端和网页地图脚本，才能稳定协同工作。
