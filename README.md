# apk_analy

Google Play の APK を GitHub Actions 上でダウンロード・解析し、アプリごとの LSPosed (libxposed) モジュールを自動生成・更新するリポジトリです。

## できること

- **手動解析 (`Analyze APK`)**: プロンプト（実装指示）と Google Play URL またはパッケージ名を入力すると、APK 取得 → jadx/DEX 解析 → LSPosed モジュール実装 → ビルド検証 → PR 作成まで自動で行います。
- **アプリ別ディレクトリ**: 解析結果は `apps/<app-slug>/` に保存されます。アプリ名からディレクトリ名を自動生成し、`app_name` 入力で上書きもできます。
- **アプリ別ビルド CI (`Build LSPosed Modules`)**: `apps/*` を自動検出し、アプリごとに matrix で Debug APK と lint をビルドします。手動実行時は `app` で 1 アプリだけビルド可能です。
- **Google Play 更新通知・自動対応 (`Google Play updates`)**: 6 時間ごとに `apps/*/app.json` の登録アプリを Google Play と比較し、新バージョンを検知すると Issue を作成して解析ワークフローを自動起動します。完了すると更新 PR が作られ、Issue がリンクされます。
- **最大 6 時間実行・中断耐性・自動継続**: ジョブは最大 6 時間（`timeout-minutes: 360`）で、AI 実行中は 60 秒ごとに進捗を `analyze/<slug>/v<version>` ブランチへ自動コミット・push します。5.5 時間で打ち切られた場合や未完了の場合は、同じブランチの進捗から次の run を自動 dispatch します（既定は最大 8 回）。さらに 1 時間ごとのフォールバック監視でも、中断されて残った未完了ブランチを再開します。

## 必須ルール

生成される LSPosed モジュールには以下を必ず適用し、`scripts/validate_app.py` と CI で検証します。

1. **libxposed API 102 必須**
   - `compileOnly("io.github.libxposed:api:102.0.0")`
   - `META-INF/xposed/module.prop` に `minApiVersion=102` / `targetApiVersion=102` / `staticScope=true`
2. **DexKit 必須**
   - `implementation("org.luckypray:dexkit:2.3.0")`
   - `org.luckypray.dexkit.DexKitBridge` を使って難読化クラス・メソッド・フィールドを実行時に動的解決する
3. **難読化クラスの直接フック禁止**
   - `Class.forName("a.b.c")` や文字列リテラルでの難読化名の直書きフックを禁止
   - DexKit と安定した文字列・シグネチャ・構造的特徴から解決したハンドルをフックする

## 使い方: 手動で APK を解析する

GitHub Actions の **Analyze APK** を `Run workflow` で実行します。

| 入力 | 必須 | 説明 |
| --- | --- | --- |
| `prompt` | ✅ | モジュールで実現したい内容の指示プロンプト |
| `target` | ✅ | `https://play.google.com/store/apps/details?id=...` またはパッケージ名 |
| `app_name` | | `apps/<app_name>` のディレクトリ名を明示指定（省略時は Play タイトルから生成） |
| `target_version` | | 対象バージョン（Google Play 更新の自動対応用。省略時は取得 APK のバージョンを使用） |
| `issue_number` | | 関連 Issue 番号（自動対応時に PR へ `Closes #...` を付与） |
| `attempt` / `max_attempts` | | 自動継続の試行回数（既定 `1` / 最大 `8`） |
| `reset_progress` | | 既存の解析ブランチを無視して最初からやり直す |

処理の流れ:

1. `scripts/prepare_target.py` が URL / パッケージ名を正規化し、Play のタイトル・バージョンを取得
2. `apkeep` で Google Play から APK を取得し、`jadx` でデコンパイル、`classes*.dex` と Split APK を `/tmp/apk_analy` に展開
3. 取得 APK の package / versionName / versionCode / 証明書を検証し、`analyze/<slug>/v<version>` ブランチを用意（既存ブランチがあれば自動で再開）
4. `apps/<slug>/` に API 102 + DexKit の最小モジュールと `app.json` / `analysis/` を生成
5. CoralBricks (Codex Action) のエージェントが APK を解析してモジュールを実装
6. `validate_app.py` と `:apps:<slug>:assembleDebug` / `lintDebug` で検証
7. 完了なら PR を作成・更新。未完了・タイムアウトなら次の `attempt` を自動 dispatch

## ディレクトリ構成

```text
apps/
  <app-slug>/
    app.json                 # アプリ名・package・最新解析バージョン・プロンプト
    build.gradle.kts         # アプリ単体の Android モジュール
    src/main/...             # LSPosed モジュール本体
    analysis/
      input.json             # この run の入力スナップショット
      state.json             # status / attempt / 再開情報
      progress.json          # エージェントの逐次進捗（コンテキスト圧縮対策）
      run-log.md             # 試行履歴
      summary.md / DONE      # 完了時のみ
scripts/                     # Play 解析・APK 取得・検証・継続 dispatch 等
tests/                       # scripts のオフライン単体テスト
.github/workflows/
  analyze.yml                # 手動解析 + 自動継続 + PR 作成
  build.yml                  # アプリ別 matrix ビルド
  play-update-check.yml      # Google Play 更新監視 + 自動対応
  resume-incomplete.yml      # 中断した解析ブランチのフォールバック再開
.github/prompts/analyze-app.md
```

### ローカルでのビルド

```sh
# 1 アプリをビルド
./gradlew --no-daemon :apps:<slug>:assembleDebug :apps:<slug>:lintDebug

# 必須ルール検証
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

## 更新監視の仕組み

- `play-update-check.yml` は 6 時間ごと（毎時 17 分）に `apps/*/app.json` を走査し、Play の最新バージョンと比較します。
- 新バージョンがあれば `<!-- apk-analy-google-play:<package>:<version> -->` マーカー付きの Issue を 1 バージョン 1 回だけ作成します（既存 Issue と PR はページングして重複確認）。
- 新規 Issue 作成時のみ、保存済みの `prompt` と `play_url` を引き継いで `analyze.yml` を自動実行します。
- 完了 PR は `Closes #<issue>` を含み、マージ後に `app.json` のバージョンが更新されます。

## 6 時間上限と自動継続の詳細

- ジョブ全体: `timeout-minutes: 360`（GitHub Actions の上限）
- エージェント step: `timeout-minutes: 330`（検証・PR・次 run dispatch の時間を確保）
- 進捗保全: `scripts/checkpoint_loop.sh` が 60 秒ごとに `git add -A` → commit → 作業ブランチへ push
- 未完了判定: `analysis/DONE` が存在し、かつ検証ビルドが成功した場合のみ完了
- 自動継続: `scripts/finalize_run.py` が `workflow_dispatch` API で次の attempt を起動。上限到達時は Issue にコメント
- フォールバック: `resume-incomplete.yml` が 1 時間ごとに `analyze/*` ブランチの `state.json` を確認し、実行中 run が無く古い未完了ブランチを再開
