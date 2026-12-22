テストは確かめる方法でフォルダーを分ける。

| フォルダー | 置くテスト |
| --- | --- |
| `Typing/Cases/<テーマ>/<テストの名前>.tsv` | 打って Enter で確定した文字だけを確かめる例。1 行に `打鍵列<Tab>確定した文字`、期待は変換エンジンを使わずに判定だけで確定した結果 (英字とかな。`Typing/TypingCaseTests.cs` が流す)。足すときは新しいファイルにする (同じファイルの末尾に足す Pull Request どうしがコンフリクトする) |
| `Typing/ConversionCases/<テストの名前>.tsv` | Mozc の変換の結果まで確かめる例。1 行に `入力<Tab>期待`、かなの入力は変換の候補に期待が出るか、ほかの入力は Enter か Space の結果が期待と同じか (`Typing/ConversionCaseTests.cs` が流す)。今の実装で期待どおりにならない例は `<テストの名前>.skip.tsv` に置き、直したら `.skip` の無いファイルに移す。足すときは新しいファイルにする |
| `Typing/` | `TypingHarness.Keyboard` で打って、表示・候補・学習・確定を確かめる (TSV に書けないもの) |
| `Contract/` | フロントと Core の境目 (`ImeHost` の JSON・キーを 1 つずつ渡す `ImeHost`・C API・CLI) |
| `Unit/<Meltype.Core のフォルダー>/` | Core のクラスを直接呼ぶ。フォルダーはテストする型のある `src/Meltype.Core` のフォルダーと同じ |
| `Quality/` | 品質テストの正解率・網羅・ファズ |
| `Invariants/` | コード全体で成り立つ決まり (static からたどれる状態は書き換えられない) |
| `Support/` | テスト用の偽物と部品 |
