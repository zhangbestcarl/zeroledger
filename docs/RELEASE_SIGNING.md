# 发布签名流程

## 为什么必须做

之前 CI 在缺 keystore 时**回退到 Android 标准 debug 签名**。标准 debug keystore 的口令是公开的
（`android` / `androiddebugkey`），任何人可以用同一张证书签一个同包名 APK，Android 会认为
「同一个应用」而允许覆盖安装，从而**继承原应用的数据目录**。对侧载分发的包，这是真实的降级风险。

现在 `app/build.gradle` 的规则改为：

- `release` 变体只有在签名材料齐备时才配置 `signingConfig`；
- 缺任何一项时，`verifyReleaseSigning` 在 `preReleaseBuild` 阶段**直接中断构建**并列出缺项，
  不再静默产出 debug 签名的"release"包；
- debug 变体不受影响，日常验证仍可 `./gradlew assemblePlayDebug`。

## 一次性准备

### 1. 生成密钥（本机没有 JDK 也能做）

```bash
python scripts/make_keystore.py
```

产出在 `keys/`（已在 `.gitignore` 中，不会被提交）：

| 文件 | 用途 |
|---|---|
| `zeroledger-release.p12` | 签名密钥本体，PKCS12 格式，RSA 4096，有效期 25 年 |
| `keystore.base64.txt` | 单行 base64，直接粘进 GitHub Secret |
| `credentials.txt` | 口令与证书指纹 |

> 仓库里已经预生成了一份（证书 SHA-256 见 `keys/credentials.txt`）。
> 若你想自己掌握口令，删除 `keys/` 后重新执行上面的命令并指定 `--password`。
> 校验已有密钥：`python scripts/make_keystore.py --verify --password <口令>`

### 2. 写入 GitHub Secrets

仓库 → Settings → Secrets and variables → Actions → New repository secret，名字必须完全一致：

| Secret 名 | 值 |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | `keys/keystore.base64.txt` 的全部内容 |
| `ANDROID_KEYSTORE_PASSWORD` | `credentials.txt` 里的口令 |
| `ANDROID_KEY_ALIAS` | `zeroledger` |
| `ANDROID_KEY_PASSWORD` | 同 `ANDROID_KEYSTORE_PASSWORD`（PKCS12 中密钥与库同口令） |
| `ANDROID_KEYSTORE_TYPE` | `PKCS12` |

写完把 `keys/credentials.txt` 存进密码管理器并删除本地副本。

### 3. 在 workflow 里接上

当前 `.github/workflows/build.yml` 只构建 debug 包。把
`docs/workflow-signing-snippet.yml` 里的步骤插到 "Build cn debug APK" 之后，
并给 release 步骤配上同名 env。改完之后：

- 有 secret → 额外产出 `play/release/*.apk`、`cn/release/*.apk`，且会校验签名 DN；
- 无 secret → 只产出 debug 包，行为与现在一致。

## 本地构建

```bash
export ANDROID_KEYSTORE_FILE="$PWD/keys/zeroledger-release.p12"
export ANDROID_KEYSTORE_PASSWORD='<口令>'
export ANDROID_KEY_ALIAS=zeroledger
export ANDROID_KEY_PASSWORD="$ANDROID_KEYSTORE_PASSWORD"
export ANDROID_KEYSTORE_TYPE=PKCS12

./gradlew assemblePlayRelease
```

缺任何变量会直接看到：

```
release 构建需要正式签名材料，缺失以下项：
  ANDROID_KEYSTORE_FILE（本地路径）或 ANDROID_KEYSTORE_BASE64（CI secret）
  ...
```

## 验证签名身份

```bash
apksigner verify --print-certs app/build/outputs/apk/play/release/*.apk
```

输出中的 `Signer #1 certificate DN` 应为 `C=CN, O=ZeroLedger, CN=ZeroLedger Release`，
SHA-256 指纹与 `keys/credentials.txt` 一致。

## 密钥管理红线

- **丢失即无法更新**：应用商店要求同一应用的后续版本使用同一签名证书，新版 Play 的
  App Signing 可以托管，但侧载渠道没有兜底。至少保留两份离线备份。
- **不换签名发新版**：换签名意味着老用户无法覆盖安装，只能卸载重装、数据全丢。
- **不把 keystore 写进仓库、网盘、聊天记录**。`.gitignore` 已拦截 `keys/ *.p12 *.jks *.keystore`。
- 若密钥确实泄露：立即在商店更换（Play 走 App Signing 的 key upgrade 流程），
  并对侧载用户发布公告，说明需要卸载重装。
