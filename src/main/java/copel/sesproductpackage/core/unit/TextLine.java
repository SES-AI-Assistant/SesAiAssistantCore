package copel.sesproductpackage.core.unit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * スキルシート本文の1行を表す値オブジェクト. 空白だけの行と、Markdown の表の空の行や区切り行、{@code NaN} セルや未入力ヘッダーを判定・正規化する。
 *
 * <p>表の判定は、前後の空白を除いた行の先頭が縦線（|）で始まる行を表の行とみなす。 表の行でも、セルの内容が無ければ読み取りに不要な行として扱う。
 *
 * @author Copel Co., Ltd.
 */
public final class TextLine {

  /** 表の区切り行のセル。「---」「:---」「---:」「:---:」のように、横線と任意の両端の寄せ記号だけからなる。 */
  private static final Pattern SEPARATOR_CELL = Pattern.compile(":?-+:?");

  /** Excel を pandas で変換した際に未入力のヘッダー列に付く「Unnamed: &lt;非負整数&gt;」を表す正規表現。 */
  private static final Pattern UNNAMED_HEADER_CELL = Pattern.compile("Unnamed:\\s*[0-9]+");

  /** Excel を pandas で変換した際に空セルに出力される表記。 */
  private static final String NAN_CELL = "NaN";

  /** 行の文字列。 */
  private final String text;

  /**
   * コンストラクタ.
   *
   * @param text 行の文字列（改行を含まない）
   */
  public TextLine(final String text) {
    this.text = text;
  }

  /**
   * 行の文字列を返します.
   *
   * @return 行の文字列
   */
  public String text() {
    return this.text;
  }

  /**
   * 空白だけの行かどうかを判定します.
   *
   * @return 空白だけ、または空の行ならtrue
   */
  public boolean isBlank() {
    return this.text.isBlank();
  }

  /**
   * 表の行で、セルの内容がすべて空かどうかを判定します.
   *
   * <p>「| | |」のような行は、表の枠だけで中身が無いため、読み取りの妨げになる行として扱う。
   *
   * @return 表の行でセルがすべて空ならtrue
   */
  public boolean isEmptyTableRow() {
    return isTableRow() && tableCells().stream().allMatch(String::isBlank);
  }

  /**
   * Markdown の表の区切り行かどうかを判定します.
   *
   * <p>「| --- | :--- |」のように、セルの内容が横線と寄せ記号だけで、内容のあるセルが1つ以上ある行を区切り行とする。
   * 内容のないセルだけの行は区切り行ではなく、空の行として扱う。
   *
   * @return 区切り行ならtrue
   */
  public boolean isTableSeparator() {
    if (!isTableRow()) {
      return false;
    }
    List<String> filledCells = tableCells().stream().filter(cell -> !cell.isBlank()).toList();
    return !filledCells.isEmpty()
        && filledCells.stream().allMatch(cell -> SEPARATOR_CELL.matcher(cell).matches());
  }

  /**
   * 行が表の行かどうかを判定します.
   *
   * <p>前後の空白を除いた先頭が縦線（|）であれば表の行とみなす。
   *
   * @return 表の行ならtrue
   */
  public boolean isTableRow() {
    return this.text.strip().startsWith("|");
  }

  /**
   * 表の行を、縦線で区切ったセルの並びとして返します.
   *
   * <p>前後の空白と行頭・行末の縦線を除いてから区切り、各セルの前後の空白を除く。表の行でない場合は空リストを返す。
   *
   * @return セルの並び
   */
  public List<String> tableCells() {
    String stripped = this.text.strip();
    if (!stripped.startsWith("|")) {
      return List.of();
    }
    String body = stripped.substring(1);
    if (body.endsWith("|")) {
      body = body.substring(0, body.length() - 1);
    }
    return Arrays.stream(body.split("\\|", -1)).map(String::strip).toList();
  }

  /**
   * 表の行から「NaN」セルおよびヘッダー行の「Unnamed: &lt;非負整数&gt;」セルを空欄へ正規化した行を返します.
   *
   * <p>表の行でない場合や区切り行の場合、または正規化対象のセルが無い場合は、元の空白や書式を保つため自身をそのまま返す。
   *
   * @param isHeader ヘッダー行（直後に区切り行が続く行）ならtrue
   * @return 正規化後の行
   */
  public TextLine normalizeTableCells(final boolean isHeader) {
    if (!isTableRow() || isTableSeparator()) {
      return this;
    }
    List<String> cells = tableCells();
    List<String> normalized = new ArrayList<>(cells.size());
    boolean changed = false;
    for (String cell : cells) {
      if (NAN_CELL.equals(cell) || isHeader && UNNAMED_HEADER_CELL.matcher(cell).matches()) {
        normalized.add("");
        changed = true;
      } else {
        normalized.add(cell);
      }
    }
    if (!changed) {
      return this;
    }
    return new TextLine("| " + String.join(" | ", normalized) + " |");
  }

  /**
   * 指定された空セル列を除いた新しい表の行を返します.
   *
   * <p>表の行でない場合や除去される列が無い場合は自身をそのまま返す。すべての列が除去された場合は空を返す。
   *
   * @param emptyColumnIndices 除去する列番号（0始まり）の集合
   * @return 列除去後の行。すべての列が除去された場合は空
   */
  public Optional<TextLine> withoutColumns(final Set<Integer> emptyColumnIndices) {
    if (!isTableRow()) {
      return Optional.of(this);
    }
    List<String> cells = tableCells();
    List<String> kept = new ArrayList<>(cells.size());
    boolean removed = false;
    for (int i = 0; i < cells.size(); i++) {
      if (emptyColumnIndices.contains(i)) {
        removed = true;
      } else {
        kept.add(cells.get(i));
      }
    }
    if (kept.isEmpty()) {
      return Optional.empty();
    }
    if (!removed) {
      return Optional.of(this);
    }
    return Optional.of(new TextLine("| " + String.join(" | ", kept) + " |"));
  }
}
