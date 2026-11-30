package copel.sesproductpackage.core.unit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link MarkdownTableBlock} の単体テスト。 */
class MarkdownTableBlockTest {

  @Nested
  class normalizeAndCompress {

    @Nested
    class 正常系 {

      /**
       * ヘッダー行の Unnamed とデータ行の NaN を空欄へ正規化し、全行が空セルとなる列を圧縮除去することを確かめる。
       * PDFやExcel変換で生じる不要な空列をプロンプトから除くためである。
       *
       * @given ヘッダーに Unnamed: 0 と Unnamed: 2、データに NaN を含む3列の表ブロック
       * @when normalizeAndCompress を実行する
       * @then 空セル列である列0と列2を除き、列1だけを残した表を返す
       */
      @Test
      void 空セル列を含む表ブロックの場合_正規化して空セル列を除いた行一覧を返す() {
        MarkdownTableBlock block =
            new MarkdownTableBlock(
                List.of(
                    new TextLine("| Unnamed: 0 | 氏名 | Unnamed: 2 |"),
                    new TextLine("| --- | --- | --- |"),
                    new TextLine("| NaN | 山田太郎 | NaN |")));

        assertThat(block.normalizeAndCompress())
            .extracting(TextLine::text)
            .containsExactly("| 氏名 |", "| --- |", "| 山田太郎 |");
      }

      /**
       * ヘッダーが Unnamed: 0 で別行に値がある列は、空セル列として除去しないことを確かめる。 他の行のデータが欠落しないように列構造を保つためである。
       *
       * @given 列0がヘッダー Unnamed: 0、1行目 NaN、2行目 "備考1" の2列表ブロック
       * @when normalizeAndCompress を実行する
       * @then 列0を除去せず、Unnamed: 0 と NaN だけを空欄に正規化した2列の表を返す
       */
      @Test
      void いずれかの行に値がある列の場合_列を削除せず正規化した表を返す() {
        MarkdownTableBlock block =
            new MarkdownTableBlock(
                List.of(
                    new TextLine("| Unnamed: 0 | スキル |"),
                    new TextLine("| --- | --- |"),
                    new TextLine("| NaN | Java |"),
                    new TextLine("| 備考1 | Python |")));

        assertThat(block.normalizeAndCompress())
            .extracting(TextLine::text)
            .containsExactly("|  | スキル |", "| --- | --- |", "|  | Java |", "| 備考1 | Python |");
      }
    }

    @Nested
    class 境界値 {

      /**
       * 空の行一覧の場合は空リストを返すことを確かめる。 入力が空のときに例外を出さず空の結果として扱うためである。
       *
       * @given 空の行リスト
       * @when normalizeAndCompress を実行する
       * @then 空リストを返す
       */
      @Test
      void 空の行一覧の場合_空リストを返す() {
        assertThat(new MarkdownTableBlock(List.of()).normalizeAndCompress()).isEmpty();
      }

      /**
       * 区切り行のみの表ブロックでは列を除去せず残したまま返すことを確かめる。 データ行が無い状態で誤って全列を削除しないためである。
       *
       * @given 区切り行のみの表ブロック "| --- | --- |"
       * @when normalizeAndCompress を実行する
       * @then "| --- | --- |" の行一覧を返す
       */
      @Test
      void 区切り行のみの場合_列を残したままの行一覧を返す() {
        MarkdownTableBlock block = new MarkdownTableBlock(List.of(new TextLine("| --- | --- |")));

        assertThat(block.normalizeAndCompress())
            .extracting(TextLine::text)
            .containsExactly("| --- | --- |");
      }

      /**
       * すべての列が空セル列となる場合は、区切り行も含めて空リストを返すことを確かめる。 中身が空の表の区切り線だけを本文に残さないためである。
       *
       * @given ヘッダーが Unnamed: 0, Unnamed: 1 でデータ行が NaN, NaN の表ブロック
       * @when normalizeAndCompress を実行する
       * @then 空リストを返す
       */
      @Test
      void 全列が空セル列の場合_空リストを返す() {
        MarkdownTableBlock block =
            new MarkdownTableBlock(
                List.of(
                    new TextLine("| Unnamed: 0 | Unnamed: 1 |"),
                    new TextLine("| --- | --- |"),
                    new TextLine("| NaN | NaN |")));

        assertThat(block.normalizeAndCompress()).isEmpty();
      }

      /**
       * 行ごとに列数が異なる表ブロックでも例外なく空セル列を判定して圧縮できることを確かめる。 崩れた Markdown 表で配列外アクセスを起こさないためである。
       *
       * @given 3列の行、2列の区切り行、4列のデータ行が混在し、列1のみ全行が空の表ブロック
       * @when normalizeAndCompress を実行する
       * @then 例外を投げず、列1を除いた各行を返す
       */
      @Test
      void 行ごとに列数が異なる場合_範囲外アクセスせず空セル列を圧縮した行一覧を返す() {
        MarkdownTableBlock block =
            new MarkdownTableBlock(
                List.of(
                    new TextLine("| 項目 | NaN | 内容 |"),
                    new TextLine("| --- | --- |"),
                    new TextLine("| 言語 | NaN | Java | 補足 |")));

        assertThat(block.normalizeAndCompress())
            .extracting(TextLine::text)
            .containsExactly("| 項目 | 内容 |", "| --- |", "| 言語 | Java | 補足 |");
      }
    }
  }
}
