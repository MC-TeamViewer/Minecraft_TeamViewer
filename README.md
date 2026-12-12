# TeamViewRelay · Minecraft 队友位置共享

和队友分头探索时，可以直接在游戏里看到彼此的位置。找到集合点，瞄准后发个报点，队友就能看到标记，不用再把坐标抄到聊天栏。

[Modrinth 下载](https://modrinth.com/mod/team-view-relay/versions) · [CurseForge 下载](https://www.curseforge.com/minecraft/mc-mods/team-view-relay) · [GitHub 全部安装包](https://github.com/MC-TeamViewer/Minecraft_TeamViewer/releases) · [更新日志](CHANGELOG.md)

**加入已有队伍**，先向队友要两个信息：TeamViewRelay 地址和房间号。**自己组队**，只需一人[搭建共享服务](https://github.com/MC-TeamViewer/Minecraft-TeamViewer-Backend)。Mod 装在玩家客户端，不用装到 Minecraft 服务器。只想在浏览器看地图，可以直接用[网页脚本](https://github.com/MC-TeamViewer/Minecraft-TeamViewer-Web-Script)。

## 我该下载哪个包？

以下说明适用于 `v0.10.0-proto0.9.2`。看启动器里的加载器和 Minecraft 版本，**只选一个** TeamViewRelay `.jar`，放进当前游戏实例的 `mods/` 目录。

| 我的游戏 | 推荐下载 | 还要装什么？ |
| --- | --- | --- |
| Fabric 1.18 至 26.4 | 文件名有 `Fabric` 和 `All-in-One` 的通用包 | 对应游戏版本的 [Fabric API](https://modrinth.com/mod/fabric-api) |
| NeoForge 1.20.2 至 26.4 | 文件名有 `NeoForge` 和你的游戏版本的独立包 | 无需 Fabric API。通用包仍属实验性 |

例如 **1.21.11 + Fabric**，选 Fabric 通用包即可，不要再放一份 1.21.11 独立包。Forge 和 NeoForge 不能混用。

同名文件有两个时，选**不带 `QUIC-On-Demand`** 的内嵌版，首次连接不用再下载组件。想减小安装包可选按需版：WebSocket 直接用，首次使用 WebTransport 或 QUIC 时点击「下载并连接」。

> 从旧版升级？先退出游戏，备份并把 `config/team-view-relay.json` 移到 `config/team-view-relay/team-view-relay.json`。如果新文件已经存在，请先对照设置，不要直接覆盖。

## 和队友试一次报点

1. 进入游戏，按 `O` 打开配置。**Minecraft 26.2 起**默认改为单引号键 `'`。按键冲突时，到「选项 → 控制 → 按键绑定」里修改。
2. 在「服务器URL」粘贴队友给的共享服务地址，填相同的「房间号」。这里填的不是 Minecraft 联机地址。
3. 点「保存服务器设置」，再点「连接」。双方都看到「已连接」后，进入同一服务器、同一维度，开启渲染。
4. 在按键绑定里为「快速报点」设一个键，瞄准附近地面按一下，让队友确认能看到标记。也可以在配置里开启中键双击报点。

连接后，同房间的人可以看到你上报的位置、附近实体、报点和共享路标等信息。房间号用于分组，不是登录密码。只连接信任的服务，使用前先确认服务器允许这些功能。

## 地址怎么填？

新版后端允许 Mod 和网页共用一个地址。下面是示例，请替换为队伍的实际地址，保留开头的协议名。

| 地址示例 | 适用情况 |
| --- | --- |
| `wss://relay.example.com` | 队伍提供 WebSocket，Mod 和网页都能用 |
| `https://relay.example.com:8766` | 队伍启用了 WebTransport，网络允许 UDP |
| `quic://relay.example.com:8767` | 仅 Mod，后端需启用裸 QUIC |
| `ws://127.0.0.1:8765/` | 后端就运行在自己这台电脑上 |

只填域名会用 WebTransport，不会自动改用 WebSocket。使用旧后端时，Mod 的 WebSocket 地址可能需要 `/mc-client`；**不要把它加在 HTTPS 地址后面**。已有自定义路径请按管理员提供的地址填写。

## 常见问题

- **连接失败？** 把鼠标移到「连接失败」查看原因。WebTransport 报 404 时先核对路径；UDP 不通时，向管理员索取 `wss://` 地址。
- **已连接但看不到队友？** 先核对后端、房间号和维度，再检查玩家方框、追踪线和渲染距离。快速报点默认没有绑定按键。
- **需要小地图吗？** 不需要。Fabric 可选 JourneyMap 或 Xaero 系列；Fabric 26.4 暂不支持 JourneyMap 联动。NeoForge 暂不支持 JourneyMap、Xaero 和 SimMC 原生联动。
- **能看离线位置吗？** 需要房间接入提供历史位置的数据源，并在配置中开启显示。标记表示最后一次记录，不是实时坐标。

<details>
<summary>启动失败？检查 Java、加载器和实验性版本</summary>

- Minecraft 1.18 至 1.20.4 用 Java 17，1.20.5 至 1.21.11 用 Java 21，26.x 用 Java 25。
- Fabric 26.3 和 26.4 需要 Fabric Loader 0.20.1 或更高版本。
- NeoForge 26.2 至少需要 26.2.0.95，26.4 至少需要 26.4.0.24-beta。通用包启动失败时，先移除它，换用对应版本的独立包。
- NeoForge 的 1.20.3、1.20.5、1.21.2、1.21.6、1.21.7、1.21.9 和 26.4 目标依赖 beta 加载器，均属实验性。详见[版本清单](gradle/minecraft-versions.properties)。

</details>

[地图联动、敌友关系和下载设置](docs/settings.md) · [反馈问题](https://github.com/MC-TeamViewer/Minecraft_TeamViewer/issues) · [构建指南](docs/building.md) · [Mod API](docs/public-api.md)
