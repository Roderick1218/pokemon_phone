# Pokemon Pet (phone app)

A Pokemon pet game for Android. The game itself is a single HTML canvas game (built for a round watch face) that runs inside a Flutter WebView. Flutter and a bit of Kotlin add the things a web page can't do: reading your real step count and trading Pokemon with a friend over Bluetooth.

Personal, non-commercial project for learning. Pokemon and its sprites belong to their respective owners.

## Screenshots

| First-run tutorial | Swipe in the menu | Home |
| :---: | :---: | :---: |
| <img src="docs/01-tutorial.png" width="220"> | <img src="docs/02-tutorial-swipe.png" width="220"> | <img src="docs/03-home.png" width="220"> |

| App menu (Trade is on page 2) | Pick a Pokemon to trade | Both sides confirm |
| :---: | :---: | :---: |
| <img src="docs/04-menu.png" width="220"> | <img src="docs/05-trade-pick.png" width="220"> | <img src="docs/06-trade-confirm.png" width="220"> |

| Evolution animation (skippable) | Trade done |
| :---: | :---: |
| <img src="docs/07-evolution.png" width="220"> | <img src="docs/08-trade-done.png" width="220"> |

These are the game's own screens rendered at phone size, not photos of a device.

## What's in it

- Raise Pokemon on habitats, send them on trips, battle wild Pokemon and climb an endless tower
- 50 mini-games that pay out bond coins
- Real step counter (phone step sensor): every 50 steps = 1 coin. Steps taken while the app is closed are added the next time you open it
- Bluetooth trading between two phones. Pokemon that evolve by trade in the official games only evolve this way here too, with a short evolution animation you can skip
- A short first-run tutorial (skippable, and it can be replayed from the help page)
- Save backup and restore through the system file picker (`.pks` files)

## Layout

```
lib/main.dart                              Flutter shell: WebView, splash screen, bridge to native
android/.../MainActivity.kt                Step sensor, Bluetooth (RFCOMM), file picker
android/app/src/main/assets/www/           The game (HTML + JS + sprites)
```

## Build

You need Flutter and the Android SDK.

```
flutter pub get
flutter build apk --release
adb install -r build/app/outputs/flutter-apk/app-release.apk
```

Android only. The release APK is about 127 MB because it carries all the sprites, so it is not committed here.

## Trading

1. Both phones install the app and allow the Bluetooth permission.
2. One player taps "Host" (in Chinese: 我来当主机), the other taps "Search" (搜索附近的朋友) and picks the other phone.
3. Each side picks one Pokemon and both confirm. The traded Pokemon takes the place of the one you gave away, and evolves right away if it is a trade-evolution species.

If the Bluetooth link drops at the very last moment, one side can end up with the trade done and the other not. There is no recovery step for that yet.

---

# 宝可梦宠物（手机版）

一个 Android 上的宝可梦养成游戏。游戏本体是一个单文件的 HTML 画布游戏（原本给圆形手表做的），放在 Flutter 的 WebView 里跑。Flutter 和少量 Kotlin 负责网页做不到的两件事：读手机真实步数，以及用蓝牙和朋友交换宝可梦。

个人学习用，非商业。宝可梦和相关图片的版权属于原权利方。

## 截图

| 新手教学 | 教学：右边缘滑出菜单 | 主屏 |
| :---: | :---: | :---: |
| <img src="docs/01-tutorial.png" width="220"> | <img src="docs/02-tutorial-swipe.png" width="220"> | <img src="docs/03-home.png" width="220"> |

| APP 菜单（交换在第 2 页） | 选要交换的宝可梦 | 两边确认 |
| :---: | :---: | :---: |
| <img src="docs/04-menu.png" width="220"> | <img src="docs/05-trade-pick.png" width="220"> | <img src="docs/06-trade-confirm.png" width="220"> |

| 进化动画（可以跳过） | 交换完成 |
| :---: | :---: |
| <img src="docs/07-evolution.png" width="220"> | <img src="docs/08-trade-done.png" width="220"> |

图是游戏按手机尺寸渲染出来的界面，不是真机拍照。

## 有什么

- 在栖息地养宝可梦、派去旅行、打野生宝可梦、爬无限层的塔
- 50 个小游戏，通关拿缘分币
- 真实计步（读手机计步传感器）：每 50 步领 1 金币。App 关着时走的步数，下次打开会补上
- 两台手机用蓝牙交换宝可梦。官方里靠交换进化的宝可梦，这里也只能靠交换进化，进化时有动画，可以跳过
- 第一次打开有简单的新手教学（可以跳过，之后能在使用说明页重看）
- 存档用系统文件选择器备份和恢复（`.pks` 文件）

## 目录

```
lib/main.dart                              Flutter 外壳：WebView、启动画面、和原生通信
android/.../MainActivity.kt                计步传感器、蓝牙（RFCOMM）、文件选择器
android/app/src/main/assets/www/           游戏本体（HTML + JS + 图片）
```

## 打包

需要装好 Flutter 和 Android SDK。

```
flutter pub get
flutter build apk --release
adb install -r build/app/outputs/flutter-apk/app-release.apk
```

只支持 Android。打包出来的 APK 大约 127MB（里面带了全部精灵图），所以没有放进仓库。

## 怎么交换

1. 两台手机都装好 App，并允许蓝牙权限。
2. 一个人点「我来当主机」，另一个人点「搜索附近的朋友」，选对方的手机。
3. 各选一只宝可梦，两边都点「确认交换」。换来的宝可梦会占掉你交出去的那只的位置；如果它是靠交换进化的，会立刻进化。

如果最后一刻蓝牙断了，可能出现一边换了、一边没换的情况，目前还没有补救的办法。