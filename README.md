# uzumi

Android向けの日本語キーボード（IME）です。正しく変換されている限り確定操作なしで入力を続けられ、間違った文節だけをその場で直せることを目指しています。

本人の常用に向けて開発中で、一般公開はしていません。Android 11（API 30）以上を対象とし、実機での確認はPixel 10 Proで行っています。アプリは`INTERNET`権限を持たず、入力した内容をサーバーへ送りません。

## 主な機能

- **変換**：Mozcによる漢字変換、打つたびに変換するライブ変換、文節ごとの訂正と区切りの伸縮、予測、確定した語の学習
- **ニューラル変換**：端末内のモデルによる変換（debugビルドだけ。モデルは同梱しない）
- **キー配列**：日本語と英字の12キー・QWERTY、数字2種類。使う配列と順番を選べる
- **辞書**：ユーザー辞書と定型文の登録・検索・編集・削除、ファイルへの書き出しと読み込み
- **機能バー**：貼り付け、クリップボード履歴、テキスト編集、元に戻す、絵文字・顔文字など。並べ替えられる
- **見た目**：テーマ、背景画像、フォント、キーの形と高さ
- **自動入力**：Androidの自動入力サービスが返す候補を候補バーに表示

端末内の音声入力と音声翻訳は本体だけがあり、画面のボタンにはまだつないでいません。マイクのボタンは、端末にある別の音声入力へ切り替えます。

## 仕組み

![uzumiの構成図](docs/architecture.png)

キーを打つたびに、読みをそのまま入力欄へ表示します。そのうえで、まだ固まっていない範囲だけをMozcで変換し、今の読みに合う結果だけで未確定の文字を書き換えます。

錠の印の文節は、自動では書き換わりません。固まるのは、次のどれかに当てはまるときです。

- 後ろに文節があり、同じ読みと表記が3回の変換で続いた
- 「、」より前にある
- 利用者が候補を選んだ、または文節の区切りを変えた

回る矢印の印の文節は、次の変換で書き換わることがあります。

図では、確定した語の学習とニューラル変換を省いています。文字の例はテストの固定例で、実際のMozcの出力ではありません。キーボードは、QWERTY配列の英字だけを描いた略図です。

## セットアップ

JDK 17以上とAndroid SDK（API 36）が必要です。

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

アプリを開き、画面の案内に沿ってキーボードを有効にして切り替えます。

**このままでは漢字変換が入りません。** 変換エンジンの生成物はGitに含めていないため、作った場所をリポジトリ直下の`local.properties`に書くか、`-P`で渡します。指定しなくてもビルドは成功し、かな・カナの候補だけのAPKになります。

```properties
uzumi.mozcArtifactsDir=/path/to/mozc-artifacts
uzumi.neuralArtifactsDir=/path/to/neural-artifacts
```

| 設定 | 置くもの | 作り方 |
| --- | --- | --- |
| `uzumi.mozcArtifactsDir` | `native_libs.zip`、`mozc.data` | [Mozcのビルド](docs/mozc-build-probe.md)、[追加辞書入りの`mozc.data`](docs/mozc-ut-dictionary.md) |
| `uzumi.neuralArtifactsDir` | `arm64-v8a/lib*.so` | [`tools/neural/build_android.sh`](tools/neural/build_android.sh) |

ニューラル変換には、別に[モデルのファイルを端末へ置く](docs/phase3a-neural-android.md#端末での準備)必要があります。モデルがなければMozcで変換します。

## 開発と検証

```sh
./gradlew testDebugUnitTest assembleDebug lintDebug
python3 tools/generate_emoji_picker_data.py --check
python3 tools/phase3a/test_run_stage2.py
```

## フォルダ構成

| 場所 | 内容 |
| --- | --- |
| `app/src/main/java/dev/uzumi/ime/` | IMEの本体（入力欄との接続、変換、ライブ変換、キーボード、辞書、学習、音声） |
| `app/src/main/cpp/neural/` | ニューラル変換のJNI |
| `app/src/debug/` | 評価と実機試験のための入口 |
| `tools/` | データの生成、nativeのビルド、自動測定 |
| `third_party/` | Mozcの定義とデータ、フォントなどのライセンス |
| `docs/`、`plans/` | 設計と検証の記録、開発計画 |
| `figures/` | 評価結果の図と生成コード |

## 詳しい文書

- [文書の一覧](docs/README.md)
- [開発計画と残件](plans/development-plan.md)
- [ライブ変換の状態設計](docs/live-conversion-design.md)
