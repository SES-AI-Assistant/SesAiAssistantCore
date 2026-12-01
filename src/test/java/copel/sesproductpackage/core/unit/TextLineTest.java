package copel.sesproductpackage.core.unit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link TextLine} の単体テスト。 */
class TextLineTest {

  @Nested
  class isBlank {

    @Nested
    class 正常系 {

      /**
       * 空白だけの行を空白の行として判定することを確かめる。 本文に意味のない空白の行を、読み取りの前に取り除くためである。
       *
       * @given 行が半角の空白3つだけの " "
       * @when isBlank を実行する
       * @then trueを返す
       */
      @Test
      void 空白だけの行の場合_trueを返す() {
        assertThat(new TextLine("   ").isBlank()).isTrue();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 空の行を空白の行として判定することを確かめる。 本文の区切りに入る空の行も、取り除く対象にするためである。
       *
       * @given 行が空文字
       * @when isBlank を実行する
       * @then trueを返す
       */
      @Test
      void 空の行の場合_trueを返す() {
        assertThat(new TextLine("").isBlank()).isTrue();
      }

      /**
       * 文字がある行は空白の行として判定しないことを確かめる。 本文の内容を誤って取り除かないためである。
       *
       * @given 行が "本文"
       * @when isBlank を実行する
       * @then falseを返す
       */
      @Test
      void 文字がある行の場合_falseを返す() {
        assertThat(new TextLine("本文").isBlank()).isFalse();
      }
    }
  }

  @Nested
  class isEmptyTableRow {

    @Nested
    class 正常系 {

      /**
       * セルがすべて空の表の行を、空の表の行として判定することを確かめる。 表の枠だけの行は中身が無く、読み取りの妨げになるためである。
       *
       * @given 行が "| | |"
       * @when isEmptyTableRow を実行する
       * @then trueを返す
       */
      @Test
      void セルがすべて空の表の行の場合_trueを返す() {
        assertThat(new TextLine("|  |  |").isEmptyTableRow()).isTrue();
      }
    }

    @Nested
    class 境界値 {

      /**
       * セルに文字がある表の行は、空の表の行として判定しないことを確かめる。 一部のセルにだけ内容がある行は、本文の情報を含むため残すためである。
       *
       * @given 行が "| 名前 | |"
       * @when isEmptyTableRow を実行する
       * @then falseを返す
       */
      @Test
      void セルに文字がある表の行の場合_falseを返す() {
        assertThat(new TextLine("| 名前 |  |").isEmptyTableRow()).isFalse();
      }

      /**
       * 縦線だけの行は、中身の無い表の行として判定することを確かめる。 両端の縦線だけで区切られた空のセルとして扱うためである。
       *
       * @given 行が "|"
       * @when isEmptyTableRow を実行する
       * @then trueを返す
       */
      @Test
      void 縦線だけの行の場合_trueを返す() {
        assertThat(new TextLine("|").isEmptyTableRow()).isTrue();
      }

      /**
       * 縦線で始まらない行は、表の行として判定しないことを確かめる。 文中の縦線で本文を誤って消さないためである。
       *
       * @given 行が "本文 | 注記"
       * @when isEmptyTableRow を実行する
       * @then falseを返す
       */
      @Test
      void 表の行でない場合_falseを返す() {
        assertThat(new TextLine("本文 | 注記").isEmptyTableRow()).isFalse();
      }
    }
  }

  @Nested
  class isTableSeparator {

    @Nested
    class 正常系 {

      /**
       * 横線と寄せ記号だけのセルの行を、区切り行として判定することを確かめる。 Markdown の表の見出しと本体の境目を、区切りとして扱うためである。
       *
       * @given 行が "| --- | :--- | ---: |"
       * @when isTableSeparator を実行する
       * @then trueを返す
       */
      @Test
      void 横線と寄せ記号だけのセルの場合_trueを返す() {
        assertThat(new TextLine("| --- | :--- | ---: |").isTableSeparator()).isTrue();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 文字のあるセルを含む行は、区切り行として判定しないことを確かめる。 見出しの文字を区切りとして取り除くと、表の項目が分からなくなるためである。
       *
       * @given 行が "| --- | 名前 |"
       * @when isTableSeparator を実行する
       * @then falseを返す
       */
      @Test
      void 文字のあるセルを含む場合_falseを返す() {
        assertThat(new TextLine("| --- | 名前 |").isTableSeparator()).isFalse();
      }

      /**
       * セルがすべて空の行は、区切り行として判定しないことを確かめる。 区切り行ではなく空の表の行として、別の規則で取り除くためである。
       *
       * @given 行が "| | |"
       * @when isTableSeparator を実行する
       * @then falseを返す
       */
      @Test
      void セルがすべて空の場合_falseを返す() {
        assertThat(new TextLine("|  |  |").isTableSeparator()).isFalse();
      }

      /**
       * 縦線で始まらない横線の行は、表の区切り行として判定しないことを確かめる。 本文の区切り線を、表の区切りとして誤って扱わないためである。
       *
       * @given 行が "--- ---"
       * @when isTableSeparator を実行する
       * @then falseを返す
       */
      @Test
      void 表の行でない場合_falseを返す() {
        assertThat(new TextLine("--- ---").isTableSeparator()).isFalse();
      }
    }
  }

