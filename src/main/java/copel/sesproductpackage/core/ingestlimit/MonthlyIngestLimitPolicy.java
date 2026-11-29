package copel.sesproductpackage.core.ingestlimit;

import copel.sesproductpackage.core.database.SES_AI_TENANT_MONTHLY_INGEST_COUNT;
import copel.sesproductpackage.core.unit.IngestLimitLevel;
import copel.sesproductpackage.core.unit.OriginalDateTime;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

/**
 * テナントの月次取込上限の判定クラス.
 *
 * <p>上限（NULL 可）を属性に持ち、件数から取込状況の区分を返す。上限が NULL または 0 以下の場合は無制限とし、停止も通知もしない。DB に 0
 * 以下の値が入っているのは想定外のため、無制限として扱うとともに WARN ログを出す（上限を誤って 0 にしたテナントを止めないため）。
 *
 * <p>件数の読み取りに失敗した場合は、取込を通す（fail-open）。読み取りの例外を捕まえるのはこのクラスの {@link #evaluate()} だけで、呼び出し側では
 * try-catch を置かない。
 *
 * @author Copel Co., Ltd.
 */
@Slf4j
public class MonthlyIngestLimitPolicy {

  /**
   * 閾値の判定順（高い順）。複数の閾値を一度に跨いだ場合に、最大の閾値だけを通知するため、高い閾値から調べる。
   *
   * <p>例えば上限 1000 で 750 から 1000 に増えた場合、90% と 80% も跨いでいるが、停止（100%）の1件だけを通知する。
   */
  private static final List<IngestLimitLevel> ALERT_LEVELS_HIGH_FIRST =
      List.of(IngestLimitLevel.STOPPED, IngestLimitLevel.WARN90, IngestLimitLevel.WARN80);

  /** テナントID。件数の読み取りと WARN ログに使う。 */
  private final String tenantId;

  /** 月次取込上限。NULL は無制限。 */
  private final Long monthlyIngestLimit;

  /**
   * コンストラクタ.
   *
   * <p>上限が 0 以下の場合は、無制限として扱うことを WARN ログに残す。DB の値が想定外であることを運用で気付けるようにするためである。
   *
   * @param tenantId テナントID
   * @param monthlyIngestLimit 月次取込上限（NULL は無制限）
   */
  public MonthlyIngestLimitPolicy(final String tenantId, final Long monthlyIngestLimit) {
    this.tenantId = tenantId;
    this.monthlyIngestLimit = monthlyIngestLimit;
    if (monthlyIngestLimit != null && monthlyIngestLimit <= 0) {
      log.warn(
          "月次取込上限が 0 以下のため無制限として扱います: tenantId={}, monthlyIngestLimit={}",
          tenantId,
          monthlyIngestLimit);
    }
  }

  /**
   * 上限が無制限かを判定します.
   *
   * @return 上限が NULL または 0 以下の場合 true
   */
  public boolean isUnlimited() {
    return monthlyIngestLimit == null || monthlyIngestLimit <= 0;
  }

  /**
   * 上限を返します.
   *
   * @return 月次取込上限。NULL は無制限
   */
  public Long getMonthlyIngestLimit() {
    return monthlyIngestLimit;
  }

  /**
   * 件数から取込状況の区分を判定します.
   *
   * <p>無制限の場合は常に {@link IngestLimitLevel#NONE} を返す。上限に達していれば停止、閾値に達していれば 90% または 80% を返す。
   *
   * @param count 件数（EMAIL・LINE・WEB の合計）
   * @return 取込状況の区分
   */
  public IngestLimitLevel judge(final long count) {
    if (isUnlimited()) {
      return IngestLimitLevel.NONE;
    }
    for (IngestLimitLevel level : ALERT_LEVELS_HIGH_FIRST) {
      if (level.isReachedBy(count, monthlyIngestLimit)) {
        return level;
      }
    }
    return IngestLimitLevel.NONE;
  }

  /**
   * 加算の前後で跨いだ閾値のうち最大のものを返します.
   *
   * <p>前の件数で閾値に達しておらず、後の件数で達した閾値を、高い閾値から順に調べる。 複数の閾値を跨いでいても、最大の閾値だけを返す。無制限の場合と、どの閾値も跨がない場合は {@link
   * IngestLimitLevel#NONE} を返す。
   *
   * @param before 加算の前の件数
   * @param after 加算の後の件数
   * @return 跨いだ閾値の区分。跨いでいなければ NONE
   */
  public IngestLimitLevel crossedLevel(final long before, final long after) {
    if (isUnlimited()) {
      return IngestLimitLevel.NONE;
    }
    for (IngestLimitLevel level : ALERT_LEVELS_HIGH_FIRST) {
      if (!level.isReachedBy(before, monthlyIngestLimit)
          && level.isReachedBy(after, monthlyIngestLimit)) {
        return level;
      }
    }
    return IngestLimitLevel.NONE;
  }

  /**
   * 現在の月（JST）の件数を読み、取込状況を判定します.
   *
   * <p>無制限の場合は件数を読まず、区分は NONE・件数は null になる。有効な上限の場合は、EMAIL・LINE・WEB の当月の件数を読んで判定する。 件数の読み取りに失敗した場合は
   * WARN ログを出し、区分は NONE・件数は null にする（fail-open。取込を止めない）。
   *
   * @return 取込状況
   */
  public IngestLimitStatus evaluate() {
    if (isUnlimited()) {
      return new IngestLimitStatus(IngestLimitLevel.NONE, null, null);
    }
    String yearMonth = new OriginalDateTime().getYYYYMM();
    long count;
    try {
      count = SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfMonth(tenantId, yearMonth);
    } catch (RuntimeException e) {
      log.warn(
          "月次取込数の読み取りに失敗したため、取込を通します（fail-open）: tenantId={}, yearMonth={}",
          tenantId,
          yearMonth,
          e);
      return new IngestLimitStatus(IngestLimitLevel.NONE, null, monthlyIngestLimit);
    }
    return new IngestLimitStatus(judge(count), count, monthlyIngestLimit);
  }
}
