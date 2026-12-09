# 密钥与口令（提示，不含任何密文）

> 这里**只放指路牌**。密码、令牌、keystore 一律不在本仓——因为 `licheng-data-center` 是公开仓，要保持 APK 直链可匿名下载。

## 一、真件在哪

| 位置 | 放什么 | 谁能开 |
|---|---|---|
| GitHub 私有仓 `zhaoliguo5601/licheng-keys` | 3 个 keystore `.enc`、`bailian.env.enc`、`bw.env.enc`、`small-secrets.tar.enc`（内含 `agent_token`、`bw.env`、`bailian.env`）+ README | 只有授权账号；仓本身私有，双重锁 |
| TOS `licheng-ledger-backup` → `keys/` | 同上，异地副本 | 需 AK/SK |
| 本机 `~/.lcdc/keys/`（600） | 明文权威副本（三个 keystore、`keystore-credentials.txt`、`signing.properties`） | 只本机 |
| Bitwarden | 解密口令（条目「立橙密钥仓 licheng-keys 解密口令」）+ 各站点账号 | 主密码在 `~/.lcdc/bw.env` |

## 二、怎么取

```bash
# 1) 口令从 Bitwarden 取（bw CLI 或手机 App）
bw unlock --passwordenv BW_PASSWORD   # 主密码在 ~/.lcdc/bw.env
bw get password "立橙密钥仓 licheng-keys 解密口令"

# 2) 从私有仓拉加密件后解
openssl enc -d -aes-256-cbc -pbkdf2 -iter 100000 \
  -in licheng-data-center.keystore.enc -out licheng-data-center.keystore -pass pass:<口令>
```

解出的明文只放 `~/.lcdc/keys/`（600）或工程构建目录，用完不留副本、不提交。

## 三、为什么要这样分

- 公开仓要留 APK 匿名直链（GitHub Releases + Pages + ECS 直链），所以它不能装密钥
- 私有仓 + AES-256 加密件 + Bitwarden 口令 = 三道锁，任一道破了也拿不到可用钥匙
- keystore 一旦丢，已装设备不能覆盖升级，只能卸载重装；所以本机、私有仓、TOS 三份都要在

## 四、规矩

- 换签名/换令牌：先更新 `licheng-keys` 与 TOS `keys/`，再改本表，旧件同批删
- 不改加密算法、不换口令，除非同步更新 Bitwarden 与三处副本
