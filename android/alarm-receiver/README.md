# Android 手机闹钟接收模块

ReadMe 的 APK 通过 Gradle 的 `:alarm-receiver` 直接引用这里的实现。模块接收配对服务器的请求，调用 Android 系统时钟，并将回执记入队列。宿主负责配对、凭据加密存储和权限交互。

## 引用

把模块作为 Gradle 子项目引入，使用与宿主配套的 Android Library 和 Kotlin Android 插件。当前模块使用 JDK 17、compile SDK 36，最低支持 Android 6.0（API 23）。宿主以低于 API 26 为最低版本时，需要启用 Java 时间 API 的核心库脱糖。

```kotlin
// 宿主 settings.gradle.kts
include(":alarm-receiver")
project(":alarm-receiver").projectDir = file("../readme-health-mcp/android/alarm-receiver")
```

```kotlin
// 宿主 app/build.gradle.kts
android {
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }
}

dependencies {
    implementation(project(":alarm-receiver"))
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
```

## 接入

在宿主的 `Application.onCreate` 注册凭据读取器。下面的 `loadPairing` 代表宿主自己的安全存储。

```kotlin
PhoneAlarmReceiver.configure {
    loadPairing()?.let { AlarmConnection(it.serverUrl, it.deviceToken) }
}
```

在权限入口使用 `Settings.ACTION_MANAGE_OVERLAY_PERMISSION` 让用户授权。用户同意接收后调用 `PhoneAlarmReceiver.setEnabled(context, true)`。返回 App 时调用 `startIfEnabled(context)` 补启动，关闭时传入 `false`。只读请求看板可在后台线程调用 `PhoneAlarmReceiver.history(context)`。

公开的 ReadMe APK 采用 target SDK 34。其他宿主的 target SDK 和系统版本会影响后台服务启动权限，尤其是 Android 15 上面向 API 35 或更高版本的 App。适配时应检查实际的应用授权与系统时钟行为。 [Android 前台服务启动规则](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)

服务端、MCP 与接收协议见 [手机闹钟部署和接入说明](../../docs/PHONE-ALARMS.zh-CN.md)。模块沿用 [Android 源码的 AGPL-3.0 许可证](../LICENSE)。
