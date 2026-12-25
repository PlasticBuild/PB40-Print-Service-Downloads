# PB40 Print Service 0.4.0

Android print service for paired PeriPage PB40 printers with Bluetooth names starting with `PPG_PB40_`. It uses Classic Bluetooth Serial Port Profile and the PB40 203 dpi raster format. Requires Android 12 or later.

## Print with live crop and rotation

1. Enable **PB40 Print Service** in Android Printing and allow **Nearby devices**. Allow notifications so you can open a review if Android blocks the automatic launch.
2. Open a PDF, choose **Print**, and select the PB40. Choose the loaded stock under **Paper size**.
3. In **More options**, choose a crop mode and rotation, then tap **Apply**. The default options are Smart crop and Smart Auto Rotation.
4. Tap Android's **Print** button. The service receives the queued PDF, prepares a temporary label PDF, and opens **Review label** when Android permits it. If the review stays in the background, open the **Review label** notification or the pending review in PB40 Print Service.
5. Adjust the crop or rotation in the live preview. Choose **Manual crop** to drag a box or its corners on each page. Tap **Send to PB40** when the label looks right.

Android gives the print service the PDF after the job is queued, so the live preview appears at that point. The PDF you opened supplies the print job automatically. Reopening **More options** before printing updates the saved job settings. Edits in **Review label** replace the prepared PDF in the app's private cache. The service removes the prepared PDF and its private spool copy after printing or cancellation. It clears abandoned temporary files older than 24 hours when the service connects.

Smart crop finds the bounds of the printed content. Smart Auto Rotation fits those bounds to the selected stock and uses PDF text direction when Android provides usable text geometry. Image-only pages use the shape of the crop and label. The service preserves the aspect ratio and keeps a small edge inset. **Letter PDF → 4 × 6 in** and **A4 PDF → 4 × 6 in** preserve the corresponding page layout while printing on 4 × 6 in stock.

On the tested Samsung phone, the Drive PDF viewer was sometimes suspended while Android waited for the print preview. That delay happens before the PB40 service receives the PDF. If it happens again, return to the PDF and reopen Android Print. Check the print queue before retrying a job.

## Build

Run from the repository root. Set the PB40_STORE_PASS environment variable to your local keystore password. Locally signed builds cannot update official releases.

The app uses Android APIs without third-party runtime dependencies. Use Windows PowerShell, JDK 17, Android SDK Platform 35 and Build Tools 35.0.0.

```powershell
./build.ps1 -Jdk 'C:/tools/jdk-17' -PlatformJar 'C:/Android/Sdk/platforms/android-35/android.jar' -BuildTools 'C:/Android/Sdk/build-tools/35.0.0' -SigningStore './local-signing/pb40-test.p12' -Output './PB40-Print-Service.apk'
```

Keep the local signing store to install upgrades over an existing copy. The package name is `com.plasticbuild.pb40print`. This build uses version code 7 and target SDK 35.

## References

- [Android print service and advanced print options](https://developer.android.com/reference/android/printservice/PrintService)
- [Android background activity launch restrictions](https://developer.android.com/guide/components/activities/secure-bal)
- [PeriPage PB40 desktop drivers](https://www.ileadtek.com/en/download.html). The Mac driver describes the PB40 SD as 203 dpi and defaults to 4 × 6 in.
- PB40 framing was checked against the PeriPage Android app 6.10.14. This project uses an independent Java implementation.

## Publishing updates

Publish a stable release on PlasticBuild/PB40-Print-Service-Downloads using a tag like `v0.4.0` and a matching `PB40-Print-Service-0.4.0.apk`. Increment both the version name and version code for each update. Use the original release certificate. The private source repository is independent of the public update feed.
