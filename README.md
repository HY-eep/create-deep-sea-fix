# Create Deep Seas Fix

针对 **Create Deep Seas（`create_submarine`）2.2.4** 的浮力筒（Floater）性能修复模组。  
Minecraft 1.21.1 / NeoForge 21.1.249。

| 项目 | 内容 |
|---|---|
| 修复版本 | 1.0.0 |
| 模组 ID | `create_deep_sea_fix` |
| 目标模组 | `create_submarine` 2.2.4（版本范围 `[2.2.4,2.2.5)`） |
| 依赖 | Create Deep Seas 2.2.4、Sable、Create、Create Aeronautics |
| 交付文件 | `create-deep-sea-fix.jar` |
| 发布页 | https://github.com/HY-eep/create-deep-sea-fix/releases |
| 许可 | MIT |

本模组是一个**只做性能修复**的 Mixin 附属：不新增方块、物品、配方、命令、网络包，也不修改存档格式或浮力公式。

## 修复了什么

`浮力桶异常信息.txt` 中列出的 5 个问题都已处理：

1. **每个浮力桶每 tick 向上扫描 200 格水体**：改为每个集群只采样一次水位，并在集群内共享；有水面时缓存 20 tick，无水面时 5 tick 后重试。
2. **`getCluster()` 只有 5 tick 缓存且每个浮力桶各自 BFS**：改为共享集群列表、100 tick 缓存，并在浮力筒加载/移除时通过 epoch 失效。
3. **`sable$physicsTick()` 重复调用 `getCluster()`**：物理 tick 只取一次集群列表，并由缓存的 master 汇总受力。
4. **扫描时每个方块都调用一次 `realFluidState(Level, BlockPos)`**：先解析一次 chunk，再直接走 `realFluidState(ChunkAccess, BlockPos)`；水位只在集群级别扫描，不再逐桶逐格扫描。
5. **`applyForce()` 每次分配新的 `Vector3d` 与 `Quaterniond`**：每个浮力桶复用一套数学暂存对象，且不再重复查询 Sable handle/velocity。

另外，`serverTick` 现在每个集群每 tick 只向 Sable 查询一次 handle、速度与密封状态，而不是每个浮力桶各查一次（并在 `applyForce` 中重复查一次）。

## 行为保持

以下内容与 2.2.4 保持一致：

- `PRESSURE_THRESHOLD = 50`
- `PRESSURE_CHECK_INTERVAL = 20`
- `MAX_WATER_SCAN = 200`
- `FLOATER_LIFT`、`BALLAST_FORCE_MULTIPLIER` 与完整浮力公式
- 压力爆炸判定、碰撞判定、`recordedForceVec` 仍按集群汇总；修正了“master 自身没有受力时成员受力被丢弃”的旧条件
- 方块 ID、行为、掉落、配方均未改动

为了让修复在不改玩法常数的前提下生效，有两处物理计算变为**集群共享**：

- 同一集群在同一 tick 共享 Sable handle / 速度 / 密封状态；
- 同一集群共享一个水位采样，采样点为集群中最低的浮力筒（如果它都在水面上，则整个刚性集群也都在水面上）。

这两处是性能修复的核心取舍，也是文件“集群级水位扫描”建议的落地方式。

## 安装

1. 确认 `mods` 中已有 `create_submarine-2.2.4.jar`，以及它依赖的 Create、Sable、Create Aeronautics。
2. 将 `create-deep-sea-fix.jar` 放入 `mods`。
3. 启动 Minecraft 1.21.1 / NeoForge 21.1.249。建议客户端与服务端同时安装；本模组没有新增网络协议。
4. 如果以后升级 Create Deep Seas 到 2.2.5 或更高版本，请先移除本模组。版本范围被刻意限制为 `[2.2.4,2.2.5)`，避免在目标类/方法已经变化的版本上应用 Mixin。

## 验证

### 1. 原版 2.2.4 的问题确认

反编译 `create_submarine-2.2.4.jar` 后确认：

- `countWaterAbove` 的上限是 200，扫描循环内每格调用 `CompartmentTracker.realFluidState(Level, BlockPos)`；
- `serverTick` 的水位计算是**每个 tick**执行的（压力分支是每 20 tick）；报告中的“每 20 tick 两次扫描”偏保守，最坏情况比报告估算更高；
- `getCluster` 的缓存条件确实是 5 tick，且 `cachedCluster` 是每个 `FloaterBlockEntity` 自己的字段；
- 原版 `serverTick` 本身不调用 `getCluster`，`getCluster` 来自 `sable$physicsTick` 中的 `getMaster()` 和后续的第二次 `getCluster()`；报告的“重复 BFS”结论成立；
- `applyForce` 字节码中确有 `new Vector3d` 与 `new Quaterniond`。

详细分析见 [docs/analysis.md](docs/analysis.md)。

### 2. 运行时计数对比

在隔离测试实例中放置 100 个 `create_submarine:floater`（10×10 层）并组装为 Sable 子世界，测量 100 个 server tick：

| 指标 | 无修复（2.2.4） | 本修复 | 降低 |
|---|---:|---:|---:|
| `realFluidState(Level, BlockPos)` | 50,000 | 5 | 10,000× |
| `realFluidState(ChunkAccess, BlockPos)` | 50,000 | 25 | 2,000× |
| `SablePhysicsHelper.getHandle` | 20,000 | 100 | 200× |
| `SablePhysicsHelper.getVelocity` | 20,000 | 100 | 200× |
| `wakeUp` / `applyLinearImpulse` | 10,000 / 10,000 | 10,000 / 10,000 | 保持不变 |

同一场景下船体 100 tick 后的位置与竖直速度几乎一致（起点沉降过程中约 `y=263.53`，`vy≈0.17`），说明浮力行为没有被破坏。

完整方法、环境和日志见 [docs/benchmark.md](docs/benchmark.md)。

### 3. 全量模组加载

在包含目标 Create Deep Seas 2.2.4 与 229 个模组的 `test_game_full` 环境中：

- `create_deep_sea_fix` 被识别并加载；
- 客户端成功进入世界；
- 没有出现本模组相关的 Mixin 应用错误或类加载错误。

日志摘录见 [docs/full-pack-load.txt](docs/full-pack-load.txt)。

### 4. 说明

本次基准的 100 个浮力筒稳定在约 4 格水深（浮力平衡位置）。在这个浅水场景中，MSPT 下降约 0.25 ms/tick；这符合预期——真正被消除的是随水深线性增长的重复扫描。按代码上界估算，100 个浮力筒处于 200 格水深时，原版约为 20,000 次 `realFluidState`/tick，修复后约为 10 次/tick（20 tick 共享水位）。
因此，水深越大、浮力筒越多，收益越明显。测试环境仍有客户端渲染、Sable 物理与其他模组的固定开销，MSPT 并不是本修复的唯一指标。

## 兼容性与上游

- 目标版本是 Create Deep Seas 2.2.4；不是 2.2.5+ 的通用补丁。
- 上游 [`MaxCreateMC/Create-Deep-Seas`](https://github.com/MaxCreateMC/Create-Deep-Seas) 的后续分支也出现了类似的集群缓存/共享优化思路。本模组是针对 2.2.4 的独立回移植与加强，不包含上游后续的浮力玩法改动。
- 本仓库不包含、也不重新分发 Create Deep Seas 本体或其素材；运行时必须由用户自行安装目标模组。
- 本仓库与 MaxCreateMC 没有隶属关系。

## 许可

MIT。见 [LICENSE](LICENSE)。
