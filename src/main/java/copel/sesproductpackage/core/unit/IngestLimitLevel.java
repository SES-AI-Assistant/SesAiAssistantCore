package copel.sesproductpackage.core.unit;

import copel.sesproductpackage.core.internal.SesAiAssistantWebAppNotifierRequestEntity;

/**
 * 月次取込上限に対する取込状況の区分.
 *
 * <p>上限（{@code SES_AI_M_TENANT.monthly_ingest_limit}）に対する件数の割合で区分を決める。判定は整数だけで行い、件数 × 100 ≧ 上限 ×
 * 閾値（%） のときに閾値に達したとみなす。小数の割合にすると、上限が 7 のような値で 80% の境界がずれるため、整数の比較にしている。
 *
 * <p>Web API の取込状況（Api003）と、通知の閾値で同じ区分を使う。 {@link #NONE} は閾値を持たず、どの閾値にも達していない状態を表す。
 *
 * @author Copel Co., Ltd.
 */
public enum IngestLimitLevel {
  /** 閾値に達していない（または無制限）。 */
  NONE(0, null, null),
  /** 上限の 80% に達した。 */
  WARN80(80, "ingest-limit-80", "今月の取込数が上限の80%%に達しました（%d件/%d件）。"),
  /** 上限の 90% に達した。 */
  WARN90(90, "ingest-limit-90", "今月の取込数が上限の90%%に達しました（%d件/%d件）。"),
  /** 上限に達し、取込を停止する。 */
  STOPPED(100, "ingest-limit-100", "今月の取込数が上限に達したため、取込を停止しました。");

  /** 閾値（上限に対する百分率）。 */
  private final int thresholdPercent;

  /** 通知のタグ。 NONE は通知しないため null。 */
  private final String notificationTag;

  /** 通知の本文の書式。 %d の順に件数と上限を埋め、本文中の % は %% と書く。停止の本文は件数を含まないため、引数は使われない。 NONE は通知しないため null。 */
  private final String notificationBodyFormat;

  /** 通知のタイトル。 区分によらず同じ文言にする。 */
  private static final String NOTIFICATION_TITLE = "取込上限のお知らせ";

  /** 通知をタップしたときの遷移先。 */
  private static final String NOTIFICATION_URL = "/";

  /**
   * コンストラクタ.
   *
   * @param thresholdPercent 閾値（上限に対する百分率）
   * @param notificationTag 通知のタグ
   * @param notificationBodyFormat 通知の本文の書式
   */
  IngestLimitLevel(
      final int thresholdPercent,
      final String notificationTag,
      final String notificationBodyFormat) {
    this.thresholdPercent = thresholdPercent;
    this.notificationTag = notificationTag;
    this.notificationBodyFormat = notificationBodyFormat;
  }

  /**
   * 件数が、この区分の閾値に達しているかを判定します.
   *
   * <p>件数 × 100 ≧ 上限 × 閾値（%）を整数の比較で判定する。 上限が 0 以下や null の場合は呼び出し側で無制限を判定してから使うこと。 {@link #NONE}
   * の閾値は 0 のため、常に達したとみなす。判定には使わない。
   *
   * @param count 件数
   * @param limit 上限（1 以上）
   * @return 件数が閾値に達している場合 true
   */
  public boolean isReachedBy(final long count, final long limit) {
    return count * 100 >= limit * thresholdPercent;
  }

  /**
   * 通知の本文を作ります.
   *
   * <p>停止の本文は件数と上限を含まないため、引数の件数と上限は使わない。 その場合も引数を受け取るのは、閾値ごとに同じ呼び出し方で本文を作るためである。
   *
   * @param count 件数（加算後）
   * @param limit 上限
   * @return 通知の本文
   */
  public String buildNotificationBody(final long count, final long limit) {
    return String.format(notificationBodyFormat, count, limit);
  }

  /**
   * 通知のタグを返します.
   *
   * @return 通知のタグ。NONE の場合は null
   */
  public String getNotificationTag() {
    return notificationTag;
  }

  /**
   * 1人の利用者に送る通知のリクエストを作ります.
   *
   * <p>タイトル、本文、タグ、遷移先は区分ごとに決まるため、この区分の値から作る。NONE は通知しない区分であり、タグと本文を持たないため呼び出さないこと。
   *
   * @param userId 通知を受け取るユーザーID
   * @param count 件数（加算後）
   * @param limit 上限
   * @return 通知のリクエスト
   */
  public SesAiAssistantWebAppNotifierRequestEntity buildNotificationRequest(
      final String userId, final long count, final long limit) {
    return new SesAiAssistantWebAppNotifierRequestEntity(
        userId,
        NOTIFICATION_TITLE,
        buildNotificationBody(count, limit),
        null,
        null,
        notificationTag,
        NOTIFICATION_URL);
  }
}
