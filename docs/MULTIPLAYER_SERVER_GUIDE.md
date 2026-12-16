# 《沉浸战斗 4.2.9》+ Numen 1.20.1 联机开服速查指南

## 1. 模组同步与客户端 Mod 剔除
- **必装且版本一致**：服务端 `mods/` 与每位玩家客户端 `mods/` 都必须放置同一份 `numen-forge-1.20.1-0.1.6.1-all.jar`。
- **朋友端无需填 API Key**：AI 推理请求在召唤者（主人）的客户端本地发出，不占用服务器算力与 API 带宽；其他联机朋友只需装好同版 Mod 即可与同伴聊天、送礼、刷独立好感度。
- **服务端必须移除的常见纯客户端 Mod**（避免 Dedicated Server 启动报找不到 `Minecraft` 渲染类）：
  - 渲染/光影：`embeddium*`、`oculus*`、`rubidium*`、`sodium*`、`entityculling*`、`immediatelyfast*`、`dynamiclights*`、`lambdynamiclights*`
  - 界面/音效/特效：`LegendaryTooltips*`、`Iceberg*`（按实际依赖判断）、`soundphysics*`、`PresenceFootsteps*`、`blur*`、`chat_heads*`、`modmenu*`、`catalogue*`、`configured*`、`betterf3*`、`minemenu*`、`damage_number*`、`AdvancementPlaques*`、`appleskin*`（如报错）
  - 如遇某个 Mod 在服务端报错 `NoClassDefFoundError: net/minecraft/client/...`，按日志类名移出该客户端 Mod 即可。

## 2. 推荐服务端启动脚本（Linux / JDK 17 / Aikar G1GC）

### 4 核 16G 推荐（`8G~10G` 堆，309 Mod 最稳）
```bash
java -Xms8G -Xmx10G \
  -XX:+UseG1GC -XX:+ParallelRefProcEnabled -XX:MaxGCPauseMillis=200 \
  -XX:+UnlockExperimentalVMOptions -XX:+DisableExplicitGC -XX:+AlwaysPreTouch \
  -XX:G1NewSizePercent=30 -XX:G1MaxNewSizePercent=40 -XX:G1HeapRegionSize=8M \
  -XX:G1ReservePercent=20 -XX:G1HeapWastePercent=5 -XX:G1MixedGCCountTarget=4 \
  -XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90 \
  -XX:G1RSetUpdatingPauseTimePercent=5 -XX:SurvivorRatio=32 \
  -XX:+PerfDisableSharedMem -XX:MaxTenuringThreshold=1 \
  @libraries/net/minecraftforge/forge/1.20.1-47.4.10/unix_args.txt nogui
```

### 4 核 8G 极限调优（`5G~5.5G` 堆，务必加 4G Swap）
- 把上面 `-Xms8G -Xmx10G` 改为 `-Xms5G -Xmx5500M`；
- 在 `server.properties` 中设置：
  - `view-distance=6`
  - `simulation-distance=5`
  - `max-tick-time=120000`（防止重型结构生成瞬间触发看门狗杀服）
- 开服前在控制台用自带 `Chunky` 预生图：
  ```
  chunky radius 2500
  chunky start
  ```

## 3. Numen 联机核心玩法与命令速查
- **独立好感度**：
  - 同伴对创建者（主人）默认满好感 **100（死党/挚友）**；
  - 对其他联机朋友默认一般 **15（初识搭子）**，互不串账；
  - 掉分痛快（被打/背叛可大扣），恢复克制（低好感伤痕期上限收紧 + 60 秒防刷冷却）。
- **公屏与私聊互动**：
  - 24 格内公屏直接点名（如 `老墨 帮我挡一下` / `@老墨 来这边`）或 `/msg 老墨 ...`，同伴会立刻听见并按对该玩家的独立好感度回应。
- **高好感护友 & 敌对警戒**：
  - 好感 ≥ 60 的主人或朋友血量告急时，同伴会自动收到紧急救援提醒；
  - 好感 ≤ -50 的敌对玩家持武器凑近 7 格内时，同伴会立刻戒备、呛声或先下手反击。
- **常用指令**：
  - `/numen affinity <同伴名>` — 任何玩家查该同伴对**自己**的好感、心情、心愿与小账本
  - `/numen affinity <同伴名> player <玩家名>` — 主人或 OP 查同伴对指定玩家的好感
  - `/numen affinity <同伴名> set [玩家名] <分数>` — OP 调试好感分数
  - `/numen class <同伴名> <healer|adaptor|master|eater|fighter>` — 《沉浸战斗》为同伴选职业
