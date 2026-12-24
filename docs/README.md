# 文書の一覧

今の目標、決定、残件は[開発計画](../plans/development-plan.md)にある。この一覧では、今の実装や作業で参照する文書を「現行」、その時点の調査や結果を残した文書を「過去の記録」に分ける。過去の記録には、今の実装と違う記述がある。

## 現行

### 設計とデータ

- [ライブ変換の状態設計](live-conversion-design.md)：文節の状態、古い結果の拒否、確定の境界、訂正と取り消しの規則
- [ニューラル変換の設計](neural-direct-conversion-design.md)：モデルで直接変換し、辞書で補う方式の構成と検査
- [ニューラル変換の組み込み](phase3a-neural-android.md)：nativeのビルド、端末へのモデルの置き方、未確認事項
- [Mozcの追加辞書](mozc-ut-dictionary.md)：今使っている`mozc.data`の作り方と辞書の選び方
- [Mozcの配布物監査](mozc-distribution-audit.md)：APKへ同梱する条件と第三者表示の根拠
- [絵文字・顔文字のデータ](emoji-picker-data.md)：元データ、ライセンス、再生成の方法

### 評価の条件と最新の結果

- [Phase 2cの評価条件](phase2c-evaluation-protocol.md)：ライブ変換と明示変換、既存IMEを比べる手順と基準（課題は[`phase2c-tasks.tsv`](phase2c-tasks.tsv)）
- [Phase 2cの結果・版4](phase2c-results-automated-v4.md)：最新の自動測定の結果（課題ごとの値は[TSV](phase2c-results-automated-v4.tsv)）
- [自動測定の道具・版4の確認](eval-runner-v4-validation.md)：今の測定の道具を使ってよいと判断した根拠
- [Phase 3aの評価条件](phase3a-model-selection-protocol.md)：ニューラルモデルを一つ選ぶ手順と基準（開発用の課題は[`phase3a-dev-tasks.tsv`](phase3a-dev-tasks.tsv)）
- [Phase 3aの段階0](phase3a-stage0.md)：評価で使うモデルの入力形式を固定した結果

### 調査

- [Androidの仕様と制約](research/android-platform.md)：IMEから使えるAPIと、保証されない動作
- [音声入力の調査](research/voice-input.md)：方式の比較、決めた方式、実機で分かったこと（録音の台本は[`voice-input-script.tsv`](voice-input-script.tsv)）

## 過去の記録

### 初期の調査と提案

- [Phase 0の提案](phase0-proposal.md)：最初の要求と技術選定の案
- [変換エンジンの比較](research/conversion-engines.md)：Mozcやニューラルモデルの候補の調査
- [既存IMEのUXと評価計画](research/ux-and-evaluation.md)：既存IMEの操作と評価指標の案

### 実装と検証

- [Phase 1の検証](phase1-validation.md)：入力基盤とキー入力のローカル検証
- [Phase 1の実機確認](phase1-device-validation.md)：最初のdebug APKを試した結果
- [互換試験](phase1-compatibility.md)：別プロセスの入力欄での結果と、未実行の項目
- [Mozcの組み込みの確認](mozc-integration-plan.md)：組み込む前に調べた接続経路と条件
- [Mozcのビルド試作](mozc-build-probe.md)：`native_libs.zip`と追加辞書なしの`mozc.data`を作った手順
- [Mozcの明示変換の検証](mozc-conversion-validation.md)：接続の構成、ビルドの設定、実機の結果
- [ライブ変換の検証](live-conversion-validation.md)：IMEへの接続、学習、文節の伸縮と既知の制限
- [ニューラル変換の試作](neural-probe.md)：モデルとllama.cppの取得とビルドの記録

### 以前の評価

- [Phase 2cの結果・版1](phase2c-results-automated.md)：最初の自動測定（[TSV](phase2c-results-automated.tsv)）
- [Phase 2cの結果・版2](phase2c-results-automated-v2.md)：候補と文節の伸縮を直した後の測定（[TSV](phase2c-results-automated-v2.tsv)）
- [Phase 2cの結果・版3](phase2c-results-automated-v3.md)：道具の手順がアプリと合わず中止した測定
- [自動測定の道具・版3の確認](eval-runner-v3-validation.md)：版3を以前の版と比べた結果
