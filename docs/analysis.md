# 浮力筒性能问题分析与修复说明

目标文件：`create_submarine-2.2.4.jar`  
反编译方式：Vineflower 1.12.0，随后用 `javap -c -p` 核对关键字节码。  
本文只引用分析与结论所需的最小代码片段；不包含 Create Deep Seas 的完整反编译源码。

## 1. 异常信息中的判断是否成立

| 原报告条目 | 核对结果 | 说明 |
|---|---|---|
| 每 20 tick 向上扫描最多 200 格 | 成立 | `PRESSURE_CHECK_INTERVAL = 20`，`MAX_WATER_SCAN = 200`；扫描循环内每格查询一次流体。 |
| 同一浮力桶同一 tick 可能调用两次 `countWaterAbove` | 成立 | 压力分支每 20 tick 一次；水位计算每个 tick 一次。若压力分支与水位计算落在同一 tick，最多两次。报告说“每 20 tick 两次”低估了水位计算的频率：水位计算是逐 tick 的。 |
| `getCluster()` 缓存只有 5 tick | 成立 | 字节码中缓存有效条件为 `tick - clusterCacheTick < 5`。 |
| 每个浮力桶独立做 BFS | 成立 | `cachedCluster` 是实例字段，BFS 结果只写回发起者，不共享给同集群的其他浮力桶。 |
| `sable$physicsTick` 中重复调用 `getCluster` | 成立 | 先 `getMaster()`（内部 `getCluster`），如果不是 master 则结束；如果是 master 又再次 `getCluster`。 |
| `realFluidState` 每次查询都走复杂逻辑 | 基本成立，表述需修正 | 2.2.4 的 `realFluidState(Level, BlockPos)` 不是 Map 查找，而是每格一次 `Level.getChunk(...)`，再取 section 的流体状态。开销仍与扫描格数线性相关。 |
| `applyForce` 每 tick 分配新 `Vector3d` / `Quaterniond` | 成立 | `javap` 可见 `new org/joml/Vector3d` 与 `new org/joml/Quaterniond`；并且 `getHandle`、`getVelocity` 在 `serverTick` 与 `applyForce` 中各查一次。 |

补充：原报告的表格把 `getCluster` 归到 `serverTick` 下。核对 2.2.4 源码后，`serverTick` 本身不调用 `getCluster`；调用发生在 `sable$physicsTick` 的 `getMaster()` 和随后的集群遍历。结论（5 tick 缓存、独立 BFS、重复查询）仍然成立。

## 2. 原版 2.2.4 的热路径

### 2.1 水位扫描

```java
private static int countWaterAbove(Level level, BlockPos pos) {
    int depth = 0;
    MutableBlockPos m = new MutableBlockPos();
    for (int y = pos.getY() + 1; y < pos.getY() + 1 + 200; y++) {
        m.set(pos.getX(), y, pos.getZ());
        if (!CompartmentTracker.realFluidState(level, m).is(FluidTags.WATER)) {
            break;
        }
        depth++;
    }
    return depth;
}
```

`serverTick` 的水位计算路径：

1. 读取 `parentPos` 处的流体；
2. 若 `parentPos` 是水，调用 `countWaterAbove(parentLevel, parentPos)`；
3. 否则检查 `parentPos.below()`，若其是水，调用 `countWaterAbove(parentLevel, belowPos)`。

因此只要浮力筒位于水下，**每个 server tick、每个浮力筒**都会扫描一次。原报告中的 200 格上限、逐格 `realFluidState` 调用都属实。

### 2.2 集群 BFS

```java
long tick = this.level.getGameTime();
if (this.cachedCluster != null && tick - this.clusterCacheTick < 5L) {
    return this.cachedCluster;
}
// BFS，从 this.worldPosition 出发，沿 6 个方向找相邻的 Floater
```

缓存只有 5 tick，而且结果只保存在发起 BFS 的实例上。一个 100 个浮力筒的集群里，每个成员每 5 tick 都会各自重新走一遍 100 个节点。

### 2.3 物理 tick

```java
public void sable$physicsTick(ServerSubLevel sub, RigidBodyHandle handle, double timeStep) {
    if (this.recordedForceVec != null) {
        if (this == this.getMaster()) {          // getMaster() -> getCluster()
            ...
            List<FloaterBlockEntity> cluster = this.getCluster(); // 第二次
            ...
        }
    }
}
```

### 2.4 受力与分配

```java
Vector3d forceVec = new Vector3d(0.0, finalForce, 0.0);
sub.logicalPose().orientation().conjugate(new Quaterniond()).transform(forceVec);
SablePhysicsHelper.applyLinearImpulse(handle, forceVec);
```

`applyForce` 开头还再次执行 `getHandle`、`getVelocity`；`serverTick` 已经查过一遍。

## 3. 修复实现

实现由 6 个 Java 类组成：

- `CreateDeepSeaFix`：模组入口；
- `DshFloaterAccess`、`DshFloaterState`：为每个 `FloaterBlockEntity` 提供一个惰性状态对象；
- `FloaterFixLogic`：缓存、扫描、共享 Sable 快照与受力聚合；
- `FloaterBlockEntityMixin`：替换 5 条热路径；
- `BlockEntityMixin`：在浮力筒加载/放置/移除时递增缓存 epoch。

### 3.1 集群级缓存

`FloaterFixLogic.getCluster`：

