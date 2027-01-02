# Lattice QA 测试目录

> 运维/测试视角的排查脚本与极端数据。测试分两层喵：
> 1. **JVM 压力测试**：`app/src/test/java/com/yiyan/lattice/qa/`，跑 `gradlew :app:testDebugUnitTest --tests "com.yiyan.lattice.qa.*"`
> 2. **极端星图数据**：`python qa/fuzz/gen_extreme_maps.py` 生成到 `qa/fuzz/out/`，可在手机上「导入星图 JSON」真机导入验证

## 目录结构

```
qa/
  README.md              本文件：风险清单 + 使用方法
  fuzz/
    gen_extreme_maps.py  极端星图 JSON 生成器（Python，无第三方依赖）
    out/                 生成的极端星图（gitignore 可选）
app/src/test/java/com/yiyan/lattice/qa/
  QaPrereqGraphStressTest.kt        前置图压力：万节点链/扇/环炸弹/随机 DAG
  QaCustomMapFuzzTest.kt            自定义星图解析 fuzz：畸形 JSON/超大字符串/重复 id
  QaMiniHttpServerRobustnessTest.kt 同步 HTTP 服务端健壮性：垃圾包/头洪水/chunked/巨包
  QaSyncMergeStressTest.kt          同步合并压力：5 万单元格 + 1 万冲突
  QaBlobPathSafetyTest.kt           配图文件名路径穿越防护回归测试
```

## 发现的风险清单（v1.9.0 排查结论）

> **修复状态（2027-01-02）**：H1 / H2 / H3 / M1 / M2 / M3 / M4 已全部修复并有回归测试钉死；L1-L4 仍为已声明的取舍/低风险项。
> 修复方式速记：
> - **H1**：先验 Content-Length（>32MB 直接 413），body 分块读取不预分配（`MiniHttpServer.readBody`）
> - **H2**：`PairRateLimiter` 10 分钟窗口 5 次失败即 429 快速拒绝（`SyncServer.pair`）
> - **H3**：单线程 → 3 线程池，soTimeout 15s → 10s（慢客户端只占一个 worker）
> - **M1**：同步 images 进 NodeRecord 前过 `isSafeBlobName`；`ProgressStore.deleteImage/imageFile` 加 `isSafeImageName` 双层防御
> - **M2**：`persist()` 序列化+写盘挪后台单线程执行器
> - **M3**：备份 ops 滚动窗口（最近 200 条）+ `totalOps` 累计
> - **M4**：解析失败原文隔离（prefs `corruptData` + `filesDir/recovery/`），不再静默清空

### 高
- **H1 · MiniHttpServer 按 Content-Length 盲分配内存**（`SyncHttp.kt`）：请求头声明多大就 `ByteArray(len)` 分配多大（上限 64MB），且先分配后读 body。局域网里任何一台设备（无需配对）发 `Content-Length: 67108864` 的空包即可让单线程服务器阻塞在 read 上（soTimeout 15s）+ 内存暴涨，反复发送可 OOM、同步服务瘫痪。
- **H2 · /pair 配对码无失败次数限制**（`SyncServer.kt`）：6 位配对码纯字符串比较，TTL 窗口内可被局域网暴力穷举（10^6 组合，局域网每秒数百请求几分钟内试完），拿到 token 就能读走全部学习数据。建议：失败 N 次作废配对码 / 加退避延迟。
- **H3 · 单线程服务器 = 慢速客户端 DoS**：一个故意不发完 body 的连接会占住唯一处理线程直到 15s 超时，期间配对、同步全部无响应（与 H1 叠加）。

