# apk_analy

Google Play の APK を GitHub Actions 上でダウンロード・解析し、**全アプリ統合の単一 LSPosed (libxposed) モジュール (`:app`)** にフックハンドラを自動実装・更新し、**Android エミュレータ上で arm64 アプリとして実動作検証**するリポジトリです。

## できること

- **手動解析 (`Analyze APK`)**: プロンプト（実装指示）と Google Play URL またはパッケージ名を入力すると、APK 取得 → jadx/DEX 解析 → 単一モジュール `:app` へのフック実装 → Gradle ビルド検証 → Android エミュレータでの arm64 起動 & DexKit 動的解決テスト → PR 作成まで自動で行います。
- **全アプリ統合の単一モジュール (`:app`)**: すべての対象アプリは 1 つの LSPosed モジュール APK（`dev.tqmane.apkanaly` / `ApkAnalyModule`）にバンドルされます。アプリ別のフック実装は `app/src/main/java/dev/tqmane/apkanaly/apps/<segment>/` に分離され、`AppHookRegistry` と `META-INF/xposed/scope.list` で自動統合されます。アプリごとのメタデータ・プロンプト・解析進捗は `apps/<app-slug>/` に保存されます。
- **ビルド & arm64 Android エミュレータ CI (`Build & Test LSPosed Module`)**: 単一モジュール `:app` のビルド・lint・単体テストに加え、`ubuntu-24.04` (KVM) 上で `google_apis;x86_64`（`libndk_translation` による `arm64-v8a` 実行環境）の Android 15 エミュレータを起動し、`arm64-v8a` 専用ビルドでのネイティブ `libdexkit.so` ロード・`DexKitBridge` 動的解決・対象 arm64 APK のインストール/起動スモークテストを実行します。
- **Google Play 更新通知・自動対応 (`Google Play updates`)**: 6 時間ごとに `apps/*/app.json` の登録アプリを Google Play と比較し、新バージョンを検知すると Issue を作成して解析ワークフローを自動起動します。完了すると統合モジュールの更新 PR が作られ、Issue がリンクされます。
- **最大 6 時間実行・中断耐性・自動継続**: ジョブは最大 6 時間（`timeout-minutes: 360`）で、AI 実行中は 60 秒ごとに進捗を `analyze/<slug>/v<version>` ブランチへ自動コミット・push します。未完了の場合は同じブランチの進捗から次の run を自動 dispatch（既定は最大 8 回）し、1 時間ごとのフォールバック監視でも中断ブランチを再開します。

## 必須ルール

生成・統合される LSPosed モジュールには以下を必ず適用し、`scripts/validate_app.py`・Gradle・エミュレータ CI で検証します。

1. **単一モジュール `:app` 統合**
   - `apps/<slug>/build.gradle.kts` のようなアプリ別モジュール分割は禁止し、全アプリのハンドラを `:app`（`AppHookHandler` / `AppHookRegistry`）へ集約する
2. **libxposed API 102 必須**
   - `compileOnly("io.github.libxposed:api:102.0.0")`
   - `META-INF/xposed/module.prop` に `minApiVersion=102` / `targetApiVersion=102` / `staticScope=true`
3. **DexKit 必須 & エミュレータ検証**
   - `implementation("org.luckypray:dexkit:2.3.0")`
   - 各アプリのハンドラパッケージで `org.luckypray.dexkit.DexKitBridge` を使って難読化クラス・メソッド・フィールドを実行時に動的解決し、`verifyDexKitResolution(DexKitBridge)` でエミュレータ上の対象 APK に対する解決成否を検証する
4. **難読化クラスの直接フック禁止**
   - `Class.forName("a.b.c")` や文字列リテラルでの難読化名の直書きフックを禁止
   - DexKit と安定した文字列・シグネチャ・構造的特徴から解決したハンドルをフックする

## 使い方: 手動で APK を解析する

GitHub Actions の **Analyze APK** を `Run workflow` で実行します。

| 入力 | 必須 | 説明 |
| --- | --- | --- |
| `prompt` | ✅ | モジュールで実現したい内容の指示プロンプト |
| `target` | ✅ | `https://play.google.com/store/apps/details?id=...` またはパッケージ名 |
| `app_name` | | `apps/<app_name>` の識別スラグを明示指定（省略時は Play タイトルから生成） |
| `target_version` | | 対象バージョン（Google Play 更新の自動対応用。省略時は取得 APK のバージョンを使用） |
| `issue_number` | | 関連 Issue 番号（自動対応時に PR へ `Closes #...` を付与） |
| `attempt` / `max_attempts` | | 自動継続の試行回数（既定 `1` / 最大 `8`） |
| `reset_progress` | | 既存の解析ブランチを無視して最初からやり直す |
| `run_emulator_test` | | ビルド後に Android エミュレータで arm64 APK と DexKit 解決を検証する（既定 `true`） |

