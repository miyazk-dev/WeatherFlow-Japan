# 参照データ
WeatherFlow Japanは気象庁がウェブサイトで公表するデータを参照し、単位と時刻を日本向けに整理して表示します。気象庁のアプリではありません。

| 種類 | 参照先（公開ウェブ用） | アプリ内の扱い |
| --- | --- | --- |
| 天気・週間 | `/bosai/forecast/data/forecast/{office}.json` | 市区町村を予報区に変換。気温は対応する週間の予報点を使用 |
| アメダス | `/bosai/amedas/const/amedastable.json`、`/bosai/amedas/data/latest_time.txt`、`/bosai/amedas/data/map/{JST時刻}.json` | 品質フラグと新しさを確認。気温と1時間降水量をできるだけ同一観測所から表示 |
| 警報・注意報 | `/bosai/warning/data/r8/{office}.json` | 2026年5月29日以後の公開ウェブ用形式。旧エンドポイントにフォールバックしない |
| 今の雨と予測 | `/bosai/jmatile/data/nowc/targetTimes_N1.json`、`targetTimes_N2.json`、`…/{basetime}/none/{validtime}/surf/hrpns/{z}/{x}/{y}.png` | UTCを日本時間に変換。対象地点周辺だけを取得。未来の予報は「予測」と表示 |
| 地図 | 国土地理院 `https://cyberjapandata.gsi.go.jp/xyz/pale/{z}/{x}/{y}.png` | 背景としてリアルタイム読込・描画。区画番号だけを送り、アプリ内に出典リンク。背景地図はメモリー内に一時保持 |
| 区域 | 気象庁「気象情報発表区域」市町村等のデータ、2026-12-02版 | 加工・縮約して同梱。端末上で所属地区の判定に使用 |

APIに仕様変更・廃止・レート制限があり得ます。位置の履歴、認証情報、トークンはサーバーの新設や外部保存の対象にしません。キャッシュは上限付きの端末内部ストレージです。地域判定に失敗したときは別の地域の予報を勝手に表示しません。沿岸・島しょ・境界付近では位置精度の影響を受けるため、表示した地域ラベルを確認してください。
