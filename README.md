# スペースコックピット（Space Cockpit）

Androidカーナビの画面に、HUD付きカメラ、ドラレコ、AI表示を重ねる実験アプリです。号機番号は031です。アプリの中の名前は、まだ「ダッシュボードOS」です。

## 安全について

- 操作は停車中だけにしてください。走る前に左の画面をしまい、カメラを閉じて地図に戻してください。
- **AIの表示を、安全の判断に使わないでください。** 見逃しや間違いがあります。丸が出ていなくても、安全という意味ではありません。このアプリは警告を出さず、車も制御しません。
- 音声操作などで地図が全画面になっても、このアプリは検知できません。重ねた画面が、自車位置や案内を隠すことがあります。
- 人や車を見つけられるかと、丸の位置が合うかは、実機で確かめていません。走行中と長時間の動作も確かめていません。

## できること

- CarPlayの画面に、左の画面、丸ボタン「DASH」、カメラの画面を重ねる
- 「ダッシュボード左」を開くと、録画を始める。音声は録らず、1分ごとの動画に分ける
- 空きメモリと熱の状態に合わせて、録画の画質を選ぶ
- 人と、車・バス・トラック・バイク・自転車を、端末の中のAIで見つけて丸で追う。AIは、映像を保存も送信もしない

動かしているのは、Android 12、1920×720の1機種だけです。ほかの機種では、表示の位置が合わないことがあります。

## ビルド

Gradleは使いません。このフォルダの1つ上に、次のものを置きます。

- `tools/jdk`：JDK 17
- `tools/build-tools`：Android build-tools 34
- `tools/platform`：Android API 31の`android.jar`
- `tools/ai/runtime`と`tools/ai/api`：TensorFlow Lite 2.16.1の`tensorflow-lite`と`tensorflow-lite-api`のAARから取り出したファイル

`LocalConfig.java.example`を`src/dev/navi/dash/LocalConfig.java`にコピーし、接続先を書き換えてから、`./build.sh`を実行します。署名用の鍵は、このフォルダの外に作られます。

天ノ音とスペースミュージックの画面用ファイルは、非公開なので入っていません。この2つの画面は、このリポジトリだけでは動きません。

## 権利

All rights reserved. このリポジトリのコードは、見せるために公開しています。

次のものは、それぞれのライセンスに従います。

- `assets/ai/detect.tflite`（EfficientDet-Lite0、Google）：Apache License 2.0
- TensorFlow Lite 2.16.1（ビルドのときに使う。このリポジトリには入っていない）：Apache License 2.0

詳しくは`assets/ai/NOTICE.txt`と`assets/ai/LICENSE-Apache-2.0.txt`にあります。
