# Windows の CLI（Issue #57）

画面を開かずに接続先を切り替えるためのコマンドライン。スクリプト・生成 AI・ランチャーから呼ぶ。

- 対象: Windows 版のみ（Android 版は今後の Issue #54 で別の入り口を用意する）
- 画面・トレイ（常駐アプリ）と同じユースケースを使う。保護設定・最新状態の確認・
  「取得不可と0件の区別」を画面と同じ意味で扱う
- イヤホンとは RFCOMM の接続を共有する。画面と CLI が同時に操作しないよう、
  `%APPDATA%\SoundcoreSwitch\switch.lock` でプロセスをまたいだ排他を取る

## ビルド

```powershell
.\scripts\gradle.ps1 :desktop:cliJar
# desktop\build\cli\soundcore-switch-cli.jar
```

Java 21 以降の JRE があれば、インストール済みアプリが無くても単体で動く
（実行時依存をすべて同梱した jar）。

ラッパー（パスを覚えずに済む）:

```powershell
.\scripts\soundcore-switch-cli.ps1 list
```

## 使い方

```powershell
# イヤホンと接続先の一覧
soundcore-switch-cli list

# 接続先 2 番へ切り替え（イヤホンが1台だけなら --earbuds は省略できる）
soundcore-switch-cli switch --target 2

# イヤホンを名前で指定
soundcore-switch-cli switch --earbuds "Space A40" --target "Pixel"

# 何をするかだけ表示する（イヤホンへは送らない）
soundcore-switch-cli switch --target 2 --dry-run

# 状態だけ（選択中のイヤホン）
soundcore-switch-cli status
```

`switch` は成功時に所要時間も出します（例: `切り替えました: Pixel 10a（1234ms）`）。
待ち時間の内訳は `%APPDATA%\SoundcoreSwitch\adapter.log` の `切り替え所要 …` に出ます。

### 接続先の指定

| 指定 | 一致のしかた |
|---|---|
| 番号 | `list` が出す 1 始まりの番号 |
| MAC | OS の表記（`F4:28:9D:C5:FB:90`）でも一覧の表記（`90:FB:C5:9D:28:F4`）でもよい。バイト順の違いは吸収する |
| 名前 | 大文字小文字を区別しない部分一致 |

名前はイヤホンが報告する表示名に対する部分一致なので、同名の端末が複数ある場合は
番号か MAC を使う。見つからないときは候補を標準エラーへ出す。

### オプション

| オプション | 意味 |
|---|---|
| `--earbuds <指定>` | 操作するイヤホン。省略時は前回選んだイヤホン、それも無ければ1台だけのときに自動で選ぶ |
| `--dry-run` | 対象の解決まで行い、イヤホンへは送らない |
| `--timeout <秒>` | 切り替え全体の上限。既定 60 秒 |
| `--json` | 標準出力を JSON にする |

## 終了コード

| コード | 意味 |
|---|---|
| 0 | 成功（切り替えは「接続中を確認できた」場合のみ） |
| 1 | 想定外の失敗（詳細は出さない） |
| 2 | 切り替え失敗（Bluetooth オフ・未接続・未対応・保護で切断できない等） |
| 3 | 引数エラー |
| 4 | タイムアウト |
| 5 | イヤホン・接続先が見つからない |
| 75 | 他の操作（画面・別の CLI）が実行中（排他で取得できず） |

## JSON 出力

`list --json`:

```json
{"command":"list","ok":true,"items":[
  {"index":1,
   "earbuds":{"name":"Soundcore Space A40","model":"Space A40","support":"supported","connection":"connected"},
   "targets":[
     {"id":"90:FB:C5:9D:28:F4","name":"DELLTOWER","status":"connected","thisDevice":true},
     {"id":"74:97:79:B8:0C:A4","name":"Pixel 10a","status":"disconnected","thisDevice":false}
   ]}
]}
```

接続先を取得できなかった場合は `targets` が空で `targetsError` に理由コードが入る
（`target_list_unavailable` など）。**空配列を「接続先が無い」と解釈しないこと**
（画面と同じ扱い）。`switch --json` は成功時に `elapsedMs` と実際に接続中になった
`target` を返し、失敗時は `error` / `title` / `detail` を返す。

## 排他と競合

- 画面（常駐アプリ）と CLI は同じロックファイルを使う。どちらかが操作中なら、
  もう一方は待たずに「実行中」（終了コード 75 / `FailureReason.Busy`）で返る
- 画面が一覧を表示しているだけでは排他を取らない。実際の読み書きの間だけ取る
- ロックファイルを作れない環境では、同じプロセス内の排他だけで続行する

## プライバシー

- 標準出力・標準エラーに MAC アドレスは出さない（`list` の一覧はイヤホン側の接続先
  識別子を出す。これは画面で「接続先を名前で選ぶ」ためのもので、端末の Bluetooth
  アドレスとは別物）
- 例外メッセージをそのまま出さない。表示文言は `FailureReason` から組み立てる

## 未確認・制約

- **実機での `switch` は未確認（2026-12-09）。** 検証時、手元のイヤホンが切断状態
  （3台とも `切断中`）で、接続先一覧を取得できなかった。`list` / `status` / JSON /
  終了コード / 引数解決は実機で確認済み。`switch` の経路は画面と同じ
  ユースケースを通るが、CLI からの実切り替えは確認できていない
- 画面と CLI の**別プロセス間**の排他は単体テスト（同一プロセス内の衝突）で確認した
  範囲まで。画面起動中の CLI 実行による 75 の実測は未実施
- 標準出力の文字コードは、パイプ・リダイレクト時は UTF-8、対話コンソールでは
  Windows のコードページに従う。`chcp 65001` を併用すると安全
- **接続の使い回しによる短縮幅は未測定（2026-12-09）。** 1回の切り替えで RFCOMM を
  1本のまま使う実装（Windows のみ）はユニットテストで確認したが、検証時にイヤホンが
  切断状態で実機の接続自体が成立しなかった。イヤホンを接続した状態で `list` を実行し、
  `adapter.log` に `接続を使い回す` が出ることと `一覧取得 所要=` の値で確認する
