# WeatherFlow Japan v1.0.0

Android 8.0（API 26）以上の個人用天気アプリ。Kotlin、Jetpack Compose Material 3。広告・課金・アカウント・計測用SDK・専用サーバーなし。Android向けのベータ版を公開中です。Play Storeでは配信していません。アプリ ID: `jp.weatherflow.japan`。

## Androidベータ版

[リリース情報](https://github.com/miyazk-dev/WeatherFlow-Japan-Releases/releases/tag/v1.0.0-beta.1) ／ [ベータAPKをダウンロード](https://github.com/miyazk-dev/WeatherFlow-Japan-Releases/releases/download/v1.0.0-beta.1/WeatherFlow-Japan-v1.0.0-debug.apk)

Android 8.0以上。テスト署名済みの動作確認版です。正式版・Play Store版ではありません。正式署名の手順は [Windowsへの引き継ぎ](docs/WINDOWS-HANDOFF.md) を参照してください。

## 画面
- 「いま」：気温・最寄りアメダス・直近1時間の降水、円形降水確率、警報の要約とデータ取得時刻。
- 「雨雲」：選択地点の周辺を中心に、気象庁の実況と降水ナウキャスト予測を時刻切り替え・再生。欠けた区画は無降水と扱わない。背景地図は国土地理院。
- 「週間」：地域の週間天気、降水確率、最低/最高気温。観測・予報のない項目は「—」。
- 「情報」：現在地への切り替え、地域固定、現在地または固定地域の警報、ライト/ダーク、通知。
- ホームウィジェット：コンパクトと横長。更新時刻と保存データ表示。タップでアプリへ。

日常の情報を一枚にまとめる構造と雨量マップの時系列操作は、[Apple「天気」](https://support.apple.com/guide/iphone/check-the-weather-iph1ac0b35f/ios)と[ウェザーニュースの雨雲レーダー](https://weathernews.jp/ip/help5/menu_radar.html)を参考にしました。配色、円形メーター、分類、アイコン、レイアウトは本プロジェクト独自。参考アプリの素材・画面画像は含みません。

## 位置と通知
- 「現在地を使う」を押して許可した場合のみ、画面の表示中に位置情報を取得します。場所が変わると地域・アメダス・レーダーが切り替わります。許可なしでも地域固定が使えます。
- バックグラウンドGPSは使いません。通知・ウィジェットの定期処理は最後に取得したおおよその位置（または固定地域）を使用。画面を閉じたまま移動先に自動切り替えはしません。
- 緯度・経度は直接送らず、端末で地域・観測点・地図区画に変換します。気象庁と国土地理院に公開データの取得リクエスト（地域番号や地図区画番号、通常の通信情報）が送られます。データは端末内のみで保持し、クラウドバックアップと端末間のアプリデータ移行を無効化。位置履歴や解析ログを運営先へ保存しません。
- 通知・ホームウィジェット利用時のみ、WorkManagerでネット接続中・低電池でないときに約30分間隔で更新します。定期通知はOSの省電力状態などで遅れ、即時通知を保証しません。
- 大雪は気象庁の警報・注意報を使用。降水の接近はナウキャスト画像の該当位置を確認。凍結リスクは近くの新しいアメダス測定値をもとにした目安で、路面の実測でも公式警報でもありません。防災や走行可否の判断は気象庁・自治体・道路管理者の情報で行ってください。

## データと利用条件
気象データと行政区域の出典は気象庁。地図の背景は国土地理院の淡色地図で、気象レーダーを重ねて加工表示します。公式情報とアプリの推定を区別します。
- [気象庁ホームページの利用条件と出典表記](https://www.jma.go.jp/jma/kishou/info/coment.html)
- [気象庁・高解像度降水ナウキャスト](https://www.jma.go.jp/jma/kishou/know/kurashi/highres_nowcast.html)
- [国土地理院・地理院タイルの利用](https://maps.gsi.go.jp/development/ichiran.html)

公開ウェブページが参照するJSON・PNGを低頻度かつ必要な範囲だけ取得します。一般開発者向けの安定したAPI契約はありません。接続・一時的障害は待ち時間を設けて再試行し、キャッシュがあれば保存データを明示します。気象データの利用条件については上記の一次資料を確認してください。取得仕様は [docs/DATA-SOURCES.md](docs/DATA-SOURCES.md)。

## 開発・ビルド
JDK 17、Android SDK 35 / Build Tools 35.0.0、Gradle Wrapper 8.9（SHA-256固定）。Android Studioでこのフォルダを開くか、SDK設定済みの環境から実行してください。

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:assembleDebug :app:assembleRelease
./gradlew :app:connectedDebugAndroidTest  # 実機または起動済みエミュレーターが必要
```

リリースAPKは未署名。デバッグAPKはAndroid SDKの標準テスト署名で、正式APKとの上書き互換はありません。正式鍵もパスワードもGitHubに載せません。Windowsでの手順は [docs/WINDOWS-HANDOFF.md](docs/WINDOWS-HANDOFF.md)。

## GitHub Actions
既存のビルドワークフローはPrivateリポジトリに限って実行する設定です。公開リポジトリではそのビルドジョブは実行されません。正式署名はWindowsで実施し、鍵とパスワードはGitHubに登録しません。
