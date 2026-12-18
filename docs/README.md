# ドキュメント索引

Soundcore Switch の設計・調査・検証の記録。

## 読む順序

初めて読む場合は、この順で追うと全体像がつかめる。

| # | ドキュメント | 内容 |
|---|---|---|
| 1 | [SPEC.md](./SPEC.md) | 何を作るか（要件・スコープ・UX原則） |
| 2 | [RESEARCH.md](./RESEARCH.md) | なぜ作れるのか（プロトコル解読の記録） |
| 3 | [SUPPORT_MATRIX.md](./SUPPORT_MATRIX.md) | どの機種で動くか |
| 4 | [VERIFICATION_ANDROID.md](./VERIFICATION_ANDROID.md) | Android 実機で何を確認したか |
| 5 | [VERIFICATION_A40.md](./VERIFICATION_A40.md) | Space A40 で何が分かったか |
| 6 | [MEASUREMENT.md](./MEASUREMENT.md) | 速いのか、異常系は大丈夫か |

## ドキュメントの役割

各ドキュメントの守備範囲を明確にしておく。内容が重複したら、正となる場所を決めて他は参照する。

| ドキュメント | 役割 | 更新のきっかけ |
|---|---|---|
| [SPEC.md](./SPEC.md) | **要件の正**。機能要件・非機能要件・スコープ | 仕様を変えるとき |
| [RESEARCH.md](./RESEARCH.md) | **プロトコルの正**。コマンド体系・パケット形式・実測ログ | 新しいコマンドを解読したとき |
| [SUPPORT_MATRIX.md](./SUPPORT_MATRIX.md) | **機種対応の正**。`ModelCatalog` と必ず一致させる | 機種を追加・昇格するとき |
| [VERIFICATION_ANDROID.md](./VERIFICATION_ANDROID.md) | Android 実機での検証記録と、そこで直した不具合 | Android 実機で検証したとき |
| [VERIFICATION_A40.md](./VERIFICATION_A40.md) | Space A40 固有の知見（応答と実効果の食い違い等） | A40 で検証したとき |
| [MEASUREMENT.md](./MEASUREMENT.md) | 計測値・異常系テスト・ログの安全性 | 計測したとき |
| [PROTECTION_AND_FAVORITES.md](./PROTECTION_AND_FAVORITES.md) | 接続先の保護とお気に入り（誤切断の防止） | 保護・お気に入りを変えるとき |
| [AUTO_SWITCH.md](./AUTO_SWITCH.md) | 接続先の優先順位と自動切り替え（安全側の条件・ループ防止） | 自動制御を変えるとき |
| [CONNECT_DISCONNECT.md](./CONNECT_DISCONNECT.md) | 接続先ごとの接続・切断（チェック操作と確認の考え方） | 行の操作を変えるとき |
| [HOTKEYS.md](./HOTKEYS.md) | グローバルホットキー（Windows のみ） | ショートカットを変えるとき |
| [FRESHNESS_INVESTIGATION.md](./FRESHNESS_INVESTIGATION.md) | 「最新が反映されない」不具合の調査記録 | 状態更新の経路を変えるとき |
| [SWITCH_STABILITY.md](./SWITCH_STABILITY.md) | 切り替えが不安定な問題の調査記録 | 待ち時間・再試行を変えるとき |
| [SWITCH_DROP_INVESTIGATION.md](./SWITCH_DROP_INVESTIGATION.md) | 切り替え直後に切断される現象の実機調査 | 接続が続かない報告を受けたとき |
| [UI_USABILITY.md](./UI_USABILITY.md) | 画面の使い勝手（イヤホン選択・失敗時の案内） | 画面構成を変えるとき |
| [ADDING_MODELS.md](./ADDING_MODELS.md) | 対応機種の追加手順と検証チェックリスト | 機種を追加するとき |
| [RELEASE.md](./RELEASE.md) | 署名・バージョン・配布手順 | リリースするとき |
| [LEGAL_REVIEW.md](./LEGAL_REVIEW.md) | 規約・商標・ライセンスの確認状況 | 公開を判断するとき |
| [QUICK_ACCESS.md](./QUICK_ACCESS.md) | クイック設定タイルとシステムトレイ | 常駐機能を変えるとき |
| [WIDGET_AND_TILE.md](./WIDGET_AND_TILE.md) | Android のホーム画面ウィジェットとタイル（最終状態の表示・行タップ） | ウィジェット／タイルを変えるとき |
| [CLI.md](./CLI.md) | Windows の CLI（接続先指定・JSON・終了コード・排他） | CLI を変えるとき |
| [BENCHMARK.md](./BENCHMARK.md) | 切り替えの成功率・所要時間・内訳の実測（`scripts/benchmark-switch.ps1`） | 待ち時間・測定方法を変えるとき |
| [DEVICE_WARDEN.md](./DEVICE_WARDEN.md) | 実機のリース運用（heartbeat の落とし穴） | 実機運用を変えるとき |
| [technical-article-ja.md](./technical-article-ja.md) | 技術記事の草案（プロトコル、状態判定、セッション、制約） | 記事を更新するとき |
| [technical-article-review-questions.md](./technical-article-review-questions.md) | 記事内容の理解確認用メモ（開発者向け） | 記事の内容を変えるとき |

## コードとの対応

ドキュメントとコードが食い違ったら、**コードを正**としてドキュメントを直す。
ただし機種対応だけは例外で、`ModelCatalog` と `SUPPORT_MATRIX.md` を同時に更新する。

| ドキュメントの記述 | 対応するコード |
|---|---|
| プロトコルのコマンド・パケット形式 | `core/.../protocol/SoundcoreProtocol.kt` |
| 機種ごとの対応レベル | `core/.../domain/model/ModelCatalog.kt` |
| 切り替えの手順（切断→接続→確認） | `core/.../adapter/SoundcoreMultipointAdapter.kt` |
| 成功の確定条件 | `core/.../domain/usecase/SwitchTargetUseCase.kt` |
| 失敗理由の文言 | `core/.../presentation/FailureMessages.kt` |

## 未確認事項の集約

各ドキュメントの末尾に「未確認点」を置いている。現時点で残っているものは次のとおり。

| 項目 | 記録場所 |
|---|---|
| Space A40 の `dualEnabledOffset`（状態 body の有効フラグ位置） | [VERIFICATION_A40.md](./VERIFICATION_A40.md) §6 |
| DESKTOP-A の切断が拒否される理由 | [VERIFICATION_A40.md](./VERIFICATION_A40.md) §6 |
| 他メーカー端末でのプロファイル API の挙動 | [VERIFICATION_ANDROID.md](./VERIFICATION_ANDROID.md) §6 |
| 3台以上の同時接続に対応する機種での挙動 | [SUPPORT_MATRIX.md](./SUPPORT_MATRIX.md) |
| 実機での起動時間・タップ数の計測 | [MEASUREMENT.md](./MEASUREMENT.md) §7.4 |
| Android ウィジェット／タイルの実機動作（追加・行タップ・サブタイトル） | [WIDGET_AND_TILE.md](./WIDGET_AND_TILE.md) 未確認点 |


