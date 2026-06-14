# 前台服务验证与诊断能力建设方案

## Context

`cordova-plugin-background-mode` (v0.7.3) 当前存在三个核心验证盲区：
1. **通知残留**：服务已被系统回收，但通知仍在状态栏——现有代码无法区分"服务真正运行中"和"只是通知没清掉"
2. **系统回收恢复**：`START_STICKY` 重启后没有重新初始化逻辑，恢复路径不可验证
3. **快速切换**：前后台快速切换时 `isBind`/`inBackground`/`isDisabled` 三个 boolean 可能状态不一致

附加问题：宿主 app 的提示音模块报"有时静音有时乱响"，但本插件侧没有可对齐的诊断信息。

**目标**：在不扩展前端 JS 接口的前提下，为 Android 侧增加服务状态真实验证能力、结构化诊断日志、以及覆盖上述场景的测试。

---

## 方案概览

| 层级 | 内容 | 说明 |
|------|------|------|
| 状态基础设施 | `ServiceState` + `ServiceStateManager` | 单一状态真值源，替代散落的 3 个 boolean |
| 诊断日志 | `DiagnosticLogger` | 统一 tag `BGModeDiag`，环形缓冲可查 |
| 通知/声音诊断 | `NotificationDiagnostics` | 记录 channel importance、sound URI、投递状态 |
| 现有代码改造 | `ForegroundService` + `BackgroundMode` 接入状态管理 | 修已知 bug，加状态上报 |
| 测试基础设施 | Robolectric + Cordova API stubs | 从零搭建，无设备依赖 |
| 测试用例 | 4 个测试类，覆盖生命周期/快速切换/回收恢复/声音诊断 | 每个场景直接断言服务真实状态 |

---

## 一、新增类（5 个生产类）

### 1. `ServiceState.java` — 状态枚举

```java
// src/android/ServiceState.java
package de.appplant.cordova.plugin.background;

public enum ServiceState {
    IDLE,               // 未绑定，服务未创建
    STARTING,           // bindService/startService 已调用，等 onServiceConnected
    RUNNING,            // onServiceConnected 回调完成，startForeground 已执行
    STOPPING,           // unbind/stop 已调用，等 onDestroy
    STICKY_RESTART,     // onStartCommand 收到 null intent（系统回收后重启）
    ERROR               // 启动失败或连接断开
}
```

### 2. `ServiceStateManager.java` — 状态管理器

核心职责：
- 维护当前 `ServiceState`（`volatile` 字段，线程安全写入）
- **32 条环形缓冲**记录状态转换：`{timestamp, fromState, toState, reason}`
- **`isServiceGenuinelyRunning()`** 复合检查：
  - `currentState == RUNNING`
  - 且 `foregroundStarted == true`（由 ForegroundService 回调设置）
  - 且 `wakeLockHeld == true`（由 ForegroundService 回调设置）
  - 三者**全部为真**才返回 true，否则记录哪个条件不满足
- 提供 `getTransitionHistory()` 返回环形缓冲快照（供测试断言）
- 提供 `getDiagnosticSnapshot()` 返回不可变快照 POJO

### 3. `DiagnosticLogger.java` — 结构化日志

- 固定 tag `BGModeDiag`，方便 `adb logcat BGModeDiag:* *:S` 过滤
- 格式：`[ServiceState.RUNNING] event_name key1=value1 key2=value2`
- 内部维护 **64 条环形缓冲** `List<LogEntry>`
- 提供 `LogAppender` 接口（生产用 AndroidLogAppender 写 Logcat，测试用 TestLogAppender 捕获到 List）
- 提供 `getRecentEntries()` 供测试和诊断 dump 使用

### 4. `NotificationDiagnostics.java` — 通知/声音诊断

职责：
- 在每次 `makeNotification()` / `updateNotification()` 时记录：
  - channel ID
  - channel importance 级别
  - 是否 silent 模式
  - 通知是否实际通过 `startForeground()` 投递（vs 只 `notify()`）
  - 如果是 API 26+，通过 `NotificationChannel.getSound()` 记录声音 URI
