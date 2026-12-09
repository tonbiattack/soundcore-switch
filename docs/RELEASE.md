# リリース手順

最終更新: 2026-11-29

## 1. 前提

| 項目 | 内容 |
|---|---|
| 配布先 | GitHub Releases（無償） |
| Android | 署名済み APK |
| Windows | MSI インストーラ |
| ストア | Google Play / Microsoft Store は未対応（規約・商標確認後に判断） |

**署名鍵はリポジトリに置かない。** `.gitignore` で `*.keystore` / `*.jks` / `*.p12` を除外している。

## 2. Android の署名

### なぜ CI で署名しないのか

GitHub Actions が生成する debug 鍵は**実行ごとに異なる**。
別の鍵で署名した APK は、既にインストール済みのアプリを上書きできない
（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`）。

そのため、リリース用 APK は**同じ鍵を持つローカル環境でビルド**する。

### 手順

```powershell
# 1. versionCode を上げる（インストール済みより必ず大きくする）
.\scripts\gradle.ps1 :app:assembleDebug '-PappVersionCode=4' '-PappVersionName=0.1.3'

# 2. 署名とバージョンを確認する
$tools = "$env:ANDROID_HOME\build-tools\37.0.0"
& "$tools\aapt.exe" dump badging app\build\outputs\apk\debug\app-debug.apk |
    Select-String '^package:'
& "$tools\apksigner.bat" verify --print-certs app\build\outputs\apk\debug\app-debug.apk

