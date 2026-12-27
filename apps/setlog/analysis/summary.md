# setlog 1.3 (versionCode 102) 解析・実装サマリ

## 対象と解析結果

- パッケージ: `com.newchat.setlog`
- 対象バージョン: `1.3` / versionCode `102`
- `minSdk 32` / `targetSdk 36`。アプリ本体のコントローラ・データモデル・リポジトリの多くは R8 で `defpackage` に難読化されている。
- カメラ投稿は feature.camera のカメラ Fragment が `tk0` 結果を生成し、`collection_camera_result` の FragmentResult 経由で編集画面へ渡す構成。
- メッセージビューアは `bw3` 相当の Fragment で、既存の保存ボタンは「メッセージのブックマーク」のみ。元メディアの取得・復号は `y51.J(n91, ew3, jw3, g91)` が担当する。
- メディアリポジトリは `Application -> km1 -> uu0 -> zs1 -> y51` の DI グラフから取得できる。
- 全画面コレクションビューアは `mt3` 相当の Fragment。`W0` は ViewBinding 用の合成 `y51` なので、メディアリポジトリには DI グラフ経由でアクセスする。
- `bw3` / `mt3` / `v56` は `PhoneWindow.addFlags(8192)` で `FLAG_SECURE` を設定している。

## 実装した機能

1. **ギャラリーから投稿**
   - カメラ画面（`capture_cluster`）にギャラリーボタンを追加。
   - `ACTION_OPEN_DOCUMENT` で画像・動画を選択し、アプリキャッシュへコピーして MIME・幅・高さ・動画長・音声有無を取得。
   - 既存の `tk0` を生成してカメラ Fragment の結果送信メソッドへ渡し、既存の編集・投稿フローをそのまま利用。

2. **元画像・動画のダウンロード**
   - メッセージビューアの保存ボタンをタップした際、既存のブックマーク処理に加えて元メディアを `Pictures/Setlog`（動画は `Movies/Setlog`、音声は `Music/Setlog`）へ保存。
   - 全画面メディアビューアにダウンロードボタンを追加。現在表示中のメディアを同じ経路で保存。

3. **メディア共有**
   - メッセージビューアの保存ボタン長押し、および全画面メディアビューアの共有ボタンからシステム共有シートを表示。
   - キャッシュ内ファイルは FileProvider の content URI を利用し、必要時のみ MediaStore にフォールバック。

4. **スクリーンショット許可**
   - `PhoneWindow.addFlags` / `setFlags` から `FLAG_SECURE` を除去し、メッセージ・メディア・zip ビューアでスクリーンショットを許可。

## DexKit による動的解決

難読化クラス名・メソッド名はフック側に直書きせず、`symbols/SetlogResolver` が DexKit で実行時解決する。

- メディア取得: 文字列 `"Missing media path for "` と 4 引数・Object 戻り値のメソッド形状から `y51.J` と引数型 `n91` / `ew3` / `jw3` / `g91` を解決。
- DI グラフ: `ConcurrentHashMap` 3 個 + `File` フィールドを持つ `uu0`、`Context` + `SharedPreferences` と `uu0` 返却メソッドを持つ `km1` を構造で解決。
- メッセージビューア: 文字列 `"message_saves_on_screenshot"` と `n91` フィールド・`ew3` 返却メソッドから `bw3`、`bw3` フィールドを持つ `View.OnClickListener` から `rv3` を解決。
- カメラ: 文字列 `"collection_camera_result"` と、`Uri` + `long` フィールドを持つ結果型を引数に取る非 static メソッドからカメラ Fragment と `u1(tk0)` を解決。
- 全画面ビューア: 文字列 `"media_viewer_payload_key"` と `n91` / `y51` / `int` / `List` フィールドから `mt3` を解決。
- Kotlin suspend 関数 `y51.J` は、`g91`（Continuation）と `tc1`（CoroutineContext）のプロキシを生成して Java から呼び出し、結果の `File` を取得する。

解決に失敗したシンボルはログを出して該当フックのみスキップし、アプリをクラッシュさせない。

## 主な変更ファイル

- `app/src/main/java/dev/tqmane/apkanaly/apps/setlog/SetlogHandler.java`
- `app/src/main/java/dev/tqmane/apkanaly/apps/setlog/symbols/SetlogSymbols.java`
- `app/src/main/java/dev/tqmane/apkanaly/apps/setlog/symbols/SetlogResolver.java`
- `app/src/main/java/dev/tqmane/apkanaly/apps/setlog/hooks/CameraGalleryHook.java`
- `app/src/main/java/dev/tqmane/apkanaly/apps/setlog/hooks/MessageDownloadHook.java`
- `app/src/main/java/dev/tqmane/apkanaly/apps/setlog/hooks/MediaViewerHook.java`
- `app/src/main/java/dev/tqmane/apkanaly/apps/setlog/hooks/ScreenshotHook.java`
- `app/src/main/java/dev/tqmane/apkanaly/apps/setlog/media/`（CoroutineBridge / GalleryImporter / MediaActions / MediaStoreSaver）
- `app/src/main/java/dev/tqmane/apkanaly/apps/setlog/util/`（ApplicationGraph / Reflection / Texts / ViewUtils）
- `README.md`

## 検証結果

- `python3 scripts/validate_app.py apps/setlog` — OK
- `./gradlew --no-daemon :app:assembleDebug :app:lintDebug :app:testDebugUnitTest` — BUILD SUCCESSFUL（lint 0 errors）
- `python3 -m unittest discover -s tests -v` — 13 tests OK
- 端末・エミュレータでの実機動作確認は未実施（指示どおりエミュレータは起動していない）。
