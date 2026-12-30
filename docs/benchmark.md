# 浮力筒性能基准

## 环境

| 项目 | 值 |
|---|---|
| Minecraft | 1.21.1 |
| NeoForge | 21.1.249 |
| Java | 21.0.7 |
| Create Deep Seas | `create_submarine-2.2.4.jar` |
| Sable | `sable-neoforge-1.21.1-2.0.5.jar` |
| Create | `create-1.21.1-6.0.10.jar` |
| Create Aeronautics | `create-aeronautics-bundled-1.21.1-1.3.2.jar` |
| 测试实例 | `工作过程文件/test_game`（精简实例，不是 229 模组的全量包） |

两次运行使用同一份世界快照。基准测试模组（`floater-bench-test-1.0.0.jar`，源码在 `benchmark/`）不在交付 jar 中；它只负责：

1. 用命令建造测试水箱和浮力筒筏；
2. 用 `SubLevelAssemblyHelper` 把筏组装成 Sable 子世界；
3. 通过测试用 Mixin 统计热路径调用次数；
4. 运行 100 个 server tick 后输出结果。

计数 Mixin 只做计数器递增，不改变原版逻辑。

## 场景

- 一个 16×16 内部尺寸、水位约 19 格的水箱；
- 一个 10×10×5 的石头船体，上面一层 10×10 的 `create_submarine:floater`；
- 共 600 个方块，其中 **100 个浮力筒**，总质量约 1010；
- 组装成 Sable 子世界后，船体在浮力平衡位置附近，浮力筒上方约 4 格水体；
- 组装后等待 20 tick，再正式统计 100 tick。

使用 10×10×5 石头船体，是为了让 100 个浮力筒稳定在“接触水面”的状态，而不是让筏直接飞出水箱。

## 结果

无修复（原版 2.2.4）：

```text
RESULT ticks=100 fluidLevel=50000 fluidChunk=50000 handle=20000 velObj=20000 velSub=0 wake=10000 impulse=10000 avgTickMs=5.9981
```

本修复（1.0.0）：

```text
RESULT ticks=100 fluidLevel=5 fluidChunk=25 handle=100 velObj=100 velSub=0 wake=10000 impulse=10000 avgTickMs=5.7528
```

计数含义：

- `fluidLevel`：`CompartmentTracker.realFluidState(Level, BlockPos)` 调用次数；
- `fluidChunk`：`CompartmentTracker.realFluidState(ChunkAccess, BlockPos)` 调用次数。`Level` 重载内部也会调用一次 `ChunkAccess` 重载；
- `handle`：`SablePhysicsHelper.getHandle`；
- `velObj`：`SablePhysicsHelper.getVelocity(Object)`；
- `wake` / `impulse`：`SablePhysicsHelper.wakeUp` / `applyLinearImpulse`。

换算：

| 指标 | 原版 | 修复 | 降低 |
|---|---:|---:|---:|
| `realFluidState(Level, BlockPos)` | 50,000 | 5 | 10,000× |
| `realFluidState(ChunkAccess, BlockPos)` | 50,000 | 25 | 2,000× |
| `getHandle` | 20,000 | 100 | 200× |
| `getVelocity(Object)` | 20,000 | 100 | 200× |
| `wakeUp` | 10,000 | 10,000 | 不变 |
| `applyLinearImpulse` | 10,000 | 10,000 | 不变 |

`wakeUp` / `applyLinearImpulse` 仍然按每个浮力筒每个 tick 调用，因为每个浮力筒仍会贡献自己的力；本次修复没有改变“每桶一份力”的语义，只改变了查询、扫描与缓存方式。

## 为什么修复后的数字是这个样子

在这个场景中，每个浮力筒上方约有 4 格水：

- 原版：100 个浮力筒 × (4 格水位扫描 + 1 次当前位置流体查询) × 100 tick = 50,000 次 `Level` 重载，内部再触发 50,000 次 `ChunkAccess` 重载。
- 修复后：整个集群每 20 tick 采样一次水位，100 tick 共 5 次；每次约 1 次 `Level` 重载 + 4 格 `ChunkAccess` 扫描，得到 `Level=5`、`Chunk=25`。
- 原版每个浮力筒每 tick 会查 handle/velocity 两次（`serverTick` 与 `applyForce` 各一次），共 20,000 次；修复后整个集群每 tick 一次，100 tick 共 100 次。

## 行为对照

100 tick 后的船体状态（同一场景）：

| 运行 | 世界坐标 Y | 竖直速度 |
|---|---:|---:|
| 原版 2.2.4 | 263.5329 | 0.16877 |
| 本修复 | 263.5373 | 0.17238 |

差异约 0.0044 格 / 0.0036 格/tick，处于缓存采样时序与物理积分的正常范围内。浮力筒筏没有沉没/飞出测试区域。

## MSPT 说明

本次精简实例中 `avgTickMs` 从约 `5.998` 降到 `5.753`，差约 `0.25 ms/tick`。这个场景只有 4 格水深，因此不能代表深水/大型浮力筒阵列的全部收益。按代码上界估算，在 100 个浮力筒、200 格水柱的情况下：

- 原版：约 100 × (200 + 1) = 20,100 次 `realFluidState`/tick；
- 修复：每 20 tick 一次采样，约 201 / 20 ≈ 10 次/tick（集群共享后与浮力筒数量无关）。

因此水深越大、浮力筒数量越多，本修复的相对收益越大。MSPT 还包含客户端渲染、Sable 物理与其他模组的固定成本，不能只看单次基准的毫秒差。

## 复现

基准测试模组源码位于仓库的 `benchmark/`：

- `benchmark/src/main/java/com/hyeep/floaterbench/`：测试逻辑与计数 Mixin；
- `benchmark/src/main/resources/`：测试模组的 mods.toml、mixin 配置。

它不是一个可发布的修复模组。复现时需要：

1. 准备 1.21.1 / NeoForge 21.1.249 测试实例；
2. 安装 Create Deep Seas 2.2.4、Sable、Create、Create Aeronautics；
3. 编译并放入 `benchmark/` 对应的测试模组；
4. 用 `-Dfloaterbench=true` 启动；
5. 分别在不带/带 `create-deep-sea-fix.jar` 的情况下运行，读取日志中的 `[floater-bench] RESULT`。

原始基准日志摘录见：

- [benchmark-baseline.log](benchmark-baseline.log)
- [benchmark-fixed.log](benchmark-fixed.log)
