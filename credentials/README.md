# 密钥与凭证（加密件目录）

> 与《立橙数据中心-技术手册与台账》同一总览：手册第十六节讲"哪个钥匙干什么"，本目录放加密件本身。

> **本目录不含任何明文。** 所有 `.enc` 均为 AES-256-CBC（PBKDF2，10 万轮）加密；解密口令只存 Bitwarden 条目「立橙 credentials 加密口令（数据中心仓）」，本仓与文档里都不出现。


## 一、里面有什么

| 文件 | 是什么 | 用途 / 关键信息 |
|---|---|---|
| `name.enc` | 数据中心 APK 签名 | 覆盖升级数据中心必须用它；SHA-256 5f767073…de45（RSA2048 至 2054） |
| `name.enc` | 执行端（守护）APK 签名 | 覆盖升级执行端必须用它 |
| `name.enc` | 立橙守护打包用签名 | 打包立橙守护用；与执行端同钥或按构建脚本选择 |
| `name.enc` | agentd 鉴权令牌 | 发命令时 `-H "X-Token: …"`；丢失即所有命令 401 |
| `name.enc` | 阿里百炼凭据 | 模型通道之一，18 模型均衡调度用 |
| `name.enc` | Bitwarden 主口令容器 | 本机 `bw` CLI 解锁用；含主密码，最敏感 |

## 二、怎么解

```bash
# 口令从 Bitwarden 取（条目名见上），不写进任何文件
openssl enc -d -aes-256-cbc -pbkdf2 -iter 100000 -in licheng-data-center.keystore.enc \
  -out licheng-data-center.keystore -pass pass:<口令>
```

解出来的明文**只准放** `~/.lcdc/keys/`（600）或工程构建目录，用完不留副本、不提交。


## 三、明文权威副本在哪

| 类型 | 权威位置 | 备注 |
|---|---|---|
| 三个 keystore | `~/.lcdc/keys/`（600） | 另在工程目录各留一份供打包：`licheng-datacenter/secure/`、`lcdc-agent/`、`lcdc-guard/` |
| `agent_token` | `~/.lcdc/agent_token`（600） | 设备与 ECS 共用 |
| `bailian.env` | `~/.lcdc/bailian.env`（600） | 另有仓库密文 `secrets/bailian.env.enc` |
| `bw.env` | `~/.lcdc/bw.env`（600） | 存 Bitwarden 主密码，唯一副本 |

## 四、校验（防搬错/传坏）

| 文件 | 明文 SHA-256 |
|---|---|
| `name` | `sha256` |
| `name` | `sha256` |
| `name` | `sha256` |
| `name` | `sha256` |
| `name` | `sha256` |
| `name` | `sha256` |

## 五、规矩

- 本目录**只增不减版本**：换签名或换令牌时，加新 `.enc` 并更新本表，旧件在同一提交里删掉
- 加密口令只存 Bitwarden，一个条目；口令丢了，加密件就是废纸——所以 Bitwarden 那条**不要删**
- keystore 一旦丢失或更换，已装设备就无法覆盖升级，只能卸载重装（数据丢失）
- 公开仓只放加密件；若要连加密件也不在公开仓，就把 `licheng-data-center` 转私有（代价：GitHub Releases 匿名直链失效，APK 只能走 Pages/ECS 直链）
