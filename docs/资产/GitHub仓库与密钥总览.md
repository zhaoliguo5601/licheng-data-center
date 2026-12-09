# 立橙 · GitHub 仓库与密钥/APK 资产总览

> 目的：一眼看清"东西都在哪、哪个是现行的、哪个是废的"。
> 数据核对：2026-12-06（仓库大小/最近推送取自 GitHub API）｜**已过期，仓库数与版本以总账第二节为准**

## 一、十个仓库

| 仓库 | 可见性 | 语言 | 大小 | 最近推送 | 装什么 | 状态 |
|---|---|---|---|---|---|---|
| `lcdc-endpoint` | 私有 | Java | 18.5MB | 12-06 00:38 | 端到端源码 + APK + keystore + 19 章手册 | **现行主仓** |
| `lcdc-redmi-console` | 私有 | Python | 8.8MB | 12-06 00:46 | 红米台账 + 冷启动索引 + 23 张基线图 | **现行**（索引 v2 已同步） |
| `licheng-data-center` | **公开** | HTML | 14.4MB | 12-04 23:19 | 大屏页面 + 安卓壳 + 发版脚本 + 模型网关 | **现行**（README 版本落后） |
| `licheng-ops` | 私有 | Python | 203KB | 12-06 00:39 | 运维脚本、部署文档、上下文档案、灾备步骤 | **现行** |
| `lcdc-tablet-console` | 私有 | Python | 182KB | 12-03 15:59 | 平板台账 + 指南 + 链路对比 | 现行（12-06 本地已勘误，待推） |
| `lcdc-secrets` | 私有 | Shell | 6.1MB | 11-30 14:09 | 方舟/阿里云凭证密文 vault + APK 加密归档 + ops 备份 | 现行（低频） |
| `licheng-secrets` | 私有 | Shell | 8KB | 11-28 07:47 | 早期密钥库（AES 留档） | **与 `lcdc-secrets` 重复** |
| `lcdc-map-keys` | 私有 | Shell | 3KB | 11-29 06:41 | 高德/百度/腾讯地图 Key 密文 | 可并入 secrets |
| `licheng-templates-archive` | 私有 | HTML | 482KB | 11-22 17:55 | 3D 场景模板全集快照（作战室/蜘蛛/工厂/星云…） | 归档，只读 |
| `agent-display` | 公开 | HTML | 1.6MB | 11-22 05:04 | 第三方 fork（PolyForm 非商业） | 归档，与主体无关 |

**可合并项**：`licheng-secrets` + `lcdc-map-keys` → 并入 `lcdc-secrets`，从 3 个密钥仓收敛成 1 个。合并前需把两仓的密文解出来再打包，不建议在没确认钥匙的情况下动。

## 二、密钥地图（只写位置，不写值）

| 密钥 | 存在哪 | 备注 |
|---|---|---|
| 火山方舟 / 方舟网关 | `lcdc-secrets` → `vault.tar.gz.enc`（`lock.sh`/`unlock.sh`） | 只存密文，钥匙不入库 |
| 阿里百炼 | `licheng-data-center/secrets/bailian.env.enc` + 主机 `~/.lcdc/bailian.env`(600) | 545 B 密文 |
| 地图 Key（高德/百度/腾讯） | `lcdc-map-keys` 仓 | AES 密文 |
| 火山 TOS AK/SK | Bitwarden「TOS 火山引擎对象存储」+ 主机 `.build/tos-backup/.env`(600) | 桶 `licheng-ledger-backup` |
| GitHub | 会话内 MCP OAuth（已授权，免账号密码）；**shell 侧无 PAT** | 脚本推不动，只能会话内推 |
| 全站口令 | Bitwarden（主机 `bw` 为主，红米/平板 App 备用） | 主密码 `~/.lcdc/bw.env`(600) |
| 设备令牌 | 主机 `~/.lcdc/agent_token`(600) | agentd 鉴权 |
| 数据中心签名 | `android-app/secure/licheng-data-center.keystore`（本地，不入库） | SHA-256 `5f767073…0de45` |
| 端到端签名 | `lcdc.keystore`（在 `lcdc-endpoint` 仓） | **丢了无法覆盖升级** |

## 三、APK 地图

| 产品 | 现行版本 | 分发处 | 备份/历史 |
|---|---|---|---|
| 数据中心 | **2.1.55 (94)**，5.83MB，md5 `4ee4bc93…b736` | Pages `/apk/licheng-datacenter.apk` + GitHub Releases `v2.1.55` + 快照域 | TOS `datacenter/` 6 个 33MB（2.1.42/2.1.43 归档、2.1.54、2.1.55、latest、bin）；本地 20 余个旧包（v1.0~v2.1.23） |
| 端到端 | **2.6.74 (87)**，23.31MB | TOS `app/` 预签名 URL（7 天有效），经 `last_url.txt` 下发 | TOS `app/` 6 个 51.6MB；本地 `lcdc-agent/lcdc-agent.apk` 23.9MB |
| 加密归档 | — | `lcdc-secrets/apk/apk-2.1.42-20261130-2208.tar.gz.enc`（5MB） | 当时数据中心快照 |

### 关于"方舟 APK / 百炼 APK"

**没有这两个独立安装包。** 实际是同一个数据中心 APP，背后两条模型通道：
- 火山方舟：凭证在 `lcdc-secrets`
- 阿里百炼：`secrets/bailian.env.enc`

后端做 18 模型额度均衡调度，APP 端不区分"方舟版/百炼版"。如果你记忆里确实装过两个不同包，那多半是**同一 App 的两个构建时间点**（例如 2.1.42 与 2.1.55），不是两套产品。要确认，我可以拉设备的 `app.version` 比一次。

另有一个 `lcdc-gateway.apk`（38KB）——那是带无障碍服务的**辅助小壳**，不是产品包。

## 四、仓库之间怎么配合

```
lcdc-endpoint（端到端源码+手册）
      │  同机双包互拉
      ▼
licheng-data-center（大屏+壳+模型网关）── secrets/bailian.env.enc
      │  发版脚本 tools/release-app.sh
      ▼
GitHub Releases + Pages + TOS datacenter/
      │
lcdc-secrets（方舟/云凭证密文、APK 加密归档、ops 备份）
licheng-ops（脚本、部署文档、上下文档案、灾备恢复四步）
lcdc-redmi-console / lcdc-tablet-console（两份设备台账 + 冷启动索引）
```

## 五、仓库层面待办

1. `licheng-data-center/README.md` 的 `## 当前版本` 还是 v1.9.8(18)，应改 2.1.55(94)
2. 公开仓里的 `secrets/` 目录建议迁到 `lcdc-secrets`（现在只放 `.enc`，但仍不该出现在公开仓）
3. `licheng-secrets` 与 `lcdc-map-keys` 两个小仓可合并进 `lcdc-secrets`
4. `lcdc-tablet-console` 落后本地一版（12-06 的口径勘误还没推）
5. 红米台账 205KB 的本地勘误也还没推 GitHub（无 PAT，MCP 传大文件不现实）
