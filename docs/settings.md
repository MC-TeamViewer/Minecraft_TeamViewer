# 地图、报点与连接设置

[返回首页](../README.md)

## 地图联动

以下是 Fabric 的可选联动，未安装不影响基本共享。NeoForge 暂不支持 JourneyMap、Xaero 和 SimMC 原生联动，Fabric 26.4 暂不支持 JourneyMap 联动。

- Mod Menu：方便直接打开配置页
- Xaero Minimap：共享路标联动
- Xaero World Map：远程玩家追踪联动
- JourneyMap：共享路标和远程玩家地图显示联动

### 离线玩家最后位置

协议 `0.6.4` 可接收由权威外部数据源维护的离线玩家最后位置。此功能默认关闭，可在配置页单独启用；
世界渲染中的方框和追踪线可分别控制，玩家名称与本地时间标签只在最后位置 512 方块内绘制，以限制
远距离玩家较多时的渲染开销。开启总开关后，已支持的 JourneyMap、Xaero Minimap 和 Xaero World Map
也会使用独立标记显示这些记录。玩家重新上线、功能关闭、断线或切换世界时会清理对应历史标记。

Minecraft 26.1.2 + JourneyMap 6.0.5 的小地图只绘制当前视口内的 Relay 玩家标记；视口外玩家不会
进入 JourneyMap 的离屏标签布局，但仍保留在全屏地图中。在线/离线地图标记、世界信标与 Mod 自身的
玩家方框和追踪线使用独立开关。

连接支持协议 `0.7.0` 的后端且 Tab 历史同步未关闭时，common 会仅按离线玩家 UUID 查询最近一次 Tab
标签，并把实时 Tab（优先）与历史记录交给本地“Tab 标签敌我识别”插件。插件的友军、敌军和中立结果会
着色世界方框、追踪线、标签、JourneyMap 和 Xaero Minimap；Xaero World Map 的稳定 tracker API 只能投影位置。

协议 `0.9.2` 起，在线和离线位置均优先采用逐玩家手动标记（包括中立），其次是可信位置源指定的敌军关系，再看自动识别结果。位置源指定只影响显示，不改变攻击保护。

其他 Mod 可通过 Common SDK API v2 的 `TeamViewRelayApi.lastSeenPlayers()` 读取当前可见的不可变历史快照；
旧协议客户端不会收到该数据范围，原有实时玩家同步不受影响。

### 将个人城镇敌友关系导入 Web

1. 在 Mod 的插件页启用“Tab 标签敌我识别”，进入服务器后运行 `/town` 或 `/t`。
2. 等待插件显示完整采集结果，然后点击“复制关系档案到 Web”。
3. 回到网页地图设置的“敌友关系”页，从剪贴板导入并确认预览。

关系档案包含本城、友城、敌对/交战城镇、友方成员和采集时间，只通过本机系统剪贴板流转，
不会发送到 TeamViewRelay 房间。网页端保存、优先级和覆盖规则以 Web 脚本页面说明为准。

## 报点和显示

### 显示与联动能力

- 远程玩家方框（Box）
- 追踪线（Tracer）
- 敌我中立颜色映射
- 报点渲染样式切换：`beacon` / `ring` / `pin`
- 可选穿墙显示报点和方框（xray）
- Xaero / JourneyMap 路标与玩家显示联动

### 报点机制

- 支持按键快速报点和中键双击报点
- 可启用中键单击取消准星附近本人报点
- 实体死亡后可自动撤销相关报点
- 每位玩家的快捷报点支持数量上限和超时清理

## 按需下载

从 `v0.10.0` 起，每个包都有内嵌版和文件名带 `QUIC-On-Demand` 的按需版，二选一安装。内嵌版的
QUIC 依赖覆盖 Windows x64、Linux x64/ARM64 和 macOS x64/ARM64。按需版首次连接裸 QUIC 或 WebTransport 时，在配置页
点击「连接」，查看下载量和来源后点击「下载并连接」。配置首页会显示下载进度条、百分比和本次下载量。
点击「取消下载」可中止请求并停止本次连接，关闭配置页则会继续下载。已校验的依赖会保留，下次只需确认并下载剩余文件。
使用 `ws://` 或 `wss://` 时可直接连接。裸 QUIC 只下载基础依赖和当前平台的 native；WebTransport 另需约
1.13 MiB 的 HTTP/3 组件。两者共享缓存，切换无需重启游戏。

## 连接地址和旧版迁移

连接地址说明：

- 新配置默认 `ws://localhost:8765/`。网页与 Mod 都使用根路径 `/`，握手时自动区分身份。
- 启用 WebTransport 后，网页和 Mod 可填写同一地址，例如 `https://example.com:8766`。
  新输入的裸域名和 `http://` 按 HTTPS 处理，未写端口使用 443，需对应 UDP 入口支持 WebTransport。
  显式 `?suite=plain`、`?suite=zstd` 或 `?suite=zstd-dict` 优先于本地压缩开关；不指定则使用 Mod 配置。
- `quic://example.com:8767` 使用裸 QUIC。连接失败时重试原地址，不会自动切换协议。
  手动切换 WebSocket 时，两端均可使用 `wss://example.com`。
  新输入的非本机 `ws://` 会升级为 `wss://`。旧配置中的 HTTP(S) 地址按原 WebSocket 语义迁移为 WS(S)，
  不改变原有路径。如要切换到 WT，请在游戏配置页重新输入 HTTPS 地址。
- 历史兼容（Legacy）：旧后端请显式填写 WS `/mc-client`（Mod）、`/web-map/ws`（网页）或 WT `/web-map/wt`。
  `/mc-client` 仅用于 WebSocket。若 WebTransport 返回 HTTP 404，请检查地址，改用根路径或 `/web-map/wt`。
  已配置的历史路径和自定义代理路径保留，不探测或自动切换路径。请先升级后端再使用根入口。
