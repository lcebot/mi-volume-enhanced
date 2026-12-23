# Mi Volume Enhanced

An LSPosed module that adds noise control to the HyperOS volume panel.

[中文说明](https://github.com/lcebot/mi-volume-enhanced/blob/main/README_zh.md)

## Features

### Noise control

With a compatible headset connected, a button appears below the silent and do-not-disturb buttons.

- Tapping it switches the listening mode: through noise cancelling, transparency and off by default, or between noise cancelling and transparency only.
- In the expanded volume panel the row also has a button that disconnects the headset.
- Switching to noise cancelling or transparency can show a HyperOS island; off by default.

### When the volume panel is too tall

On a phone in landscape, the panel with the noise control row can exceed the screen height. Choose:

- **Beside the panel**: noise control becomes a round button left of the panel, and a long press disconnects the headset; it is hidden when there is no room beside the panel.
- **Hidden**: noise control is hidden when there is not enough vertical space.

## Supported headsets

| Brand | Requirement |
| --- | --- |
| Xiaomi, Redmi | none |
| Apple AirPods | none |
| Sony | [SonyPods](https://github.com/Mercury000/SonyPods) |
| Huawei | [HuaweiPods](https://github.com/Nshpiter/HuaweiPods) |
| OPPO | [OppoPods](https://github.com/Leaf-lsgtky/OppoPods) or its [1812z fork](https://github.com/1812z/OppoPods) |

The module only uses the system's headset service and the broadcast interfaces of these modules. Headsets without transparency only switch noise cancelling on and off.

## Installation

1. Download the APK from the [Releases](https://github.com/lcebot/mi-volume-enhanced/releases) page and install it.
2. In LSPosed, enable the module with these scopes: System UI (`com.android.systemui`) and the Bluetooth extension (`com.xiaomi.bluetooth`).
3. Restart the phone, then open the app. The status in the top bar reads Active once every scope has loaded the module, and otherwise the app says what is missing.

Updates take effect as soon as the new APK is installed, without a restart. Should one not, the app asks to restart the phone.

## Compatibility

Built for Xiaomi HyperOS 4 with LSPosed (libxposed API 102). The System UI plugin (`miui.systemui.plugin`) has to be version 18.4.3.26.0 or newer. If a system update breaks something, open an issue and attach the report of the affected scope (open the status chip in the app, then tap that scope's card to copy it), together with the `MiVolumeEnhanced` lines of the LSPosed log.

## Credits

This project is a rewrite of [HyperVolumeANC](https://github.com/zhhhyyyyyy/HyperVolumeANC) by zhhhyyyyyy, which it is forked from. Thanks to the authors of OppoPods (Leaf-lsgtky, 1812z), HuaweiPods (Nshpiter) and SonyPods (Mercury000), whose interfaces it talks to, and to [LibrePods](https://github.com/kavishdevar/librepods) for the listening mode icons it draws after. See [NOTICE](https://github.com/lcebot/mi-volume-enhanced/blob/main/NOTICE).

## License

[Apache License 2.0](https://github.com/lcebot/mi-volume-enhanced/blob/main/LICENSE)

This project is not affiliated with Xiaomi, Apple, Sony, Huawei or OPPO.
