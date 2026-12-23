# Mi Volume Enhanced

Adds noise control to the HyperOS 4 volume panel.

[中文说明](https://github.com/lcebot/mi-volume-enhanced/blob/main/README_zh.md)

## Features

### Noise control

With a compatible headset connected, a control button appears below the silent and do-not-disturb buttons.

- Tapping it switches the noise control mode: through noise cancelling, transparency and off by default, or between noise cancelling and transparency only.
- In the expanded volume panel you can also disconnect the headset.
- Switching to noise cancelling or transparency can show a HyperOS island; off by default.

### When the volume panel is too tall

On a phone in landscape, the panel with the noise control row can exceed the screen height. Choose:

- **Beside the panel**: noise control becomes a round button left of the panel, and a long press disconnects the headset; it is hidden when there is no room beside the panel.
- **Hidden**: noise control is hidden when there is not enough vertical space.

## Supported headsets

| Brand | Requirement |
| --- | --- |
| Xiaomi, Redmi | / |
| Apple AirPods | / |
| Sony | [SonyPods](https://github.com/Mercury000/SonyPods) |
| Huawei | [HuaweiPods](https://github.com/Nshpiter/HuaweiPods) |
| OPPO | [OppoPods](https://github.com/Leaf-lsgtky/OppoPods) or its [1812z fork](https://github.com/1812z/OppoPods) |

The module only uses the system's headset service and the broadcast interfaces of these modules. Headsets without transparency only switch noise cancelling on and off.

## Credits

This project is a rewrite of [HyperVolumeANC](https://github.com/zhhhyyyyyy/HyperVolumeANC) by zhhhyyyyyy, which it is forked from. Thanks to the authors of OppoPods (Leaf-lsgtky, 1812z), HuaweiPods (Nshpiter) and SonyPods (Mercury000), whose interfaces it talks to, and to [LibrePods](https://github.com/kavishdevar/librepods) for the listening mode icons it draws after. See [NOTICE](https://github.com/lcebot/mi-volume-enhanced/blob/main/NOTICE).

## License

[Apache License 2.0](https://github.com/lcebot/mi-volume-enhanced/blob/main/LICENSE)