- 日志示例：
  ```
  [RUNNING] notification_built channel=cordova-plugin-background-mode-id importance=LOW sound=null silent=false delivery=startForeground
  ```
- 宿主 app 可通过 `adb logcat BGModeDiag:* HostAppSound:*` 对齐时间戳排查声音问题

### 5. `DiagnosticSnapshot.java` — 不可变快照 POJO

```java
// 字段：
ServiceState state;
boolean foregroundStarted;
boolean wakeLockHeld;
boolean isBind;
boolean inBackground;
boolean isDisabled;
long lastTransitionTimestamp;
int transitionCount;
List<TransitionRecord> recentTransitions; // 最近 10 条
```

---

## 二、现有代码改造

### `ForegroundService.java` 改造点

| 位置 | 改动 | 说明 |
|------|------|------|
| `keepAwake()` | 加入状态上报 + 诊断日志 | 记录 `foregroundStarted=true`, `wakeLockHeld=true`；日志记录 notification 投递方式 |
| `sleepWell()` | 加入状态上报 | 记录 `foregroundStarted=false`, `wakeLockHeld=false` |
| `updateNotification()` (L244-256) | **修复 silent→non-silent bug** | 当从 silent 切回非 silent 时，调用 `startForeground()` 而非仅 `notify()` |
| `onStartCommand()` (L117-119) | 处理 `intent == null` 场景 | 检测 `START_STICKY` 重启（intent 为 null），上报 `STICKY_RESTART` 状态并重新执行 `keepAwake()` |
| `onCreate()` | 初始化 DiagnosticLogger | 记录服务创建 |
| `onDestroy()` | 记录销毁原因 | 区分正常销毁 vs 系统回收 |
| 新增 `onTaskRemoved()` | 记录任务被移除事件 | 日志记录 + 状态标记 |
| 新增 `isForegroundStarted()` | 暴露前台状态 | 供 `ServiceStateManager.isServiceGenuinelyRunning()` 查询 |

**silent→non-silent bug 修复细节**：
```java
// 当前代码 (L244-256):
protected void updateNotification(JSONObject settings) {
    boolean isSilent = settings.optBoolean("silent", false);
    if (isSilent) {
        stopForeground(true);
        return;
    }
    // BUG: 如果之前是 silent（没调 startForeground），这里只 notify 不会恢复前台保护
    Notification notification = makeNotification(settings);
    getNotificationManager().notify(NOTIFICATION_ID, notification);
}

// 修复后:
protected void updateNotification(JSONObject settings) {
    boolean isSilent = settings.optBoolean("silent", false);
    if (isSilent) {
        stopForeground(true);
        foregroundStarted = false;
        ServiceStateManager.getInstance().setForegroundStarted(false);
        DiagnosticLogger.log("notification_update", "mode=silent action=stopForeground");
        return;
    }
    Notification notification = makeNotification(settings);
    if (!foregroundStarted) {
        startForeground(NOTIFICATION_ID, notification);
        foregroundStarted = true;
        ServiceStateManager.getInstance().setForegroundStarted(true);
        DiagnosticLogger.log("notification_update", "mode=visible action=startForeground");
    } else {
        getNotificationManager().notify(NOTIFICATION_ID, notification);
        DiagnosticLogger.log("notification_update", "mode=visible action=notify");
    }
}
```

**onStartCommand STICKY 重启处理**：
```java
@Override
public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent == null) {
        // START_STICKY 重启：系统回收后恢复
        ServiceStateManager.getInstance().transition(ServiceState.STICKY_RESTART, "system_restart");
        DiagnosticLogger.log("sticky_restart", "intent=null startId=" + startId);
        keepAwake(); // 重新初始化前台状态和 wakelock
    }
    return START_STICKY;
}
```

### `BackgroundMode.java` 改造点

