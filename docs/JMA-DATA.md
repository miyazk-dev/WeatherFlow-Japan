# 気象庁データの利用・検証

## 出典と処理

- 出典：気象庁ホームページ（https://www.jma.go.jp/）。利用条件は [気象庁ホームページについて](https://www.jma.go.jp/jma/kishou/info/coment.html) の公共データ利用規約（第1.0版）を参照。気象庁自身のアプリではない。単位と観測地点を表示し、データを加工した表示、雨雲接近の判定、路面凍結リスクは本アプリ独自であることを明記する。
- 防災情報ページが公開しているJSON/画像の取得仕様は変更され得る。安定契約のある公開APIとして扱わず、欠測・形式変更・配信未到達を表示する。2026年5月の移行で旧警報JSONは更新されていないため、公式ページが現に使うr8を採用。指定河川洪水予報は別配信で対象外。
- 高解像度降水ナウキャストは [気象庁解説](https://www.jma.go.jp/jma/kishou/know/kurashi/highres_nowcast.html) のとおり5分毎、最長60分先。35分より先の解像度は低い。欠測・透過と無降水は同義ではなく、アプリ通知は防災判断に使わない。降水確率は地方予報の時間帯（無ければ日の値）。アメダス気温と1時間降水量は同じ観測点の値で、GPS地点で測定した値ではない。
- GPS→警報市町村・府県予報区の照合は端末内。気象庁 [予報区等GISデータ](https://www.data.jma.go.jp/developer/gis.html)（2026年12月2日版、JGD2011）と公式の区域階層情報を使用し、境界を簡略化した。境界付近・小さな離島・海上では照合できないことがある。元の地図には地理院データが使われている。詳細な出典と承認番号は元データのページを参照。
- GPS緯度経度を要求URL・ログ・サーバー保存・外部ジオコーダーに送らない。気象庁への通常のHTTPS通信にはIPアドレスが見え、要求する予報区コードや地図タイル番号から概略の表示地域を推定できる。位置履歴を配信元に登録する機能はない。キャッシュはAndroidの自動バックアップ対象外。
- JSON更新は種類別に間隔を制限し、同じ端末内で再利用。短時間の失敗再試行、障害時の一時待機あり。HTTPリダイレクトを追わない。配信側でデータが消えたときに0・晴れ・解除と推定しない。

## 使用URLのパス

すべて `https://www.jma.go.jp/bosai/` から始まる。2026-12-17 JST時点で実際に取得確認。

| データ | パス例 |
|---|---|
| 府県予報・週間 | `forecast/data/forecast/200000.json` |
| 区域階層・週間の地域対応（同梱データ） | `common/const/area.json`、`forecast/const/week_area05.json` |
| アメダス観測所・観測時刻 | `amedas/const/amedastable.json`、`amedas/data/latest_time.txt` |
| アメダス観測 | `amedas/data/map/{yyyyMMddHHmmss（日本時間）}.json` |
| 警報・注意報 | `warning/data/r8/200000.json` |
| レーダー時刻表 | `jmatile/data/nowc/targetTimes_N1.json`（解析）、`targetTimes_N2.json`（予測） |
| レーダー画像 | `jmatile/data/nowc/{積算基準UTC}/none/{対象UTC}/surf/hrpns/{z}/{x}/{y}.png` |

元資料の公開ZIPは持ち込まず、1,805市町村等のコードと簡略化したポリゴンのみを圧縮して同梱。再生成例:

```sh
python3 tools/build_city_grid.py 20261202_AreaInformationCity_weather_GIS.zip area.json app/src/main/assets/jma_areas.wfg
```

