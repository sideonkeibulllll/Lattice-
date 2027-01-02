---
name: lattice-push-release
description: Lattice（知识星图）项目的提交、推送与发布流程。当用户要求发版时使用。强制规则：推送必须打版本标签且不发 GitHub Release；推送前构建 release APK，APK 不上传不提交；版本号用三段式、满十进一。
---

# Lattice 推送与发布流程

## 仓库信息
- 远程：`origin` -> `https://github.com/sideonkeibulllll/Lattice-.git`
- 主分支：`master`

## 版本号规则
- 格式：`大版本.中版本.小更新`，标签带 `v` 前缀，如 `v1.7.0`
- 满十进一：`1.7.9 -> 1.8.0`
- 标签版本必须与 `app/build.gradle` 的 `versionName` 一致，`versionCode` 每次递增
- 同步更新 `README.md` 顶部版本号与版本记录表

## 硬性规则
1. 每次推送必须打标签，只推标签，不创建 GitHub Release（不要执行 `gh release create`）
2. 每次推送前必须构建 release APK：`.\gradlew.bat assembleRelease`
3. APK 不上传：不提交、不推送、不作为 Release 资产（`*.apk` 已在 `.gitignore` 中）
4. 提交信息用中文，说明本次改动
5. APK 改名 `lattice-v<versionName>.apk` 并移动到工作区 `release/` 文件夹方便查找
6. 用户要求且 adb 已连接时，用 `adb -s <serial> install -r <apk>` 直接装机
7. 提交用白名单 `git add <具体文件>`，不要 `git add -A`：排除 `.workbuddy/`（会话日志）、`qa/fuzz/out/`（测试夹具）、`build/`、`local.properties` 等本地目录
8. **在 WorkBuddy 里发版时**：构建并归档后，必须用 `present_files` 把 `release/lattice-v<versionName>.apk` 作为产物展示给主人（只展示这一个 release APK；日志、截图、release notes 一律不作为产物），回复正文里带版本号、标签名、提交哈希和 APK 本地路径

## 操作步骤
1. 修改 `app/build.gradle`：更新 `versionName` 与 `versionCode`
2. 构建 release：`.\gradlew.bat assembleRelease`，确认产物生成在 `app/build/outputs/apk/release/app-release.apk`，改名并移动到 `release/` 文件夹
3. 检查改动：`git status`、`git diff --stat`，确认没有误提交 build 产物或 `local.properties`
4. 提交：`git add <具体文件>` 后 `git commit -m "<中文说明>"`
5. 打标签：`git tag v<versionName>`
6. 推送代码与标签：`git push origin master`，再 `git push origin v<versionName>`
7. （WorkBuddy）`present_files` 展示 `release/lattice-v<versionName>.apk`
8. 汇报：版本号、标签名、提交哈希、APK 本地路径（不上传）

## 实测经验

### 环境
- 单模块 `:app`（`com.yiyan.lattice`），Jetpack Compose BOM 2025.10.01，minSdk 26 / compileSdk 36
- `local.properties` 不入库，新机需手写 `sdk.dir=C\:\\Users\\tianming\\AppData\\Local\\Android\\Sdk`
- release 用 `~/.android/debug.keystore` 签名（`signingConfigs.release`），产物可直接装机

### 构建与装机
- Release：`.\gradlew.bat assembleRelease` → `app/build/outputs/apk/release/app-release.apk`
- 装机：`adb -s <serial> install -r <apk 路径>`
- 设备：`7dd683dd`（OPPO / ColorOS，Android 16，1080×2400），adb 截屏 `adb -s 7dd683dd exec-out screencap -p > shot.png`
- 若 `adb install` 报 `Failure [-99]` 或 `No UID for ... in user 0`：去手机 开发者选项 打开「USB 安装」再试；还不行就让主人手动装

### 注意
- 调试截图 `.tmp_*.png`、临时解包的 `.tmp_*` 目录提交前删干净
- 推 tag 前先 `git ls-remote --tags origin` 确认没重名，重名就顺延小版本
- 发版前注意本地是否已有未推送的旧版本提交，一并推送并在汇报里说明
