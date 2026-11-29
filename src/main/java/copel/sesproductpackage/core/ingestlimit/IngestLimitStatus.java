package copel.sesproductpackage.core.ingestlimit;

import copel.sesproductpackage.core.unit.IngestLimitLevel;
import lombok.Value;

/**
 * 月次取込上限に対する、テナントの取込状況の結果.
 *
 * <p>Web API（Api003・ApiBase）や取込の入口が、停止するかどうかと、画面に出す件数・上限を受け取るための値である。件数が読めなかった（fail-open）場合は {@code
 * count} が null で、区分は {@link IngestLimitLevel#NONE} になる。呼び出し側は、件数が分からない状態を停止しない扱いとする。
 * 無制限のテナントは件数を読まないため、 {@code count} と {@code monthlyIngestLimit} は null になる。
 *
 * @author Copel Co., Ltd.
 */
@Value
public class IngestLimitStatus {

  /** 取込状況の区分。 */
  IngestLimitLevel level;

  /** 当月の件数（EMAIL・LINE・WEB の合計）。件数を読まなかった・読めなかった場合は null。 */
  Long count;

  /** 上限。無制限の場合は null。 */
  Long monthlyIngestLimit;

  /**
   * 取込が停止中かを判定します.
   *
   * @return 区分が {@link IngestLimitLevel#STOPPED} の場合 true
   */
  public boolean isStopped() {
    return level == IngestLimitLevel.STOPPED;
  }
}
