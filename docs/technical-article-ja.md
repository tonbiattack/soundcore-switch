# Soundcoreのマルチポイント制御をAndroidとWindowsで共通実装する

## はじめに

Soundcoreのイヤホンは、純正アプリからマルチポイントの接続先を切り替えられます。同じ操作をWindowsのトレイやAndroidのウィジェットから実行できれば、接続先を切り替えるためにアプリを開いて何度もタップする必要がなくなります。

この記事では、非公式ツールsoundcore-switchで実装した次の内容を説明します。

- AndroidとWindowsで共通利用するプロトコル処理
- RFCOMMのストリームからフレームと接続先一覧を組み立てる方法
- 送信応答の有無ではなく、状態の再取得で成否を判定する処理
- 接続を使い回すときに、遅れて届いた応答を取り違えない工夫

実機で動作を確認したのはSoundcore Liberty 4 NCとSpace A40です。プロトコルはメーカーの公開仕様ではなく、実機の応答を解析して得たものです。ほかの機種やファームウェアでも同じコマンドが動く保証はありません。

## 共通コアとプラットフォーム依存を分ける

soundcore-switchはAndroidアプリとWindowsアプリを別々に作っていますが、プロトコル処理は`:core`モジュールにまとめています。`:core`はAndroid APIに依存しない純粋なKotlinで、パケットの生成・解析、接続先一覧の組み立て、切り替え判断を持ちます。

| モジュール | 主な責務 |
|---|---|
| `core` | プロトコル、ドメイン、ユースケース、接続先の状態判定 |
| `app` | AndroidのBluetoothSocket、Compose UI、ウィジェット、タイル |
| `desktop` | WindowsのWinsock RFCOMM、Compose Desktop、トレイ、CLI |

```mermaid
flowchart LR
    UI["Android UI / Windows UI / CLI"] --> UC["ユースケース<br/>一覧確認・切り替え・切断"]
    UC --> AD["マルチポイントアダプタ"]
    AD --> PR["プロトコル<br/>パケット解析・一覧組み立て"]
    AD --> TR["トランスポート境界"]
    TR --> A["Android: BluetoothSocket"]
    TR --> W["Windows: Winsock AF_BTH"]
```