### 中
- **M1 · 配图文件名信任链不完整**：`SyncRepo.writeBlob/readBlob` 有 `isSafeBlobName` 挡 `..` 和分隔符（好），但 `SyncRepo.applyProgress` 把同步来的 `images` 数组**不过滤**写进 `NodeRecord.imageFiles`，`ProgressStore.deleteImage(name)` 直接 `File(imagesDir(), name)`——恶意配对端可发 `images: ["..x"]` 类名字触发任意路径文件删除（受限于 filesDir 相对路径，但仍是越界删除）。
- **M2 · 进度数据整体存 SharedPreferences 单键**（`ProgressStore`/`TaskStore`）：所有点亮记录 + 笔记 + 配图清单序列化成一个 JSON 字符串，每次写操作全量重写。几千节点 + 长笔记后：启动加载变慢、每次点亮全量写盘、SharedPreferences XML 转义膨胀，有 ANR 与文件过大风险。
- **M3 · 备份索引 ops 无限增长**（`BackupStore.index.json`）：每次操作追加一条 op，永不裁剪，长期使用后 index.json 无限膨胀，每次操作还要全量重写 data.json + index.json 两个文件。
- **M4 · parseState 失败静默清空进度**（`ProgressStore.load`）：JSON 解析失败直接 return，界面当空数据用——若 prefs 数据损坏（写坏/版本错乱），用户学习记录看起来全丢，无「数据损坏」提示与自救入口。

### 低
- **L1 · ancestors()/timeCost() 每节点重复 DFS**：星图页懒算单节点没问题，但万节点长链 + 全量调用时 O(n²)；816 节点规模实测无感。
- **L2 · 请求头数量无上限**：单连接可塞无限条头行（每条 ≤8KB），HashMap 无界增长；15s soTimeout 兜底。
- **L3 · writeBlob 无总量配额**：已配对的从机可无限上传配图塞满手机存储。
- **L4 · 局域网明文 HTTP**：token 与笔记明文传输，同 Wi-Fi 可嗅探（README 已声明为设计取舍）。

## 用法

```bash
# JVM 压力测试（Windows 本机）
cd C:/Users/tianming/Desktop/test/SSS/lattice
./gradlew :app:testDebugUnitTest --tests "com.yiyan.lattice.qa.*"

# 生成极端星图 JSON（手机导入用）
python qa/fuzz/gen_extreme_maps.py
# 产物在 qa/fuzz/out/*.json，按 README 顶部说明真机导入
```

## 2027-01-02 首轮实测结果（22 个用例全绿，总耗时 < 2s）

| 测试 | 结果 | 关键数据 |
| --- | --- | --- |
| QaPrereqGraphStressTest | 全过 | 1 万节点链 fromMap ~127ms；千节点环自动断开 7ms；3 万边随机 DAG 构建 ~106ms；100 次深链 ancestors 无栈溢出 |
| QaCustomMapFuzzTest | 全过 | 万节点 JSON 解析 ~59ms；1MB 字符串 10ms；17 种畸形输入全部受控拒绝（IllegalArgumentException，调用方 runCatching 兜住）；类型错乱输入能兜底解析出节点 |
| QaMiniHttpServerRobustnessTest | 全过 | 垃圾包/chunked/头洪水(5000条)/巨 Content-Length 声明全部存活；300 连发全 200 |
| QaSyncMergeStressTest | 全过 | 5 万单元格 + 1 万冲突 merge ~739ms、diff 同量级；1 万「合并配图」159ms；时间戳平局裁决与方向无关 |
| QaBlobPathSafetyTest | 全过 | `..` / 分隔符 / NUL / 181 字符全被拒；中文+空格文件名与 ns 白名单行为正确 |

**测试中确认的既有设计（非 bug）**：
- 解析器对空文件 / 非法 JSON / 缺 nodes / 无可用节点抛 `IllegalArgumentException`，调用方 `runCatching` 接住 → 属受控拒绝。
- 导入警告会 `distinct()` 去重后截断 20 条 + 一句「…还有 N 条提示」汇总。
- H1 实测补充：`Content-Length: 67108864` 空包在测试里靠客户端 EOF 兜底完成响应；真实手机上对方不关连接就会占住单线程到 15s 超时（对应 H1/H3）。
