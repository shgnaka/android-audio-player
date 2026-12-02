# Android Audio Player

端末の音声ファイルとインターネットラジオを同じアプリで再生できます。

- **端末内の音源** → **ファイルを選ぶ** から、1 件または複数の音声ファイルを選びます。複数選択すると前後の曲に移動できます。
- **インターネットラジオ** には放送局の HTTPS ストリーム URL を入力します。MP3 / AAC の直接配信や、URL が `.m3u8` の HLS 配信に対応します。放送局の Web ページや、ログインが必要なサービスの URL は再生対象外です。
- バックグラウンドでも再生でき、Android のメディア通知から操作できます。

## ビルド

Android 6.0（API 23）以降の端末に対応します。ビルドには JDK 17 と Android SDK 35 が必要です。Android Studio でこのディレクトリを開いて実行するか、リポジトリのルートで次を実行します。

```sh
./gradlew assembleDebug
```

APK は `app/build/outputs/apk/debug/app-debug.apk` に生成されます。