| 位置 | 改动 | 说明 |
|------|------|------|
| `startService()` (L235-253) | 接入状态管理器 | 开始时设 `STARTING`，成功后由 `onServiceConnected` 设为 `RUNNING` |
| `stopService()` (L259-271) | 接入状态管理器 | 设 `STOPPING`，由 `onDestroy` 确认 `IDLE` |
| `onServiceDisconnected()` (L74-77) | **增加重连逻辑** | 最多重试 3 次，指数退避（500ms, 1000ms, 2000ms），超限则设 `ERROR` |
| `onServiceConnected()` (L67-71) | 状态转换 | 设 `RUNNING`，记录连接耗时 |
| `onPause()`/`onResume()` | 日志记录 | 记录前后台切换事件和时间戳 |

**onServiceDisconnected 重连逻辑**：
```java
private int rebindAttempts = 0;
private static final int MAX_REBIND_ATTEMPTS = 3;

@Override
public void onServiceDisconnected(ComponentName name) {
    DiagnosticLogger.log("service_disconnected", "attempts=" + rebindAttempts);
    ServiceStateManager.getInstance().transition(ServiceState.ERROR, "disconnected");

    if (rebindAttempts < MAX_REBIND_ATTEMPTS && !isDisabled) {
        rebindAttempts++;
        long delay = 500L * (1 << (rebindAttempts - 1)); // 500, 1000, 2000ms
        cordova.getActivity().runOnUiThread(() -> {
            try { Thread.sleep(delay); } catch (InterruptedException ignored) {}
            startService();
        });
    } else {
        fireEvent(Event.FAILURE, "'service disconnected after " + rebindAttempts + " retries'");
    }
}
```

### `BackgroundModeExt.java` 改动

仅增加诊断日志，不改逻辑：
- `disableBatteryOptimizations()` 调用时记录日志
- `wakeUp()` / `unlock()` 时记录日志
- `acquireWakeLock()` 成功/失败时记录日志

---

## 三、测试基础设施搭建

### 目录结构

```
src/android/
├── BackgroundMode.java          (改造)
├── BackgroundModeExt.java       (改造)
├── ForegroundService.java       (改造)
├── ServiceState.java            (新增)
├── ServiceStateManager.java     (新增)
├── DiagnosticLogger.java        (新增)
├── NotificationDiagnostics.java (新增)
└── DiagnosticSnapshot.java      (新增)

test/
├── build.gradle                 (新增 - 测试构建配置)
├── stubs/                       (新增 - Cordova API stubs)
│   └── org/apache/cordova/
│       ├── CordovaPlugin.java
│       ├── CallbackContext.java
│       ├── CordovaInterface.java
│       ├── CordovaWebView.java
│       └── LOG.java
└── src/test/java/de/appplant/cordova/plugin/background/
    ├── ForegroundServiceLifecycleTest.java
    ├── ServiceStateManagerTest.java
    ├── RapidSwitchingTest.java
    ├── KillRecoveryTest.java
    └── NotificationDiagnosticsTest.java
```

### test/build.gradle

```groovy
plugins {
    id 'java'
}

repositories {
    mavenCentral()
    google()
}

sourceSets {
    main {
        java.srcDirs = ['../src/android', 'stubs']
    }
    test {
        java.srcDirs = ['src/test/java']
    }
}

dependencies {
    implementation 'com.google.android:android:4.1.1.4'  // compileOnly 用
    testImplementation 'junit:junit:4.13.2'
    testImplementation 'org.robolectric:robolectric:4.11.1'
    testImplementation 'org.mockito:mockito-core:5.8.0'
}

test {
    include '**/*Test.class'
}
```

### Cordova API Stubs

5 个最小化 stub 类，仅提供编译所需的接口：
- `CordovaPlugin`：空基类，提供 `execute()`、`onPause()`、`onResume()` 等空方法
- `CallbackContext`：提供 `success()`/`error()` 空方法
- `CordovaInterface`：提供 `getActivity()` 返回 null
- `CordovaWebView`：提供 `loadUrl()` 空方法
- `LOG`：提供 `d()`/`e()`/`w()` 空方法

---

## 四、测试用例设计

### 1. `ServiceStateManagerTest` (纯单元测试，不需要 Robolectric)

