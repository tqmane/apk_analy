# setlog

- Package: `com.newchat.setlog`
- Google Play: https://play.google.com/store/apps/details?id=com.newchat.setlog&hl=en&gl=JP
- Unified module: `:app` (`dev.tqmane.apkanaly.ApkAnalyModule`)
- Handler class: `dev.tqmane.apkanaly.apps.setlog.SetlogHandler`
- Source directory: `app/src/main/java/dev/tqmane/apkanaly/apps/setlog`
- Analyzed version: `1.3` (version code `102`)

## Prompt

画像のダウンロード、ギャラリーから投稿、それ以外の機能は自律的に探して入れられそうな機能全部入れて

## Features

- **Gallery posting**: adds a gallery button to the camera screen. Selected images or videos are copied into app cache and submitted through the existing camera-result flow to the collection editor.
- **Original media download**: tapping the message viewer save button downloads the original decrypted image, video, or audio into `Pictures/Setlog`, `Movies/Setlog`, or `Music/Setlog`. The full-screen collection media viewer also has explicit download and share buttons.
- **Sharing**: long-pressing the message viewer save button or using the media viewer share button opens the system share sheet.
- **Screenshot support**: strips `FLAG_SECURE` from `PhoneWindow` so screenshots work in the message, media, and zip viewers.
- **Dynamic symbols**: obfuscated classes, methods, and fields are resolved at runtime with DexKit from stable strings and structural anchors. Missing symbols are logged and hooks fail gracefully.

## Build

```sh
./gradlew :app:assembleDebug
```

## Validation

```sh
python3 scripts/validate_app.py apps/setlog
./gradlew --no-daemon :app:assembleDebug :app:lintDebug :app:testDebugUnitTest
```