処理の流れ:

1. `scripts/prepare_target.py` が URL / パッケージ名を正規化し、Play のタイトル・バージョンを取得
2. `apkeep` で Google Play から arm64 APK / Split APK を取得し、`jadx` でデコンパイル、`classes*.dex` を `/tmp/apk_analy` に展開
3. 取得 APK の package / versionName / versionCode / 証明書を検証し、`analyze/<slug>/v<version>` ブランチを用意（既存ブランチがあれば自動で再開）
4. `scripts/scaffold_app.py` が `:app` 内に `AppHookHandler` スキャフォールドを追加し、`AppHookRegistry.java`・`scope.list`・`apps/<slug>/` メタデータを更新
5. CoralBricks (Codex Action) のエージェントが APK を解析して `:app` 内の対象ハンドラを実装
6. `validate_app.py` と `:app:assembleDebug` / `lintDebug` / `testDebugUnitTest` でビルド検証し、続けて Android エミュレータ（`arm64-v8a` 対応）上で対象 APK のインストール・起動と `ApkAnalyEmulatorTest` を実行
7. 完了なら PR を作成・更新。未完了・タイムアウトなら次の `attempt` を自動 dispatch

## ディレクトリ構成

```text
app/
  build.gradle.kts             # 全アプリ統合の単一 Android / LSPosed モジュール
  src/main/
    java/dev/tqmane/apkanaly/
      ApkAnalyModule.java      # 単一 XposedModule エントリポイント
      AppHookHandler.java      # アプリ別ハンドラインターフェース
      AppHookRegistry.java     # 登録ハンドラ一覧（自動同期）
      common/DexKitLoader.java # 共通 libdexkit ローダー & ブリッジ生成
      apps/<segment>/...       # アプリごとのフック・DexKit リゾルバ実装
    resources/META-INF/xposed/ # module.prop / java_init.list / scope.list
  src/test/...                 # JVM 単体テスト
  src/androidTest/...          # Android エミュレータ (arm64) Instrumented テスト
apps/
  <app-slug>/
    app.json                   # アプリ名・package・最新解析バージョン・プロンプト・handler_class
    README.md                  # アプリ別メモ
    analysis/                  # input.json / state.json / progress.json / run-log.md / summary.md / DONE
scripts/
  emulator_test.sh             # エミュレータ上の arm64 ABI・対象 APK・DexKit 統合検証スクリプト
  scaffold_app.py              # 単一モジュールへのハンドラ追加 & scope.list / Registry 同期
  validate_app.py              # 単一モジュール・API 102・DexKit・バイナリ混入チェック
  ...                          # Play 解析・APK 取得・継続 dispatch 等
tests/                         # scripts のオフライン単体テスト
.github/workflows/
  analyze.yml                  # 手動解析 + エミュレータ検証 + 自動継続 + PR 作成
  build.yml                    # 単一モジュールビルド + arm64 Android エミュレータテスト
  play-update-check.yml        # Google Play 更新監視 + 自動対応
  resume-incomplete.yml        # 中断した解析ブランチのフォールバック再開
.github/prompts/analyze-app.md
```

### ローカルでのビルド・検証

```sh
# 単一モジュール全体をビルド・lint・単体テスト
./gradlew --no-daemon :app:assembleDebug :app:lintDebug :app:testDebugUnitTest

# arm64-v8a 専用テスト APK + Instrumented テスト APK をビルド
./gradlew --no-daemon -Parm64Only=true :app:assembleDebug :app:assembleDebugAndroidTest

# 必須ルール検証（全体 / 特定アプリ）
python3 scripts/validate_app.py
python3 scripts/validate_app.py apps/<slug>

# ヘルパーのテスト
python3 -m unittest discover -s tests -v
```

## 必要な Secrets / Variables

Repository Settings → Secrets and variables → Actions:

| 名前 | 種別 | 用途 |
| --- | --- | --- |
| `CORALBRICKS_API_KEY` | Secret | 解析エージェント (Codex Action / CoralBricks) |
| `GPLAY_EMAIL` | Secret | `apkeep` の Google Play アカウント |
| `GPLAY_AAS_TOKEN` | Secret | `apkeep` の AAS token |
| `CORALBRICKS_MODEL` | Variable（任意） | 既定 `deepseek-v4.1-flash-abliterated-value` |
| `CORALBRICKS_EFFORT` | Variable（任意） | 既定 `max` |

また、GitHub Actions が PR を作成できるよう **Allow GitHub Actions to create and approve pull requests** を有効にしてください。