- 每个成员的状态里保存同一个 `List<FloaterBlockEntity>`、`master`、`probe`、缓存 tick 与 epoch；
- 缓存有效期从 5 tick 提高到 100 tick；
- 第一个成员完成 BFS 后，把结果写到所有成员；后续成员直接命中；
- `BlockEntity.setLevel` / `setRemoved` 只对 `FloaterBlockEntity` 递增全局 epoch，使旧拓扑立即失效，不需要遍历或额外监听器；
- BFS 使用 `ArrayDeque`，结果用 `List.copyOf` 固化。

`master` 仍是最小 `BlockPos`（与 2.2.4 的 `getMaster` 一致）；`probe` 取集群中局部 Y 最低的浮力筒，用于水位采样。

### 3.2 集群级水位

`FloaterFixLogic.getSurface` 在 master 上缓存一个水位：

- 优先使用 `probe` 的世界坐标；
- 采样逻辑与原版一致：先看该位置，再看其下方；
- 有水面时 20 tick 后重新采样，无水面时 5 tick 后重试；
- 同一个集群的所有浮力筒共享这个水位，不再各自扫描 200 格。

这对应原报告中“整个集群只扫描一次最高水位”的建议，是本次修复最主要的性能来源。

### 3.3 扫描时只取一次 chunk

```java
ChunkAccess chunk = level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
if (chunk == null) {
    return 0;
}
for (int y = pos.getY() + 1; y < pos.getY() + 201; y++) {
    cursor.set(x, y, z);
    if (!CompartmentTracker.realFluidState(chunk, cursor).is(FluidTags.WATER)) {
        break;
    }
    depth++;
}
```

与原版相同的 200 格/连续水体语义，但 chunk 只解析一次。由于正常路径已经由集群级水位替代，这段代码主要用于无水面时的压力回退。

### 3.4 压力判定

- 仍是每 20 tick；
- 阈值仍读 `HullStrengthConfig`，默认 50；
- 如果集群水位可用，直接按 `ceil(surfaceY) - 1 - worldY` 换算水柱深度；
- 如果集群水位不可用，退回到上面的 chunk-scope `countWaterAbove`。

这样既保留压力/爆炸判定，又避免每个浮力筒重复扫描。

### 3.5 Sable 快照共享

`FloaterFixLogic.refreshShared` 在 master 上每 tick 刷新一次：

```text
SableCompanion.getContaining(level, masterPos)
  -> SablePhysicsHelper.getHandle(sub)
  -> SablePhysicsHelper.getVelocity(handle)
  -> CompartmentTracker.hasAnySealed(sub.getUniqueId())
  -> SubLevelRegistry.getLevel(uuid) / SubLevel.getLevel()
```

同一集群的其他浮力筒读取这份快照。原版每个浮力筒每 tick 会查 handle/velocity 两次（`serverTick` 一次、`applyForce` 一次），这是调用量下降 200 倍的原因。

### 3.6 物理 tick 只取一次集群

`sable$physicsTick` 现在：

1. 只调用一次 `getCluster`；
2. 如果不是 master 就直接返回；
3. master 遍历共享集群列表汇总 `recordedForceVec`；
4. 清空成员待处理力。

另外去掉了“只有 master 自己也有 recordedForceVec 才汇总”的旧条件：即使 master 本身在水面以上、而集群中有成员在水下，它的受力也不会被丢掉。这是为了避免共享水位后出现“某些成员有力但 master 不汇总”的情况。

### 3.7 对象复用

`DshFloaterState` 中为每个浮力筒保存：

- `positionScratch`
- `surfaceScratch`
- `forceScratch`
- `orientationScratch`（`Quaterniond`）

`serverTick` 的世界坐标变换和受力构造不再每次 `new`。`DshFloaterState` 在第一次需要时创建，不参与存档。

## 4. 正确性边界与取舍

本次修复刻意保持以下内容不变：

- 浮力目标速度、误差、0.12 系数、`submergedRatio`、`errorY` 限制；
- `PRESSURE_THRESHOLD`、`PRESSURE_CHECK_INTERVAL`、`MAX_WATER_SCAN`；
- 浮力筒方块本身、渲染、配方、掉落、存档；
- 网络协议（本模组没有网络包）。

两处有意为之的共享：

1. **Sable 快照按集群共享**：同一 tick 内，members 使用同一份速度/密封状态。原版每个成员在 tick 中看到的是自己查询时刻的值；位移极限情况下可能与本修复有微小差异。
2. **水位按集群共享**：一个集群只使用一个采样点（最低浮力筒）的水位。原版每个成员按自己的列单独计算。对刚性连接的浮力筒集群，这是原报告建议的集群级优化；在跨不同水池/瀑布边缘的极端结构中，可能出现与原版不同的局部水位判定。

如果以后需要“逐成员水位”的严格语义，可以把 `probe` 采样扩展为每个成员或每个 XZ 列采样，代价是恢复一部分扫描量。当前版本优先解决报告中提到的浮力筒集群性能问题。

## 5. 结论

- 原报告中与浮力筒相关的 5 个问题在 2.2.4 中均能找到对应代码；
- 主要热路径是逐 tick、逐浮力筒的 200 格流体扫描，以及逐成员的 5 tick BFS；
- 修复后，这两个路径分别变为“每集群每 20 tick 一次水位采样”和“每集群每 100 tick 一次 BFS，成员共享”；
- 运行时计数证实 `realFluidState` 调用量下降 3 个数量级，Sable handle/velocity 查询下降 2 个数量级；
- 100 tick 后的船体位置/速度与基线接近，说明浮力行为未被破坏。
