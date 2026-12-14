# Amace

**Amace — 布局精简（Layout Simplifier）**：一个基于 libxposed API 102 的 Root/Xposed 模块，用来在第三方 App 里点选控件、隐藏或移除不需要的布局，并保存为规则下次启动自动生效。控制台使用 **Kotlin + Jetpack Compose** 编写。

- 包名：`io.am.ace.android`
- 版本：`1.1.0`（versionCode 10）
- 框架：libxposed **API 102**（`minApiVersion=102` / `targetApiVersion=102`）
- 实测环境：Android 16 / Vector 2.2
- 仓库：<https://github.com/azm12345678/Amace>

<p>
  <img src="screenshots/home.jpg" width="24%" alt="首页" />
  <img src="screenshots/viewer.jpg" width="24%" alt="布局查看器" />
  <img src="screenshots/details-manifest.jpg" width="24%" alt="规则详情 · AndroidManifest" />
  <img src="screenshots/ball.jpg" width="24%" alt="应用内悬浮球" />
</p>

## 功能

- **悬浮球**：作用域 App 内显示白色圆绿 A 悬浮球，可拖动；点按进入布局查看器，长按切换布局精简开关。
- **布局查看器**：点选页面控件查看布局；极细绿色候选框 + 选中框；黑色半透明面板（约 50% 透明）；面板锚定在悬浮球旁并**跟随球拖动**；内置「‹ 上一个 / 下一个 ›」按屏幕顺序切换相邻布局。
- **隐藏 / 移除布局**：一键 `View.GONE` 或 `removeView`，可撤销；规则自动套用到当前页面与后续启动（规则在 `super.onResume()` 之前生效，无首帧闪现）。
- **规则详情**：关联页面、控件、view id、来源、布局 XML、DEX 引用、APK、View 信息、调用堆栈，以及 **AndroidManifest.xml 声明（Activity / Application / 权限）与页面调用 Intent**，全部可复制；支持整条复制、启用开关、删除、按应用分组统计。
- **悬浮球恢复**：隐藏悬浮球后通知栏出现「Amace 悬浮球已隐藏」+「显示悬浮球」按钮；点击后写回配置并即时恢复（目标 App 内无需重启/切页）。
- **首页 / 应用 / 设置 / 关于**：激活状态卡、设备与框架信息、作用域应用列表（含加固检测）、实验渲染解析开关（Compose / WebView / Flutter / Surface，默认关闭）、无障碍捕获、运行日志等。
- **交互**：页面切换滑动/淡入动画、底栏滑块拖动切换、规则卡片展开动画。

## 实现要点

- **UI**：`compose_ui/*.kt`（Kotlin + Jetpack Compose，磨砂玻璃浅色主题），状态直接调用 Java `Bridge`，无 Flutter / Dart / Rust 运行时。
- **注入内核**（`app/src/main/java/io/am/ace/android/`，Java）：
  - 仅常驻 `Activity.onResume` / `onPause` 与 `Dialog.show` / `dismiss` 四个 Hook；规则在 `super.onResume()` 前套用；`Dialog` 出现时把悬浮球/查看器搬到弹窗窗口，避免被弹窗遮挡。
  - 实验解析引擎仅在首次前台且对应开关打开时才懒加载；默认关闭时零额外 Hook。
  - 注入进程不输出 logcat；后台线程中性命名；不使用 View tag 标记自身；失败静默。
  - 目标识别按「特征类存在 / Application 类名 / 签名指纹」判定，包名仅用于 Context。
- **数据交换**：规则、命中、悬浮球显隐通过目标 App 自己的 `files/` 文件交换（Amace 侧通过 root 读取/写入）；悬浮球显示状态通过 `FileObserver` 实时监听，通知栏「显示悬浮球」立即生效。
- **体积**：Release 开启 R8 压缩与资源裁剪（`isMinifyEnabled` / `isShrinkResources`），APK 约 0.86 MB。

## 构建

环境：Windows、JDK 17、Android SDK（compileSdk 36 / build-tools 36.1.0）、Gradle 9.5（wrapper 已随 `android_app/` 提供）。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1              # 同步源码 → gradle assembleRelease → 注入 libxposed 元数据 → zipalign → 签名
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1 -Install     # 构建后 adb install -r
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1 -SkipSetup   # 跳过源码同步
```

> `build.ps1` / `setup_host.ps1` 中的 JDK、SDK、adb 路径是作者本机路径（`D:\RuanJian\...`），换机器请按实际修改；版本号（versionName / versionCode）在两处脚本中同步固定。

## 目录结构

```
app/src/main/java/       Java 注入内核：模块入口、Hook、Bridge、规则引擎、捕获层、Manifest 解析、解析引擎
compose_ui/              Kotlin + Jetpack Compose 控制台源码（主题 / 组件 / 页面 / ViewModel）
android_app/             纯 Android Gradle 工程（Kotlin + Compose + Java），由 setup_host.ps1 同步
app/src/main/res/        图标、主题、无障碍配置等资源
app/src/main/resources/META-INF/xposed/  libxposed 模块元数据
libs/                    libxposed API 102 / service 编译期依赖
signing/                 调试签名（用于 adb install -r 覆盖安装）
screenshots/             README 截图
build.ps1 / setup_host.ps1  构建与同步脚本
```

## 说明

- 本项目仅用于自有设备与合法用途（如精简自己设备上的 App 界面）；请勿用于绕过付费、安全限制或攻击他人设备。
- 布局精简会修改第三方应用行为，可能导致闪退或功能缺失；请自行评估风险。
- 目标应用若使用自绘/Flutter/WebView/Compose 渲染，需在设置里打开对应实验解析开关（默认关闭）。
- 部分 App 可能检测 Hook 或 Root 环境；本项目已尽量缩小 Hook 面并隐藏常见痕迹，但不能保证对任意检测完全不可见。

## License

[Apache License 2.0](LICENSE) © 2026 azm12345678（见 [NOTICE](NOTICE)）。

选择 Apache-2.0 的原因：它宽松、允许商用与修改，并带专利授权与署名要求；同时**不要求后续新增功能必须开源**，便于项目采用「开放核心（open-core）」模式——当前版本完整开源，后续部分核心功能可能以闭源或单独授权的方式提供。

> 说明：当前仓库中的全部源码均以 Apache-2.0 授权；如果你基于本项目二次开发并再分发，请保留 LICENSE / NOTICE 与版权声明。若你希望强制衍生作品也保持开源，应改用 GPL-3.0 / AGPL-3.0，但这与"后续部分核心功能不公开"的目标冲突（除非你保留全部版权），因此本项目选用 Apache-2.0。
