# Changelog

## 1.0.0 — 2026-12-30

首次发布，针对 Create Deep Seas 2.2.4。

- 将浮力筒集群缓存从“每桶 5 tick BFS”改为“集群共享、100 tick 缓存”，并在 `setLevel` / `setRemoved` 时失效。
- 将逐桶逐 tick 的 200 格水位扫描改为集群级水位采样：有水面缓存 20 tick，无水面 5 tick 重试。
- 水位扫描先解析一次 chunk，避免每格调用 `Level.getChunk`。
- 每集群每 tick 只查询一次 Sable handle / velocity / 密封状态，供集群内所有浮力筒共享。
- `sable$physicsTick` 只取一次集群列表并按缓存的 master 聚合受力。
- 复用 `Vector3d` / `Quaterniond` 暂存对象，消除每个受力构造的新对象。
- 保持 2.2.4 的压力阈值、检查间隔、200 格上限、浮力公式和存档格式不变。
