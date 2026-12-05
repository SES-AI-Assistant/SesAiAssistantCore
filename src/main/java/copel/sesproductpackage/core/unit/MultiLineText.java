package copel.sesproductpackage.core.unit;

import copel.sesproductpackage.core.util.OriginalStringUtils;
import java.util.Arrays;
import java.util.List;

/**
 * 改行で区切られた複数行のテキストを表す値オブジェクト.
 *
 * <p>経験・必須スキル・尚可スキル・その他条件などは、登録時に改行区切りの文字列として保存される。一覧として扱う箇所が複数あるため、区切り方をここで一箇所にそろえる。
 *
 * @author Copel Co., Ltd.
 */
public final class MultiLineText {
  /** 改行で区切られたテキスト。null の場合は空の一覧として扱う。 */
  private final String text;

  /**
   * 改行区切りのテキストを生成します.
   *
   * @param text 改行で区切られたテキスト（null 可）
   */
  public MultiLineText(final String text) {
    this.text = text;
  }

  /**
   * 改行で区切った一覧を返します.
   *
   * <p>テキストが null の場合は空の一覧を返す。空文字の場合は、空文字1件を含む一覧になる（String#split の動作）。
   *
   * @return 改行で分けた一覧（テキストが null の場合は空の一覧）
   */
  public List<String> toLines() {
    return this.text == null ? Arrays.asList() : Arrays.asList(this.text.split("\n"));
  }

  /**
   * 指定した文字数（コードポイント数）に収まるよう、行単位で末尾から落としたテキストを返します.
   *
   * <p>先頭から順に、行を改行でつないだ長さが最大文字数に収まる行まで残し、収まらない行以降は後ろの短い行を含めてすべて落とす。
   * 行の途中で切ると、経歴などの1件が欠けた状態で表示・解析されるため、行の途中では切らない。ただし1行目だけで最大文字数を超える場合は、
   * 残せる行が無いので、その行を最大文字数で切る。最大文字数以内のテキストと null は変更しない。
   *
   * @param maxLength 最大文字数（コードポイント数）
   * @return 最大文字数以内に収めたテキスト（null の場合は null）
   */
  public String truncateByLines(final int maxLength) {
    if (this.text == null || this.text.codePointCount(0, this.text.length()) <= maxLength) {
      return this.text;
    }
    final StringBuilder kept = new StringBuilder();
    int keptLines = 0;
    for (final String line : this.toLines()) {
      final String candidate = keptLines == 0 ? line : kept + "\n" + line;
      if (candidate.codePointCount(0, candidate.length()) > maxLength) {
        return keptLines == 0
            ? OriginalStringUtils.truncateByCodePoints(line, maxLength)
            : kept.toString();
      }
      kept.setLength(0);
      kept.append(candidate);
      keptLines++;
    }
    return kept.toString();
  }
}
