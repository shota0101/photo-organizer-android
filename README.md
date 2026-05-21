# Androidの画像整理アプリ

## 環境

- Android16

``` shell
adb shell getprop ro.build.version.sdk
36
```

- Android Studio Panda 1 | 2025.3.1

## 仕様

- 起動時に↓の画像を読み込み、未分類の画像を1件表示する
  - `/sdcard/Pictures/master/cross`
- 画像ファイル自体は移動しない
- 画像の分類状態はアプリ内SQLiteに保持する
  - `UNCLASSIFIED`
  - `FAVORITE`
  - `DELETE`
  - `VIEWED`
- 画像のキーはMediaStore URIを使い、補助情報としてファイル名、サイズ、更新日時を保持する
- 分類日時は`classified_at`として保持する
  - `UNCLASSIFIED`の場合は`null`
  - `FAVORITE`、`DELETE`、`VIEWED`へ分類したタイミングで更新する
  - 取り消し時は直前の`classified_at`へ戻す
- 上スワイプしたら表示していた画像の状態を`FAVORITE`に更新して次の未分類画像に移動
- 下スワイプしたら一つ前の分類操作を取り消して、その画像に移動
- 左スワイプしたら表示していた画像の状態を`VIEWED`に更新して次の未分類画像に移動
- 右スワイプしたら表示していた画像の状態を`DELETE`に更新して次の未分類画像に移動
- アプリ起動時に`DELETE`状態の画像がある場合は、Androidの削除確認を表示する
  - 削除が許可されたら、該当画像ファイルとSQLite上の該当レコードを削除する
  - 削除がキャンセルされた場合は、SQLite上の分類状態を維持する

## SQLiteデータの取り出し

開発中は`adb + run-as`でSQLiteファイルを取り出す。

``` shell
adb shell run-as com.example.photo_organizer ls databases
adb shell run-as com.example.photo_organizer cp databases/photo_organizer.db /sdcard/Download/photo_organizer.db
adb pull /sdcard/Download/photo_organizer.db .
```

WALファイルがある場合は、必要に応じて以下も一緒に取り出す。

``` shell
adb shell run-as com.example.photo_organizer cp databases/photo_organizer.db-wal /sdcard/Download/photo_organizer.db-wal
adb shell run-as com.example.photo_organizer cp databases/photo_organizer.db-shm /sdcard/Download/photo_organizer.db-shm
adb pull /sdcard/Download/photo_organizer.db-wal .
adb pull /sdcard/Download/photo_organizer.db-shm .
```
