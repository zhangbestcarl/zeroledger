# 把 ZeroLedger 推到 GitHub 并下载 APK

## ✅ 当前状态（已代为完成）

- Git 已装好：MinGit 2.56.1，位置 `C:\Users\HUAWEI\AppData\Local\Programs\MinGit\cmd\git.exe`，已写入用户 PATH（**必须新开一个 PowerShell 窗口才生效**）。
- 本地仓库已初始化：51 个文件已提交（commit `5315753`），远程已关联 `https://github.com/zhangbestcarl/zeroledger.git`。
- 远端已确认是**空仓库**、默认分支 `main`，与本地一致，不会冲突。

### 你现在只需要做两件事

**1. 生成 PAT**（如已有可跳过）：打开 https://github.com/settings/tokens → Generate new token (classic) → Note 填 `zeroledger-push` → 勾选 `repo` → Generate token → **立刻复制**那串 `ghp_...`。

**2. 新开一个 PowerShell 窗口，执行：**

```powershell
cd "C:\Users\HUAWEI\WorkBuddy\2026-12-07-10-06-52\ZeroLedger"
git push -u origin main
```

弹窗时 Username 填 `zhangbestcarl`，Password **粘贴 PAT**（不是账号密码）。

推送成功后，直接从下面的 **第 6 步** 开始（Actions 与下载 APK）。第 0～5 步是留档，正常情况下不用再执行。

---

## 第 0 步：确认本机有 Git（已完成，留档）

```powershell
git --version
```

能显示版本号就跳过本步。没有的话，下载并安装：https://git-scm.com/download/win（一路默认即可）。

---

## 第 1 步：在 GitHub 网页创建空仓库

1. 打开 https://github.com/new
2. Repository name 填 `zeroledger`（或你喜欢的名字）
3. **不要**勾选 "Add a README file"、`.gitignore`、`license` —— 必须是空仓库，否则后面会冲突
4. 点 **Create repository**
5. 创建后页面会显示一段 "…or push an existing repository from the command line"，先不用管，下一步会用

---

## 第 2 步：准备 GitHub 凭据（HTTPS 方式）

GitHub 从 2021 年起**不支持用账号密码推送**，必须用 Personal Access Token（PAT）：

1. 打开 https://github.com/settings/tokens
2. 点 **Generate new token** → **Generate new token (classic)**
3. Note 填 `zeroledger-push`
4. Expiration 选 `90 days`（或 No expiration，看你习惯）
5. 勾选权限：**repo**（整个一组勾上即可）
6. 拉到最底部点 **Generate token**
7. **立刻复制那串 token**（形如 `ghp_xxxxxxxx...`），页面刷新后不再显示

> 如果你本机已配好 SSH key，可以跳过 PAT，第 4 步改用 SSH 地址。

---

## 第 3 步：本地初始化 Git 仓库

在 PowerShell 中逐条执行（**一条一条复制**，路径中的用户名按你的实际路径）：

```powershell
cd "C:\Users\HUAWEI\WorkBuddy\2026-12-07-10-06-52\ZeroLedger"

git init

git branch -M main

git add .
```

检查即将提交的内容有没有敏感文件：

```powershell
git status
```

确认列表里**没有** `local.properties`、`.env`、`*.jks`、`*.keystore` 之类文件。当前 `.gitignore` 已排除 `.gradle/`、`build/`、`local.properties`，正常情况下是干净的。

然后提交：

```powershell
git config user.name "你的GitHub用户名"
git config user.email "你的GitHub邮箱"

git commit -m "Initial ZeroLedger Android project"
```

---

## 第 4 步：关联远程仓库并推送

把下面地址里的 `你的用户名` 换成你自己的 GitHub 用户名：

```powershell
git remote add origin https://github.com/你的用户名/zeroledger.git

git remote -v
```

`git remote -v` 应该显示两行刚加的地址。确认无误后推送：

```powershell
git push -u origin main
```

此时会弹窗要求登录：
- Username：填你的 GitHub 用户名
- Password：**粘贴第 2 步复制的 PAT**（不是 GitHub 账号密码）

如果用 SSH（已配置 key），把 remote 地址换成 `git@github.com:你的用户名/zeroledger.git` 即可，不会弹密码框。

---

## 第 5 步：确认代码已上传

刷新 GitHub 仓库页面，应该能看到 `README.md`、`app/`、`scripts/`、`.github/` 等文件。

如果 `git push` 报错，先看最后一节「常见问题」。

---

## 第 6 步：等 CI 编译

1. 打开仓库页顶部的 **Actions** 标签
2. 左侧应出现 `Build ZeroLedger APK`，点进去
3. 首次会跑一次（由 push 触发）；若没自动跑，点右侧 **Run workflow** → 绿色按钮 **Run workflow**
4. 等待 5～15 分钟（首次要下载 Gradle 和 Android SDK，会比较慢）
5. 每个步骤左边出现绿色对勾表示成功

如果某一步红了，点开该步骤看日志，把报错内容发给我，我来修。

---

## 第 7 步：下载 APK

构建成功后：

1. 在 run 页面往下滑，找到 **Artifacts** 区域
2. 点 `zeroledger-apks` 下载 zip
3. 解压后得到：
   - `app-play-debug.apk` —— Google Play 渠道
   - `app-cn-debug.apk` —— 国内渠道（无障碍默认开启）
4. 把 APK 传到手机，点击安装（系统提示「未知来源」时选择允许）

安装后需要手动授权「通知使用权」才能自动记账；路径在 README 第五节。

---

## 常见问题

**Q：`git push` 提示 `Authentication failed`**
A：密码填的是 PAT，不是账号密码。PAT 需要勾选 `repo` 权限。重新生成一个再试。

**Q：`git push` 提示 `remote: Repository not found`**
A：检查 `git remote -v` 的地址拼写，尤其是用户名和仓库名。仓库必须是 public 或你对 private 仓库有写权限。

**Q：`git commit` 提示 `nothing to commit`**
A：说明已经提交过。直接执行 `git push -u origin main`。

**Q：GitHub 默认分支是 master，CI 没触发**
A：CI 配置里 `main` 和 `master` 都监听了，不用改。但如果 push 时提示分支不存在，执行 `git branch -M main` 后再 push。

**Q：Actions 页面看不到 workflow**
A：确认 `.github/workflows/build.yml` 文件已上传（GitHub 只识别仓库根目录下的 `.github/workflows/`）。也可以在 Actions 页点 "I understand my workflows, go ahead and enable them"。

**Q：CI 编译报错怎么办**
A：把 Actions 日志里的红色错误行复制给我，我直接改工程文件；改完后你需要执行：
```powershell
git add .
git commit -m "Fix CI build"
git push
```
重新触发构建。
