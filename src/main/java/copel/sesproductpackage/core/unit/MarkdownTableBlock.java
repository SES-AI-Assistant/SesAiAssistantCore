package copel.sesproductpackage.core.unit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 連続する Markdown 表の行ブロックを表すクラス.
 *
 * <p>表ブロック内の各行について {@code NaN} セルとヘッダー行の {@code Unnamed: <非負整数>} を空欄へ正規化し、
 * 区切り行を除く全行で空セルとなる列をブロック全体から圧縮・除去する。
 *
 * @author Copel Co., Ltd.
 */
public final class MarkdownTableBlock {

  /** 連続する表の行の一覧。 */
  private final List<TextLine> rows;

  /**
   * コンストラクタ.
   *
   * @param rows 連続する表の行の一覧
   */
  public MarkdownTableBlock(final List<TextLine> rows) {
    this.rows = List.copyOf(rows);
  }

  /**
   * 表のセル正規化と空セル列の圧縮を行った行の一覧を返します.
   *
   * <p>区切り行しか存在しないブロックでは列の空判定を行わず、すべての列を残す。 すべての列が空セル列として除去された場合は空リストを返す。
   *
   * @return 正規化および列圧縮後の行の一覧
   */
  public List<TextLine> normalizeAndCompress() {
    if (this.rows.isEmpty()) {
      return List.of();
    }
    List<TextLine> normalized = new ArrayList<>(this.rows.size());
    int maxColumns = 0;
    boolean hasNonSeparatorRow = false;
    for (int i = 0; i < this.rows.size(); i++) {
      TextLine row = this.rows.get(i);
      boolean isHeader =
          !row.isTableSeparator()
              && i + 1 < this.rows.size()
              && this.rows.get(i + 1).isTableSeparator();
      TextLine normalizedRow = row.normalizeTableCells(isHeader);
      normalized.add(normalizedRow);
      maxColumns = Math.max(maxColumns, normalizedRow.tableCells().size());
      if (!normalizedRow.isTableSeparator()) {
        hasNonSeparatorRow = true;
      }
    }

    Set<Integer> emptyColumnIndices = new HashSet<>();
    if (hasNonSeparatorRow) {
      for (int col = 0; col < maxColumns; col++) {
        boolean allBlank = true;
        for (TextLine row : normalized) {
          if (row.isTableSeparator()) {
            continue;
          }
          List<String> cells = row.tableCells();
          if (col < cells.size() && !cells.get(col).isBlank()) {
            allBlank = false;
            break;
          }
        }
        if (allBlank) {
          emptyColumnIndices.add(col);
        }
      }
    }

    List<TextLine> compressed = new ArrayList<>(normalized.size());
    for (TextLine row : normalized) {
      row.withoutColumns(emptyColumnIndices).ifPresent(compressed::add);
    }
    return compressed;
  }
}