接続先一覧の取得や切り替えは、`core`のアダプタがトランスポートを呼び出す形です。Androidは[AndroidRfcommSession.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/app/src/main/java/com/tonbiattack/soundcoreswitch/platform/AndroidRfcommSession.kt#L31-L154)で`BluetoothSocket`を扱い、Windowsは[SoundcoreRfcommTransport.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/desktop/src/main/kotlin/com/tonbiattack/soundcoreswitch/desktop/platform/SoundcoreRfcommTransport.kt#L83-L128)でJNAからWinsockの`AF_BTH`を呼び出します。

イヤホンへ接続するときは、標準のSPP UUIDではなくベンダー固有のUUIDを使います。UUIDは共通の前置き`0cf12d31-fac3-4553-bd80-d6832e7b`に機種コード4桁を付けた形です。たとえばLiberty 4 NCは`...e7b3947`になります。標準SPP UUIDへ接続すると別のプロトコルが返り、目的のコマンドは使えません。

UUIDの組み立ては[SoundcoreUuids.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/core/src/main/kotlin/com/tonbiattack/soundcoreswitch/protocol/SoundcoreUuids.kt#L16-L34)にあります。機種コードを機種定義と二重管理しないようにし、未登録の機種は切り替え処理へ進まない形にしています。

## フレーム境界はストリームから決め、一覧の完全性を型で区別する

RFCOMMはバイトストリームなので、送信側が1つのパケットとして書き出しても、受信側では途中で切れたり、複数のパケットがまとまって届いたりします。まず、受信バッファからフレームの境界を復元する必要があります。

ホストからデバイスへのヘッダは`08 EE 00 00 00`、デバイスからホストへのヘッダは`09 FF 00 00 01`です。ヘッダの後ろに2バイトのコマンド、2バイトの長さ、ボディ、1バイトのチェックサムが続きます。長さはヘッダ9バイト・ボディ・チェックサム1バイトの合計で、リトルエンディアンです。

`SoundcoreProtocol.extractFrames()`は、バッファ内で受信ヘッダを探し、長さが揃っていてチェックサムが合うフレームだけを返します。チェックサムが合わない場合は1バイト進めてヘッダを探し直します。長さがまだ届いていない場合は、それ以上読まずに次の受信を待ちます。

実装は[SoundcoreProtocol.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/core/src/main/kotlin/com/tonbiattack/soundcoreswitch/protocol/SoundcoreProtocol.kt#L106-L138)にあります。ヘッダ検索、長さの検証、チェックサム検証を1か所にまとめることで、プラットフォーム側はソケットの読み書きだけを担当できます。

次に問題になるのが、接続先一覧が複数パケットに分割されることです。一覧のボディ先頭2バイトは「総パケット数」と「このパケットの番号」です。アプリは受信した断片を[DeviceListAssembler](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/core/src/main/kotlin/com/tonbiattack/soundcoreswitch/protocol/DeviceListSnapshot.kt#L54-L125)で1つの一覧へ組み立てます。

組み立て時には、次の整合性を検査しています。

- すべてのパケットで総パケット数が一致するか
- パケット番号が1から総数の範囲に収まっているか
- 欠番がないか
- 同じ番号のパケットが内容の異なるものになっていないか
- 同じMACアドレスが複数のパケットに重複していないか

同じ番号のパケットが同じ内容で複数届く場合は、同じ一覧の再送とみなして1つに畳みます。反対に、同じ番号なのに内容が異なる場合は、どの時点の状態か判断できません。そのため不完全な一覧として扱います。

```kotlin
// 同じパケット番号の重複を畳む。内容が1種類なら再送、複数種類なら判断不能とする
val deduped = inRange.groupBy { it.index }.mapValues { (_, group) -> group.distinct() }
if (deduped.any { (_, group) -> group.size > 1 }) {
    return DeviceListSnapshot(
        devices = emptyList(),
        isComplete = false,
        expectedTotal = total,
        receivedCount = chunks.size,
    )
}
```

一覧が不完全なとき、`DeviceListSnapshot.isComplete`は`false`になります。画面の一覧取得では不完全な結果を「取得不可」として扱い、切り替え判断には`completeOrNull()`で完全な一覧だけを渡します。部分取得をそのまま「接続しているのはこれだけ」と扱うと、実際に接続中の端末を切り替えの対象から外したり、誤った端末を切断候補にしたりする危険があるためです。

接続を使い回すようになると、前の応答が遅れて届き、8パケットの一覧が16パケット分届くことがありました。内容が同一の重複を畳む処理は、この実測にもとづいています。重複をすべて受け入れるのではなく、内容が一致するときだけ畳む点が重要です。

## 送信応答ではなく、取り直した状態で成否を決める

最初に実機で分かったのは、コマンドの応答の有無と、実際に接続先がどうなったかが一致しないことでした。

| 操作 | 応答 | 実際の結果 |
|---|---|---|
| 接続先Aの切断 | あり | 成功 |
| 接続先Bの切断 | なし | 失敗（拒否） |
| 接続先への接続 | なし | 成功 |

このためsoundcore-switchでは、接続や切断のコマンドを送っただけでは成功を返しません。コマンド後の状態を取得し直し、対象の接続状態が期待どおりになったかで判定します。判定の詳細は[docs/RESEARCH.md](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/docs/RESEARCH.md#L25-L36)にまとめています。

切り替えでは、次の順に処理します。

1. 対応機種、Bluetoothの状態、イヤホンとの接続状態を確認する。
2. 完全な接続先一覧を取得し、対象がいることと現在の接続状態を確認する。
3. 対象がまだ接続中でなければ、接続コマンドを送る前に接続枠を空ける。
4. 接続コマンドを送り、一覧を複数回取得して対象が接続中になるまで待つ。
5. 落ち着くまで待ち、そのあと対象が接続中を維持しているかを確かめる。

接続上限は実機で確認した範囲では2台です。すでに2台接続中で、対象が未接続なら、先に1台を切断しなければ接続コマンドは効きません。切断対象はMACアドレスで選び、保護された端末と操作元の端末は候補から外します。操作元を特定できない場合も、推測で切断しません。自分自身の接続を切ると、以降の一覧取得もできなくなるためです。

切断対象を選ぶ処理は[SelectDisconnectCandidateUseCase.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/core/src/main/kotlin/com/tonbiattack/soundcoreswitch/domain/usecase/SelectDisconnectCandidateUseCase.kt#L22-L88)、切り替え全体は[SoundcoreMultipointAdapter.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/core/src/main/kotlin/com/tonbiattack/soundcoreswitch/adapter/SoundcoreMultipointAdapter.kt#L162-L402)にあります。

実機の反応を待つときは、固定の長い待機を1回入れるのではなく、短い間隔で状態を取得し直します。切断の確認は最初の1.5秒後、以降は0.4秒間隔で最大10回です。接続の確認は0.2秒後、以降は0.25秒間隔で最大24回です。接続が成立したあとは1秒待って次のコマンドを受け付けられる状態にし、さらに2秒待って接続が維持されているかを確認します。

連続して切り替えると、前の処理が終わる前に次のコマンドを送ってしまうことがありました。その結果、2回目以降が「応答がありませんでした」になります。切り替え後の1秒待機は、この実機症状に対処するためのものです。

接続直後は「接続中」と報告されても、少し経つと切断中へ戻ることがあります。そこで、接続コマンドの成功確認とは別に、待ったあとの維持確認を行います。維持確認で切断中に戻っていれば、成功にはしません。

```kotlin
// 接続が成立しても、落ち着いたあとに切断中へ戻っていないかを確かめる
if (finalTarget.connected) {
    delay(switchSettleMillis)
    val kept = retentionAt(channel, wanted.mac)
    if (kept == false) {
        return@withChannel SwitchResult.Failed(FailureReason.SwitchNotRetained)
    }
    SwitchResult.Confirmed(finalTarget.toTarget(thisDeviceId, thisDeviceName))
}
```

ユースケース層の[SwitchTargetUseCase.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/core/src/main/kotlin/com/tonbiattack/soundcoreswitch/domain/usecase/SwitchTargetUseCase.kt#L28-L115)でも、アダプタの返した結果をそのまま表示しません。独立して一覧を取得し直し、対象がいなければ失敗、取得できて接続中なら成功、取得できたが接続中でなければ失敗とします。ただし、再取得ができない場合はアダプタ側の維持確認結果を採用します。接続を使い回すと一覧が不完全になることがあり、取得できないことをそのまま失敗にすると、実際には切り替わっているのに失敗と表示してしまうためです。

この設計は「独立した再確認」を最優先しつつ、再確認できない場合に備えてアダプタの確認を残しています。確認の二重化は、同じ処理を二度行っているのではありません。アダプタは実機の状態遷移を追い、ユースケースは操作結果としての可否を決める、という責務の違いがあります。

切断側も同じ考え方です。[DisconnectTargetUseCase.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/core/src/main/kotlin/com/tonbiattack/soundcoreswitch/domain/usecase/DisconnectTargetUseCase.kt#L25-L76)では、切断コマンドのあとに一覧を再取得し、対象が切断中になったか確認します。まだ接続中なら`DisconnectUnconfirmed`、一覧から対象が消えていれば`TargetNotFound`として失敗します。一覧が取得できない場合だけ、要求の結果を採用します。利用者が明示的に自分自身の切断を選んだときは、切断直後に一覧が取れなくなるためです。

## 接続を使い回し、遅れて届いた応答を取り違えない

最初は1つのコマンドごとにRFCOMMを開き直していました。しかし接続の確立に時間がかかり、コマンドを複数回送ると一覧取得だけで待ち時間が積み上がります。現在は1回の操作の間だけ接続を使い回します。

| 実装 | 接続の扱い |
|---|---|
| 通常のトランスポート | 1操作の中では同じセッションを使い回す |
| セッションを開けないトランスポート | 従来どおり1コマンド1接続へ戻る |
| Android | `BluetoothSocket`をセッションとして使う |
| Windows | WinsockのRFCOMMソケットをセッションとして使う |

接続を使い回すと、前のコマンドの応答が遅れて次のコマンドの直後に届くことがあります。セッションは受信バッファと「取り出し済みのフレーム数」を持ち越し、バッファ全体を先頭から解析したうえで、すでに処理した件数のフレームを読み飛ばします。

```kotlin
// バッファ全体を解析し、すでに処理したフレームは読み飛ばす
val frames = SoundcoreProtocol.extractFrames(accumulator.toByteArray())
for (frame in frames.drop(processedFrames)) {
    if (expectedCommand == null ||
        SoundcoreProtocol.commandOf(frame) == expectedCommand
    ) {
        received += frame
    }
}
processedFrames = frames.size
```

この形では、応答のコマンドコードを照合して、待っている応答だけを取り出します。前のコマンドの応答が遅れて届いても、新しい取得結果として混ぜないための仕組みです。セッションの仕様は[SoundcoreTransport.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/core/src/main/kotlin/com/tonbiattack/soundcoreswitch/protocol/SoundcoreTransport.kt#L26-L82)、Android側の実装は[AndroidRfcommSession.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/app/src/main/java/com/tonbiattack/soundcoreswitch/platform/AndroidRfcommSession.kt#L65-L120)にあります。

タイムアウト時の扱いはプラットフォームで異なります。Androidの読み取りはブロッキング処理なので、コルーチンをキャンセルしただけでは止まりません。待ち時間を見張るコルーチンからソケットを閉じ、読み取りを例外で戻します。閉じたセッションは再利用できないため、タイムアウトした操作は失敗として終え、次の操作では新しいセッションを開きます。Windows側は`socket`の受信タイムアウトと全体の期限を組み合わせ、受信ループが無限に続かないようにしています。どちらも接続の終了を`finally`で行います。

接続の使い回しは、前の応答が混ざる・不完全な一覧になるといった副作用を生みました。そのため、受信バッファの持ち越し、フレームのコマンド照合、重複パケットの畳み込みを一体で実装しています。単純に接続を速くする変更ではありませんでした。

## 排他とテストで境界を固定する

WindowsではCLIとGUIが同じ処理を呼べるため、同時に切り替えを実行しないよう排他を入れています。同じJVM内はコルーチンの`Mutex`、別プロセスとはファイルロックで制御します。ロックは一覧の読み書き中だけ保持し、操作できない場合は待たずに「使用中」として返します。CLIの終了コードやJSON出力もこの結果を反映します。

テストは、プラットフォームに依存しない`:core`のテストを中心にしています。

- `DeviceListAssemblerTest`で分割・欠番・重複・不完全な一覧を確認する
- `SwitchStabilityTest`と`ConsecutiveSwitchTest`で切断や接続の反映遅延、連続切り替えを確認する
- `SessionReuseTest`で接続を使い回す場合と1コマンド1接続の結果の同等性を確認する
- `SoundcoreAdapterDeviceRegressionTest`で接続直後に切断される場合と維持確認を確認する
- `SwitchTargetUseCaseTest`と`DisconnectTargetUseCaseTest`でユースケースの成否判定を確認する

実機では、2026-12-09にWindows 11とSpace A40で、接続上限に達した状態からの入れ替えを3回試し、3回とも成功しました。切り替え時間は3.3秒、7.0秒、11.9秒で、計測結果の内訳はアダプタのログに残しています。数値は端末や電波状況で変わるため、絶対値ではなく、切断・接続確認・待機・維持確認のどこに時間がかかっているかを見るために使っています。Androidでは、Liberty 4 NCを使ってPixel 10aの切断と再接続を確認しました。

記事執筆時点の参照コミット`d34173885ef33cf62a7b40f4b1d25b910e777381`で、`:core:test`が成功することを確認しています。

## 採用しなかった方法と残っている制約

実装上の判断を整理すると、次のようになります。

| 判断 | 採用した方法 | 採用しなかった方法と理由 |
|---|---|---|
| イヤホンへの接続 | ベンダー固有UUIDのRFCOMM | 標準SPP UUIDは別のプロトコルになる |
| 一覧の解析 | 完全な一覧だけを切り替え判断に使う | 部分取得で推測すると、端末の誤認や誤切断につながる |
| 成否判定 | 状態を再取得し、必要なら複数回確認する | 応答の有無は実際の結果と一致しない |
| 接続の扱い | 1操作の間だけセッションを使い回す | コマンドごとに接続すると待ち時間が増える |
| 操作元の特定 | 特定できなければ自動切断を中止する | 切断してから確かめる方法は、自分自身を切る危険がある |

MACアドレスにも注意が必要です。イヤホンが返す接続先一覧のMACは、OSが返すMACと同じバイト列ではなく、逆順で並ぶことがあります。一覧の値をそのまま接続・切断コマンドのボディへ渡すのは正しいのですが、自分自身かを判定するときはOS側の値と並びが違うため、単純な文字列比較では一致しません。[MacAddress.kt](https://github.com/tonbiattack/soundcore-switch/blob/d34173885ef33cf62a7b40f4b1d25b910e777381/core/src/main/kotlin/com/tonbiattack/soundcoreswitch/domain/model/MacAddress.kt#L3-L47)でバイト順を吸収しています。

残っている制約は次のとおりです。

- 実機で検証済みの機種はLiberty 4 NCとSpace A40だけです。ファームウェアによる差は未確認です。
- 接続上限2台は検証した機種での挙動です。3台以上に対応する機種があるかは分かっていません。
- 切断が拒否される条件は、接続先端末側の状態にも依存すると考えられますが、確定していません。
- Androidで接続を使い回す処理は、記事執筆時点では実機未確認です。ユニットテストでは1コマンド1接続との同等性を確認しています。
- 自分自身の行を切断したときの表示は、通信が途切れて一覧が取得できなくなるため、実機での確認が残っています。

プロトコルの解析には既存プロジェクトの情報を参考にしましたが、コードは流用していません。アプリはオフラインで動作し、INTERNET権限を持たず、MACアドレスをログや外部へ出さない方針です。

## まとめ

RFCOMMのバイトストリームを扱うアプリでは、パケットの境界と、分割された一覧の完全性を型で扱うことが重要でした。不完全な一覧を推測で補わないからこそ、誤った切断を避けられます。

また、コマンドを送れたことは成功を意味しません。実機の状態を取得し直し、必要なら何度か確認して、維持されるところまで見る必要がありました。応答が返らない成功もあるため、応答待ちの成否だけに頼る設計は合いませんでした。

接続を使い回すと速くなりますが、遅れて届く応答や重複パケットを扱う責任がアプリ側に移ります。速度の改善と引き換えに、受信バッファとフレームの対応を管理するコードが必要になりました。

soundcore-switchは、プロトコル処理を純粋なKotlinに置くことで、AndroidとWindowsの両方で同じ判定処理を使っています。機種やファームウェアによって確認が必要な部分は残っていますが、実機で得た制約をコードとテストの境界へ落とすことで、動く範囲と注意点を局所化できました。
