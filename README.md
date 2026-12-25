# PB40 Print Service for Android

[![Donate on Ko-fi](https://img.shields.io/badge/Donate-Ko--fi-FF5E5B?style=for-the-badge)](https://ko-fi.com/plasticbuild)

PB40 Print Service lets Android apps print labels to paired PeriPage PB40 printers. It supports PDF label preview, cropping, and rotation. It requires Android 12 or later and a printer whose Bluetooth name starts with `PPG_PB40_`.

[Download PB40 Print Service 0.3.1](https://github.com/PlasticBuild/PB40-Print-Service-Downloads/releases/download/v0.3.1/PB40-Print-Service-0.3.1.apk) · [All releases](https://github.com/PlasticBuild/PB40-Print-Service-Downloads/releases)

## Install and print

1. Download and open the APK on your Android device. If Android asks, allow app installation for the browser or file manager you used. You can turn that permission back off after installing.
2. Pair the PB40 in Android Bluetooth settings.
3. Enable **PB40 Print Service** in Android's **Printing** settings. Allow Nearby devices so the app can connect to the printer. Notifications let you open the label review if it does not appear automatically.
4. Open a PDF, choose **Print**, select your PB40, and choose the loaded paper size. After tapping **Print**, review the label and tap **Send to PB40**.

The release includes a SHA-256 checksum for the APK.

## Source code

[Printing and build guide](docs/BUILD.md) · [Android sources](src/com/plasticbuild/pb40print)
