# Mi Volume Enhanced

为 HyperOS 4 音量面板加入降噪控制。

[English](https://github.com/lcebot/mi-volume-enhanced/blob/main/README.md)

## 功能

### 降噪控制

连接到兼容的耳机时，静音和勿扰按钮下方会增加控制按钮。

- 点击按钮切换降噪模式：默认在降噪、通透与关闭之间循环，也可以只在降噪与通透之间切换。
- 展开音量面板后，可选择断开耳机连接。
- 可以在切换到降噪或通透时显示超级岛提示，默认关闭。

### 音量面板过长时

手机横屏时，加上降噪控制行的面板可能超出屏幕高度。可选择：

- **置于面板侧边**：降噪控制改为面板左侧的圆形按钮，长按可断开耳机连接；侧边空间不足时隐藏。
- **隐藏**：纵向空间不足时直接隐藏降噪控制。

## 支持的耳机

| 品牌 | 需要 |
| --- | --- |
| 小米、Redmi | / |
| Apple AirPods | / |
| Sony | [SonyPods](https://github.com/Mercury000/SonyPods) |
| 华为 | [HuaweiPods](https://github.com/Nshpiter/HuaweiPods) |
| OPPO | [OppoPods](https://github.com/Leaf-lsgtky/OppoPods) 或其 [1812z 分支](https://github.com/1812z/OppoPods) |

模块只使用系统的耳机服务和这些模块提供的广播接口。不支持通透的耳机只会在降噪开启与关闭之间切换。

## 致谢

本项目由 zhhhyyyyyy 的 [HyperVolumeANC](https://github.com/zhhhyyyyyy/HyperVolumeANC) Fork 并重写而来。感谢 OppoPods（Leaf-lsgtky、1812z）、HuaweiPods（Nshpiter）和 SonyPods（Mercury000）的作者，本模块通过它们的接口工作；也感谢 [LibrePods](https://github.com/kavishdevar/librepods)，模块中的聆听模式图标参照了它的图标绘制。详见 [NOTICE](https://github.com/lcebot/mi-volume-enhanced/blob/main/NOTICE)。

## 许可

[Apache License 2.0](https://github.com/lcebot/mi-volume-enhanced/blob/main/LICENSE)