# 3. ハッシュを記録する
Get-FileHash app\build\outputs\apk\debug\app-debug.apk -Algorithm SHA256
```

**確認すること**:

- `versionCode` が前回より大きい
- 署名の SHA-256 が前回と同じ（鍵を変えていない）
- ハッシュをリリースノートに記載する

### 鍵のバックアップ

`%USERPROFILE%\.android\debug.keystore` をリポジトリ外の安全な場所に保管する。
**紛失すると同じ署名で更新できなくなる。** その場合は利用者に
アンインストール→再インストールを求めることになる。

### 署名鍵の履歴

| バージョン | 証明書 SHA-256 | 備考 |
|---|---|---|
| 〜0.1.1 | `3a29d602…6363` | 2026-11-27 に `~/.android` が作り直され、この鍵は失われた |
| 0.1.2〜 | `56a7bb26…87eb` | 現在の鍵。リポジトリ外に `debug.keystore` をバックアップ済み |

**鍵を失うと、既存インストールを上書き更新できない。** 実際に v0.1.2 では
アンインストール→再インストールが必要になった（Obtainium の自動更新も署名不一致で失敗する）。
`~/.android` を削除・再作成しないこと。バックアップはリポジトリ外に置く。

## 3. Windows のビルド

```powershell
.\scripts\gradle.ps1 :desktop:packageMsi
```

出力: `desktop/build/compose/binaries/main/msi/*.msi`

### インストール

MSI を実行する。`perUserInstall = true` のため管理者権限は不要。

### アンインストール

「設定 → アプリ → Soundcore Switch → アンインストール」。
手動で入れた場合は次を削除する。

| 対象 | パス |
|---|---|
| 実行ファイル | `%LOCALAPPDATA%\SoundcoreSwitch\` |
| 設定 | `%APPDATA%\SoundcoreSwitch\` |
| ショートカット | スタートメニュー / デスクトップ |

## 4. リリース作成

```powershell
# タグを打って push する（CI がテストを実行する）
git tag v0.1.3
git push origin v0.1.3

# リリースを作成し、APK と MSI を添付する
# APK のファイル名は Obtainium が版を判別しやすいよう SoundcoreSwitch-<version>.apk にする
# （`gh release create` の `#ラベル` は表示名で、asset 名はファイル名のままになる）
Copy-Item app\build\outputs\apk\debug\app-debug.apk "$env:TEMP\SoundcoreSwitch-0.1.3.apk" -Force
gh release create v0.1.3 `
    --title "Soundcore Switch 0.1.3" `
    --notes-file release-notes.md `
    "$env:TEMP\SoundcoreSwitch-0.1.3.apk#Soundcore Switch 0.1.3 Android APK" `
    "desktop\build\compose\binaries\main\msi\SoundcoreSwitch-1.0.0.msi#Windows Installer"
```

### リリースノートに必ず書くこと

- バージョン（`versionCode` / `versionName`）
- APK の SHA-256
- 対応機種と制約
- 非公式であることの明記
- 既知の問題

## 5. CI の権限

`.github/workflows/android.yml` は次だけを行う。

| ジョブ | 内容 | 権限 |
|---|---|---|
| Core tests | 共有ロジックのテスト | 読み取り |
| Android APK | lint と debug APK のビルド（成果物として保存） | 読み取り |
| Windows installer | テストと MSI ビルド（成果物として保存） | 読み取り |

**CI はリリースを作成しない。** 署名鍵を持たないため、CI が作った APK は
配布に使えない。リリースは手動で行う。

`permissions: contents: write` は不要になったため削除済み。

## 6. Obtainium での更新

利用者が Obtainium にリポジトリ URL を登録すると、新しいリリースを検出して更新できる。

### 追加手順（利用者向け）

1. Obtainium の「アプリを追加」で次の URL を入れる
   `https://github.com/tonbiattack/soundcore-switch`
2. ソースは「GitHub」、リリースは「最新のリリース」を使う
3. APK の絞り込みは既定のまま（または `\.apk$`）でよい
4. リリースは**プレリリースにしない**（プレリリースを含めない設定だと検出されない）

### 配布側の前提

- **同じ署名鍵で署名する。** 鍵が変わると上書き更新できない（0.1.1 → 0.1.2 で実際に発生）
- **`versionCode` を前回より大きくする。** 同じ値だと「更新なし」と判定される
- **リリースに APK を asset として添付する。** CI のアーティファクトだけでは Obtainium は拾わない
- APK の asset 名は `SoundcoreSwitch-<version>.apk` にする（版の判別と、MSI との取り違え防止）

### 非公開リポジトリだった場合

GitHub のアクセストークンが必要（Contents の読み取り権限）。現在は公開リポジトリのため不要。

## 7. リリース前チェックリスト

- [ ] `versionCode` を上げた
- [ ] **生成した APK の `versionCode` を実際に確認した**（`aapt dump badging`）
- [ ] 署名の SHA-256 が前回と同じ
- [ ] 署名鍵をリポジトリ外にバックアップした
- [ ] core / desktop / Android のテストが通る
- [ ] lint が 0 errors
- [ ] 実機で起動と切り替えを確認した
- [ ] APK のハッシュを記録した
- [ ] リリースノートに非公式である旨を書いた
- [ ] 個人情報・秘密情報が含まれていない（`git log -S` で確認）

### リリース後にアセットを差し替えない

**一度公開したリリースのアセットは削除・差し替えしない。**
Obtainium はアセットの ID をキャッシュするため、差し替えると
`404` になり更新できなくなる（実測）。

誤った APK を公開した場合は、リリースごと削除して作り直す。
その場合も Obtainium 側のキャッシュが残るため、利用者には
アプリの再登録を案内する。

## 8. 検証済みの実績（2026-11-24）

| 項目 | 結果 |
|---|---|
| Obtainium での検出 | ✅ 0.1.0 → v0.1.1 を検出 |
| Obtainium 経由の更新 | ✅ versionCode=2 / 0.1.1 に更新 |
| 更新後の起動 | ✅ 接続中のイヤホンを自動選択 |
| MSI インストール | ✅ 終了コード 0、ショートカット作成 |
| MSI アンインストール | ✅ 製品コード指定で削除 |
| MSI 再インストール | ✅ 起動と画面表示を確認 |

**同じバージョンの MSI を上書きインストールすると 1638 で拒否される。**
これは Windows Installer の正常な動作。アンインストールしてから入れる。

### 2026-11-29（v0.1.2）

| 項目 | 結果 |
|---|---|
| versionCode / versionName | 3 / 0.1.2 |
| 署名 | 新しい鍵（`56a7bb26…87eb`）。旧鍵は 11/27 の `~/.android` 作り直しで喪失 |
| 公開 APK の検証 | ✅ ダウンロードした APK の SHA-256 と署名を確認 |
| Android 実機（OPPO CPH2699） | ✅ アンインストール→再インストールで 0.1.2 に更新。起動・取得・切り替え・お気に入りの保存を確認 |
| 旧 0.1.1 からの更新 | ❌ 署名不一致で不可（手動で入れ直す必要がある） |
| アプリのデータ | `settings.preferences_pb` のみ。接続先キャッシュのファイルは作られない |

## 9. 未確認事項

- [ ] Google Play / Microsoft Store の規約確認
- [ ] 英語版 README の要否