  @Nested
  class isTableRow {

    @Nested
    class 正常系 {

      /**
       * 先頭に縦線がある行を表の行として判定することを確かめる。 連続する Markdown 表ブロックを本文から切り出すためである。
       *
       * @given 行が "| 名前 | 内容 |"
       * @when isTableRow を実行する
       * @then true を返す
       */
      @Test
      void 縦線で始まる行の場合_trueを返す() {
        assertThat(new TextLine("| 名前 | 内容 |").isTableRow()).isTrue();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 先頭に空白があり縦線から始まる行も表の行として判定することを確かめる。 インデントされた Markdown 表も圧縮対象として扱うためである。
       *
       * @given 行が " | 名前 |"
       * @when isTableRow を実行する
       * @then true を返す
       */
      @Test
      void 空白の後に縦線で始まる行の場合_trueを返す() {
        assertThat(new TextLine("  | 名前 |").isTableRow()).isTrue();
      }

      /**
       * 縦線で始まらない行は表の行として判定しないことを確かめる。 本文中の区切り文字を含む通常文を誤って表とみなさないためである。
       *
       * @given 行が "本文 | 注記"
       * @when isTableRow を実行する
       * @then false を返す
       */
      @Test
      void 縦線で始まらない行の場合_falseを返す() {
        assertThat(new TextLine("本文 | 注記").isTableRow()).isFalse();
      }
    }
  }

  @Nested
  class tableCells {

    @Nested
    class 正常系 {

      /**
       * 両端に縦線がある表の行から前後の空白を除いたセル一覧を返すことを確かめる。 列ごとの空セル判定と正規化の基準とするためである。
       *
       * @given 行が "| 名前 | 内容 |"
       * @when tableCells を実行する
       * @then 要素が "名前" と "内容" のセル一覧を返す
       */
      @Test
      void 両端に縦線がある表の行の場合_セル一覧を返す() {
        assertThat(new TextLine("| 名前 | 内容 |").tableCells()).containsExactly("名前", "内容");
      }
    }

    @Nested
    class 境界値 {

      /**
       * 末尾に縦線が欠けた表の行でもセル一覧を返すことを確かめる。 変換結果の形式ゆれがあっても列を抽出するためである。
       *
       * @given 行が "| 名前 | 内容"
       * @when tableCells を実行する
       * @then 要素が "名前" と "内容" のセル一覧を返す
       */
      @Test
      void 末尾に縦線がない表の行の場合_セル一覧を返す() {
        assertThat(new TextLine("| 名前 | 内容").tableCells()).containsExactly("名前", "内容");
      }

      /**
       * 表の行でない場合は空リストを返すことを確かめる。 通常行をセル分割して誤変換しないためである。
       *
       * @given 行が "本文"
       * @when tableCells を実行する
       * @then 空リストを返す
       */
      @Test
      void 表の行でない場合_空リストを返す() {
        assertThat(new TextLine("本文").tableCells()).isEmpty();
      }
    }
  }

  @Nested
  class normalizeTableCells {

    @Nested
    class 正常系 {

      /**
       * ヘッダー行の Unnamed と NaN セルを空欄に正規化することを確かめる。 自動付与された列名と欠損表記を空セルとして統一するためである。
       *
       * @given 行が "| Unnamed: 0 | 氏名 | Unnamed: 12 | NaN |"
       * @when isHeader を true にして normalizeTableCells を実行する
       * @then "| | 氏名 | | |" を返す
       */
      @Test
      void ヘッダー行にUnnamedとNaNがある場合_空欄へ正規化した行を返す() {
        TextLine normalized =
            new TextLine("| Unnamed: 0 | 氏名 | Unnamed: 12 | NaN |").normalizeTableCells(true);

        assertThat(normalized.text()).isEqualTo("|  | 氏名 |  |  |");
      }

