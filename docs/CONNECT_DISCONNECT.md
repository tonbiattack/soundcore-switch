# 接続先ごとの接続・切断

一覧の各行の**チェック**で、その接続先を接続・切断する。純正 soundcore アプリの
マルチポイント画面と同じ操作感にしている（[Issue #68](https://github.com/tonbiattack/soundcore-switch/issues/68)）。

## 操作

| 行の状態 | チェックを押すと |
|---|---|
| 接続中 | その接続先を切断する（`DISCONNECT_DEVICE`） |
| 切断中 | その接続先へ切り替える（空きが無ければ優先順位の低い端末を切る） |
| 不明 | 接続扱いで切り替える（状態が分からないため、既に接続中ならイヤホンが吸収する） |

- 補助操作（優先順位 ↑↓・お気に入り・保護）は行の2段目に置いた。
  1段目は名前とチェックだけにして、一覧を読み取りやすくする。
- 自分の端末（「この端末」バッジ）の行も同じ操作で扱える。

## 成功の判定

**応答の有無で成否を決めない**（既存の方針と同じ）。

切断は「送れたこと」と「切れたこと」を分けて扱う。

1. 前提条件（対応機種・Bluetooth・イヤホン接続）を確認する。満たさなければ送らない。
2. `DISCONNECT_DEVICE` を送り、切断の確認応答を待つ。
3. 一覧を**取り直して**、対象が「切断中」になっていれば成功。
   - 一覧が取得できない場合（自分自身を切った直後など）は、要求の結果を採用する
   - まだ接続中なら `DisconnectUnconfirmed` として**失敗**にする
   - 一覧に対象が無ければ `TargetNotFound` として失敗にする

「切断したつもり」で成功と表示すると、次に接続先を切り替えたときに
意図しない端末が切られる。状態を取り直して確認する。

## 実装

| 層 | 場所 |
|---|---|
| プロトコル | `MultipointAdapter.disconnect`（既定実装は `UnsupportedModel`） |
| 機種アダプタ | `SoundcoreMultipointAdapter.disconnect`（`DISCONNECT_DEVICE` + `awaitDisconnected`） |
| ユースケース | `DisconnectTargetUseCase`（前提条件 + 再取得での裏付け） |
| 画面 | `AppViewModel.setTargetConnected` / 各プラットフォームの行 UI（`Switch`） |

## 検証

- `:core:test` に次を追加した。
  - `DisconnectTargetUseCaseTest`: 確認できたときだけ成功、まだ接続中なら失敗、対象が無ければ失敗、
    一覧が取れなければ要求の結果を採用、前提条件では送らない
  - `AppViewModelDisconnectTest`: チェックを外すと `Disconnected`、確認できなければ `Failed`、
    チェックを入れると `Succeeded`
- 実機での確認は、イヤホンが接続されている必要がある。未確認の場合はここに理由を書く。