| 测试方法 | 验证点 |
|----------|--------|
| `testInitialStateIsIdle` | 初始状态为 IDLE |
| `testTransitionFromIdleToStarting` | 正常状态转换 |
| `testTransitionFromStartingToRunning` | 完整启动路径 |
| `testTransitionToStopping` | 停止路径 |
| `testStickyRestartState` | STICKY_RESTART 状态记录 |
| `testErrorStateOnDisconnect` | 断开连接进入 ERROR |
| `testRingBufferCapAt32` | 超过 32 条后旧的被覆盖 |
| `testTransitionHistorySnapshot` | 快照包含正确数据 |
| `testIsServiceGenuinelyRunning_allTrue` | 三者全 true 时返回 true |
| `testIsServiceGenuinelyRunning_foregroundFalse` | 仅通知残留场景返回 false |
| `testIsServiceGenuinelyRunning_wakeLockFalse` | wakelock 丢失场景返回 false |
| `testIsServiceGenuinelyRunning_stateNotRunning` | 状态不对返回 false |
| `testConcurrentTransitions` | 多线程并发转换不崩溃 |

### 2. `ForegroundServiceLifecycleTest` (Robolectric)

| 测试方法 | 验证点 |
|----------|--------|
| `testCreateAndDestroy` | 创建后 RUNNING，销毁后 IDLE |
| `testKeepAwakeSetsForeground` | `isForegroundStarted()` == true |
| `testSleepWellClearsForeground` | 销毁后 `foregroundStarted` == false |
| `testWakeLockAcquired` | 创建后 `wakeLockHeld` == true |
| `testWakeLockReleased` | 销毁后 `wakeLockHeld` == false |
| `testSilentModeNoStartForeground` | silent=true 时 `foregroundStarted` == false |
| `testSilentToNonSilentRecovery` | **bug 修复验证**：silent→非 silent 后 `foregroundStarted` == true |
| `testOnStartCommandNullIntent` | null intent 触发 STICKY_RESTART 状态 |
| `testOnStartCommandNonNullIntent` | 正常 intent 不触发 STICKY_RESTART |
| `testNotificationDiagnosticsLogged` | 每次通知构建都有对应日志 |
| `testOnTaskRemovedLogged` | 任务被移除事件被记录 |

### 3. `RapidSwitchingTest` (Robolectric)

| 测试方法 | 验证点 |
|----------|--------|
| `testTwentyRapidToggles` | 20 次快速开关后状态一致（最终 IDLE） |
| `testStartDuringStop` | stop 未完成时 start 不会重复创建 |
| `testStateConsistencyAfterRapidToggle` | `isServiceGenuinelyRunning()` 和实际 Service 状态一致 |
| `testTransitionLogCompleteness` | 每次转换都有日志，无遗漏 |
| `testNoDuplicateStartCalls` | `isBind=true` 时不会重复 start |
| `testEnableWhileAlreadyEnabled` | 重复 enable 不产生额外状态转换 |

### 4. `KillRecoveryTest` (Robolectric)

| 测试方法 | 验证点 |
|----------|--------|
| `testStickyRestartReinitializes` | destroy 后重新 create，状态回到 RUNNING |
| `testStickyRestartReacquiresWakeLock` | 重启后 wakelock 重新获取 |
| `testStickyRestartRepostsNotification` | 重启后前台通知重新投递 |
| `testRebindAfterDisconnect` | 断开后自动重连，状态恢复 RUNNING |
| `testRebindMaxRetries` | 超过 3 次重试后进入 ERROR 不再重试 |
| `testRebindExponentialBackoff` | 重连间隔递增 |
| `testStickyRestartAfterMultipleKills` | 多次回收重启后状态仍正确 |
| `testDiagnosticSnapshotAfterRecovery` | 恢复后快照数据完整 |

### 5. `NotificationDiagnosticsTest` (Robolectric)

| 测试方法 | 验证点 |
|----------|--------|
| `testImportanceLowLogged` | IMPORTANCE_LOW 被正确记录 |
| `testChannelIdLogged` | channel ID 出现在日志中 |
| `testSoundUriLogged` | sound URI (null for LOW) 被记录 |
| `testSilentModeLogged` | silent=true 时的日志正确 |
| `testDeliveryMethodLogged` | startForeground vs notify 被正确区分 |
| `testPreOreoFallback` | API < 26 时不记录 channel 信息，不崩溃 |
| `testNotificationUpdateDiagnostics` | updateNotification 的每次调用都有日志 |

