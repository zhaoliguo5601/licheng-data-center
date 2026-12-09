# 密钥与口令（指路牌，本仓零密值）

> 这里**只放指路牌**。密码、令牌、keystore 一律不在本仓——因为 `licheng-data-center` 是公开仓，要保持 APK 直链可匿名下载。

## 一、真件在哪

| 位置 | 放什么 | 谁能开 |
|---|---|---|
| GitHub 私有仓 `zhaoliguo5601/licheng-keys` | **明文**：3 个 keystore、`agent/`（`agent_token`、`bw.env`、`bailian.env`）、`envs/` 6 个（阿里云/火山/百炼/GitHub PAT/CF/服务器）、`keys/` 两把历史 key、`vault/`（asr 私钥与 token 等）、`mapkeys/` | 只有授权账号（仓本身私有） |
| TOS `licheng-ledger-backup` → `keys/` | 同上 29 件明文镜像 | 需 AK/SK（桶私有） |
| 本机 `~/.lcdc/keys/`（600） | 明文权威副本：三个 keystore、`keystore-credentials.txt`、`signing.properties` | 只本机 |
| Bitwarden | **只存打开仓库的钥匙**：GitHub 账号、TOS AK/SK、各平台控制台登录口令 | 主密码在 `~/.lcdc/bw.env` |

## 二、怎么取

```bash
# 直接用，不解密
git clone https://github.com/zhaoliguo5601/licheng-keys.git && cd licheng-keys
cat keystore/licheng-data-center.keystore      # 打包签名用
cat envs/aliyun.env                            # 云凭据
cat mapkeys/mapkeys.json                       # 打包注入地图 Key
```

拷贝出来的件只放 `~/.lcdc/keys/`（600）或工程构建目录，用完不留副本、不提交。

## 三、为什么这样分

- 公开仓要留 APK 匿名直链（GitHub Releases + Pages + ECS 直链），所以它不能装密钥
- **12-09 原则**：密钥仓私有即上锁，仓内不做二次加密（原来的 AES + 解密口令取消），Bitwarden 只留打开仓库的钥匙
- 代价：私有仓对 GitHub 平台可见；误转公开、误 fork、误加人等于一次性全泄，所以**转公开前必须先清空本仓**
- keystore 一旦丢，已装设备不能覆盖升级，只能卸载重装；所以本机、私有仓、TOS 三份都要在

## 四、规矩

- 换签名/换令牌：一次提交里改 `licheng-keys` 件 + 更新其 README 清单，再同步 TOS `keys/`，旧值不留
- 本仓永远不放密值，指路牌也只能写"在哪"，不能写值
