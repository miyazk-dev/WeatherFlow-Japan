# WeatherFlow Japan：Windowsでの正式署名

この手順は自分のWindows PCだけで実行する。正式な鍵の生成・保存・署名はGitHub Actionsでは行わない。ファイルもパスワードもチャットやGitHubに渡さない。

## 1. ビルドと必要なソフト

- Android StudioのSDK Managerで「Android SDK Platform 35」「Android SDK Build-Tools 35.0.0」「Android SDK Platform-Tools」をインストールする。
- JDK 17をインストールし、PowerShellでJAVA_HOMEを設定する。SDKが標準以外のフォルダーなら、署名・検証コマンドに -SdkRoot を渡す。
- GitHub PrivateリポジトリのActionsから、成功した実行の weatherflow-japan-apks を自分のPCに取得する。ZIPを展開し、SHA256SUMS.txtの該当行とPowerShellの Get-FileHash の値を比較する。成果物の保持期間は7日。公開しない。
- ローカルでビルドする場合はプロジェクト直下で次を実行する。

    .\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease

未署名版は app\build\outputs\apk\release\app-release-unsigned.apk。デバッグ版は app\build\outputs\apk\debug\app-debug.apk。デバッグ版はAndroid標準のテスト用署名であり、次の正式署名には使用しない。

## 2. 初回のみ：正式署名鍵をPCで作成

PowerShellでプロジェクト直下から実行する。

    .\scripts\New-SigningKey.ps1

既定では %USERPROFILE%\.weatherflow-private\weatherflow-release.p12 に保存する。Gitフォルダーやクラウド同期フォルダーには置かないこと。生成スクリプトは既存ファイルを置き換えない。keytoolに促されたら強いパスワードを入力し、鍵とパスワードはそれぞれ安全な場所に保管する。鍵を失うと既存アプリにそのままアップデートできないので、暗号化したオフラインのバックアップを作る。

## 3. 毎回：未署名版を整列・署名・検証

    New-Item -ItemType Directory -Force -Path .\dist | Out-Null
    .\scripts\Sign-Apk.ps1 -UnsignedApk .\app\build\outputs\apk\release\app-release-unsigned.apk -OutputApk .\dist\WeatherFlow-Japan-v1.0.0.apk

Actionsの成果物を使う場合は -UnsignedApk のパスを、展開した WeatherFlow-Japan-v1.0.0-release-unsigned.apk に変更する。パスワードはapksignerの入力欄にだけ入力する。処理は zipalign → apksigner sign → zipalign / apksigner verify の順で、検証が通るまで最終ファイルは作られない。

署名後に表示される「Signer SHA-256」は公開証明書の指紋。次回以降のアップデートではこの値を記録しておき、Sign-Apk.ps1 / Verify-Apk.ps1 両方に -ExpectedSignerSha256 '<記録した値>' を渡す。APK自体のSHA-256はバージョンごとに変わるので混同しないこと。

    .\scripts\Verify-Apk.ps1 -ApkPath .\dist\WeatherFlow-Japan-v1.0.0.apk

## 4. Android実機確認

- 対応端末はAndroid 8.0以上。USBデバッグで導入するなら adb devices で自分の端末を確認してから adb install -r を使う。
- Androidのインストーラーを使う場合は自分の端末へAPKを転送し、必要な場合だけ転送元のアプリに「不明なアプリのインストール」を許可し、終わったら許可を戻す。
- 正式版のアップデートでは同じ署名鍵とアプリIDを保持し、versionCodeを増やす。更新でアプリを削除しない。
- もしデバッグ版と正式版が同じアプリIDで、署名が異なる場合は上書きできない。データを残したい場合はアンインストールしない。
- 動作確認：位置許可／拒否、別地域への切替、飛行機モード、再接続、長押しからのウィジェット追加・サイズ変更、ライトとダーク、文字拡大、通知の権限と手動試験。Android 8と現行端末で可能なら両方を見る。

参考：Android公式 [zipalign](https://developer.android.com/tools/zipalign) ／ [apksigner](https://developer.android.com/tools/apksigner) ／ [コマンドラインビルド](https://developer.android.com/build/building-cmdline)


## 5. 動作確認のあとに GitHub Actions を実行

GitHubにサインインし、Personalアカウントで `WeatherFlow-Japan` を作成する。Visibilityは **Private**、共同編集者なし。先に実機またはエミュレーターで確認し、残っているエラーを修正して再テストする。APKの取込みと実機検証が済むまで、一般公開や正式署名は進めない。

PowerShellでの初回手順例（GitとGitHub CLIがインストール済みの場合）：

```powershell
gh auth status
gh repo create WeatherFlow-Japan --private
$Repo = gh repo view WeatherFlow-Japan --json nameWithOwner,visibility,url | ConvertFrom-Json
if ($Repo.visibility -ne 'PRIVATE' -or -not $Repo.url) { throw 'Private repo verification failed' }
git init -b main
git add .
git status --short
# 鍵・ローカル設定・APKを含まないことを確認してから実行
git commit -m 'Build WeatherFlow Japan v1.0.0'
git remote add origin ($Repo.url + '.git')
git push -u origin main
```

既にリポジトリが存在する場合は作り直さず、Privateで自分の管理下にあることを確認する。push後にActionsのテスト、lint、ビルドの各ステップで成功を確認する。失敗したらログから修正して同じテストを再実行し、成功した実行のAPKのみ使う。公開リポジトリへのpushはしない。
