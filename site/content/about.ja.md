## プロジェクト

NEC Mobile は M88 の PC-88 コアと NP2kai の PC-98 コアを Android に統合し、タッチ操作、ゲーム管理、セッション復帰を共通の手順で利用できるようにします。

現在の配布版は Android 8.0 以降の ARM64 端末向けです。ゲームはオフラインで実行し、ゲームファイルは利用者が用意します。

## コアとコンポーネント

| コンポーネント | 用途 |
| --- | --- |
| M88 | PC-88 の本体、CPU、フロッピー、音源のエミュレーション |
| NP2kai | PC-98 の本体と周辺機器のエミュレーション |
| TinySoundFont | SF2 MIDI 合成 |
| FatFs / FreeDOS(98) | DOS ディスクの準備と標準起動環境 |

原作者と変更内容は[ソースとライセンス一覧](https://github.com/yy487/NEC-Mobile/blob/main/LICENSE.md)に記載しています。

## ライセンスとリソース

NEC Mobile 独自のコードは GPL v2、各コンポーネントはそれぞれのライセンスを使用します。`builtin-bios` APK の原版 BIOS と N88-BASIC は独立した実行用リソースで、権利は元の権利者に帰属します。アプリの GPL は原 ROM に適用されません。出典をパッケージに同梱しています。

## コミュニティ

[GitHub リポジトリ](https://github.com/yy487/NEC-Mobile)でソースとリリースを公開しています。[Issues](https://github.com/yy487/NEC-Mobile/issues)では不具合、動作確認、機能提案を受け付けます。アプリ版、端末、形式、再現手順を添えてください。
