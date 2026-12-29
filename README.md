# JMDrop-PICO

这是 **JMDrop v1.0.1** 面向 **PICO VibeLab** 的独立 Android 工程仓库。仓库根目录就是完整的 Android Gradle 工程，可直接用于 PICO VibeLab 云端打包。

桌面端及其他平台的源码和安装包请见主仓库：[jmantnt/JMDrop](https://github.com/jmantnt/JMDrop)。

## 工程说明

| 项目 | 版本 / 取值 |
| --- | --- |
| Gradle Wrapper | 8.13 |
| Android Gradle Plugin | 8.13.0 |
| compileSdk / targetSdk | 35 |
| minSdk | 26 |
| Java 目标版本 | 17 |
| applicationId | `top.jman.jmdrop` |
| versionName / versionCode | 1.0.1 / 2 |
| ABI | arm64-v8a |

- 只有一个 Application 模块 `:app`，`assembleRelease` 只产出一个 release APK（不生成 AAB，也不做 APK 分包）。
- Go 编写的核心程序已预先编译为 `app/src/main/jniLibs/arm64-v8a/libjmdropcore.so` 并提交在仓库中，构建时不需要 Go、Node 或其他外部工具。
- 所有依赖均来自公开的 Google Maven 和 Maven Central。
- 工程不包含 release 签名配置。APK 由 PICO VibeLab 平台统一签名。仓库中不含 `local.properties`、keystore 或任何密钥。

## 本地构建

```bash
./gradlew assembleRelease
```

产物位于 `app/build/outputs/apk/release/`。

## 许可证

与主仓库一致，采用 MIT 许可证。