      /**
       * データ行では NaN のみを空欄へ正規化し、Unnamed: 0 は残すことを確かめる。 データセルに出現した実テキストを誤って消さないためである。
       *
       * @given 行が "| NaN | 山田 | Unnamed: 0 |"
       * @when isHeader を false にして normalizeTableCells を実行する
       * @then "| | 山田 | Unnamed: 0 |" を返す
       */
      @Test
      void データ行にNaNとUnnamedがある場合_NaNだけを空欄へ正規化した行を返す() {
        TextLine normalized = new TextLine("| NaN | 山田 | Unnamed: 0 |").normalizeTableCells(false);

        assertThat(normalized.text()).isEqualTo("|  | 山田 | Unnamed: 0 |");
      }
    }

    @Nested
    class 境界値 {

      /**
       * ヘッダー行であっても非負整数でない Unnamed 表記は正規化しないことを確かめる。 仕様外の文字列を誤って空欄に置換しないためである。
       *
       * @given 行が "| Unnamed: abc | Unnamed: -1 |"
       * @when isHeader を true にして normalizeTableCells を実行する
       * @then 元のインスタンスを返す
       */
      @Test
      void ヘッダー行で非負整数でないUnnamedの場合_元のインスタンスを返す() {
        TextLine line = new TextLine("| Unnamed: abc | Unnamed: -1 |");

        assertThat(line.normalizeTableCells(true)).isSameAs(line);
      }

      /**
       * 区切り行や表以外の行は正規化せず元のインスタンスを返すことを確かめる。 表の区切り記号や通常本文を壊さないためである。
       *
       * @given 区切り行 "| --- | --- |" と非表行 "NaN Unnamed: 0"
       * @when isHeader を true にして normalizeTableCells を実行する
       * @then どちらも元のインスタンスを返す
       */
      @Test
      void 区切り行または非表行の場合_元のインスタンスを返す() {
        TextLine separator = new TextLine("| --- | --- |");
        TextLine plain = new TextLine("NaN Unnamed: 0");

        assertThat(separator.normalizeTableCells(true)).isSameAs(separator);
        assertThat(plain.normalizeTableCells(true)).isSameAs(plain);
      }
    }
  }

  @Nested
  class withoutColumns {

    @Nested
    class 正常系 {

      /**
       * 指定した列番号を除いた行を返すことを確かめる。 全行が空の列を表から圧縮除去するためである。
       *
       * @given 行が "| 項目 | | 内容 |"、除去対象が列 1
       * @when withoutColumns を実行する
       * @then "| 項目 | 内容 |" を返す
       */
      @Test
      void 空列が指定された場合_その列を除いた行を返す() {
        assertThat(new TextLine("| 項目 |  | 内容 |").withoutColumns(Set.of(1)).map(TextLine::text))
            .contains("| 項目 | 内容 |");
      }
    }

    @Nested
    class 境界値 {

      /**
       * 除去対象が空集合の場合は元の行を返すことを確かめる。 不要な再生成を避けて元の行を保つためである。
       *
       * @given 行が "| 項目 | 内容 |"、除去対象が空集合
       * @when withoutColumns を実行する
       * @then 元の行を含む Optional を返す
       */
      @Test
      void 除去対象が空の場合_元の行を含むOptionalを返す() {
        TextLine line = new TextLine("| 項目 | 内容 |");

        assertThat(line.withoutColumns(Set.of())).containsSame(line);
      }

      /**
       * すべての列が除去対象の場合は空の Optional を返すことを確かめる。 空の行だけが残らないように取り除くためである。
       *
       * @given 行が "| | |"、除去対象が列 0 と列 1
       * @when withoutColumns を実行する
       * @then 空の Optional を返す
       */
      @Test
      void すべての列が除去された場合_空を返す() {
        assertThat(new TextLine("|  |  |").withoutColumns(Set.of(0, 1))).isEmpty();
      }

      /**
       * 表の行でない場合は元の行を返すことを確かめる。 表以外の本文に列除去が影響しないようにするためである。
       *
       * @given 行が "本文"、除去対象が列 0
       * @when withoutColumns を実行する
       * @then 元の行を含む Optional を返す
       */
      @Test
      void 表の行でない場合_元の行を含むOptionalを返す() {
        TextLine line = new TextLine("本文");

        assertThat(line.withoutColumns(Set.of(0))).containsSame(line);
      }
    }
  }
}