---

## 五、提示音诊断集成方案

本插件**不播放提示音**（宿主 app 独立模块负责）。诊断集成策略：

1. **统一时间戳**：所有 `DiagnosticLogger` 日志包含 `SystemClock.elapsedRealtime()` 时间戳，宿主 app 的声音模块用同一时钟源即可对齐
2. **通知投递状态记录**：每次通知构建/更新时记录 channel importance + sound URI + delivery method，如果宿主 app 用同一 channel 播放声音，可从日志判断 channel 配置是否导致静音
3. **推荐对齐命令**：
   ```bash
   adb logcat BGModeDiag:* HostAppSound:* | sort -t= -k2 -n
   ```
4. **`DiagnosticSnapshot` 可导出**：宿主 app 可在声音异常时调用快照，记录当时的服务/通知状态

---

## 六、实施顺序

### Phase 1: 状态基础设施 (先做，可立即测试)
1. 创建 `ServiceState.java`
2. 创建 `ServiceStateManager.java`
3. 创建 `DiagnosticLogger.java`
4. 创建 `DiagnosticSnapshot.java`

### Phase 2: 现有代码接入 + bug 修复
5. 改造 `ForegroundService.java`：接入状态管理器 + 修复 silent→non-silent bug + STICKY 重启处理 + 新增 `onTaskRemoved`
6. 改造 `BackgroundMode.java`：接入状态管理器 + 重连逻辑
7. 改造 `BackgroundModeExt.java`：增加诊断日志
8. 创建 `NotificationDiagnostics.java` 并集成

### Phase 3: 测试基础设施
9. 创建 `test/` 目录结构
10. 创建 `test/build.gradle`
11. 创建 Cordova API stubs
12. 创建 `TestLogAppender` 测试辅助类

### Phase 4: 测试用例
13. `ServiceStateManagerTest` (纯单元测试)
14. `ForegroundServiceLifecycleTest` (Robolectric)
15. `RapidSwitchingTest` (Robolectric)
16. `KillRecoveryTest` (Robolectric)
17. `NotificationDiagnosticsTest` (Robolectric)

每个 Phase 完成后跑 `./gradlew test` 验证，确保新增代码不引入回归。

---

## 关键文件清单

| 文件路径 | 操作 | 说明 |
|----------|------|------|
| `src/android/ServiceState.java` | 新增 | 状态枚举 |
| `src/android/ServiceStateManager.java` | 新增 | 状态管理器 + 环形缓冲 + 活性检查 |
| `src/android/DiagnosticLogger.java` | 新增 | 结构化日志 + 环形缓冲 |
| `src/android/NotificationDiagnostics.java` | 新增 | 通知/声音诊断 |
| `src/android/DiagnosticSnapshot.java` | 新增 | 不可变快照 |
| `src/android/ForegroundService.java` | 修改 | 接入状态管理 + bug 修复 + STICKY 重启 + onTaskRemoved |
| `src/android/BackgroundMode.java` | 修改 | 接入状态管理 + 重连逻辑 |
| `src/android/BackgroundModeExt.java` | 修改 | 增加诊断日志 |
| `test/build.gradle` | 新增 | 测试构建配置 |
| `test/stubs/org/apache/cordova/*.java` | 新增 | Cordova API 编译桩 (5 文件) |
| `test/src/test/java/.../ServiceStateManagerTest.java` | 新增 | 状态管理器测试 |
| `test/src/test/java/.../ForegroundServiceLifecycleTest.java` | 新增 | 服务生命周期测试 |
| `test/src/test/java/.../RapidSwitchingTest.java` | 新增 | 快速切换测试 |
| `test/src/test/java/.../KillRecoveryTest.java` | 新增 | 回收恢复测试 |
| `test/src/test/java/.../NotificationDiagnosticsTest.java` | 新增 | 通知诊断测试 |
