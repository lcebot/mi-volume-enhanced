# Mi Volume Enhanced

为 HyperOS 音量面板加入降噪控制的 LSPosed 模块。

[English](https://github.com/lcebot/mi-volume-enhanced/blob/main/README.md)

## 功能

### 降噪控制

连接到兼容的耳机时，静音和勿扰按钮下方会增加一个按钮。

- 点击按钮切换聆听模式：默认在降噪、通透与关闭之间循环，也可以只在降噪与通透之间切换。
- 展开音量面板后，这一行还带有断开耳机连接的按钮。
- 可以在切换到降噪或通透时显示超级岛提示，默认关闭。

### 音量面板过长时

手机横屏时，加上降噪控制行的面板可能超出屏幕高度。可选择：

- **置于面板侧边**：降噪控制改为面板左侧的圆形按钮，长按可断开耳机连接；侧边空间不足时隐藏。
- **隐藏**：纵向空间不足时直接隐藏降噪控制。

## 支持的耳机

| 品牌 | 需要 |
| --- | --- |
| 小米、Redmi | 无 |
| Apple AirPods | 无 |
| Sony | [SonyPods](https://github.com/Mercury000/SonyPods) |
| 华为 | [HuaweiPods](https://github.com/Nshpiter/HuaweiPods) |
| OPPO | [OppoPods](https://github.com/Leaf-lsgtky/OppoPods) 或其 [1812z 分支](https://github.com/1812z/OppoPods) |

模块只使用系统的耳机服务和这些模块提供的广播接口。不支持通透的耳机只会在降噪开启与关闭之间切换。

## 安装

1. 从 [Releases](https://github.com/lcebot/mi-volume-enhanced/releases) 页面下载 APK 并安装。
2. 在 LSPosed 中启用模块，并勾选以下作用域：系统界面（`com.android.systemui`）和蓝牙扩展（`com.xiaomi.bluetooth`）。
3. 重启手机，然后打开应用。所有作用域都加载模块后，标题栏的状态显示为“已激活”，否则应用会提示缺少什么。

之后更新模块时，安装新版 APK 即可生效，无需重启。如果未能自动生效，应用会提示重启手机。

## 兼容性

面向小米 HyperOS 4 与 LSPosed（libxposed API 102）开发，系统界面组件（`miui.systemui.plugin`）的版本需为 18.4.3.26.0 或更高。如果系统更新后出现问题，请提交 issue，并附上出问题的作用域的报告（在应用中打开状态标签，再点击对应作用域的卡片即可复制），以及 LSPosed 日志中带 `MiVolumeEnhanced` 的行。

## 致谢

本项目由 zhhhyyyyyy 的 [HyperVolumeANC](https://github.com/zhhhyyyyyy/HyperVolumeANC) Fork 并重写而来。感谢 OppoPods（Leaf-lsgtky、1812z）、HuaweiPods（Nshpiter）和 SonyPods（Mercury000）的作者，本模块通过它们的接口工作；也感谢 [LibrePods](https://github.com/kavishdevar/librepods)，模块中的聆听模式图标参照了它的图标绘制。详见 [NOTICE](https://github.com/lcebot/mi-volume-enhanced/blob/main/NOTICE)。

## 许可

[Apache License 2.0](https://github.com/lcebot/mi-volume-enhanced/blob/main/LICENSE)

本项目与小米、Apple、Sony、华为和 OPPO 均无关联。
