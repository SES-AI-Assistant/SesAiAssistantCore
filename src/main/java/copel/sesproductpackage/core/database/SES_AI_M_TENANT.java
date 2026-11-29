package copel.sesproductpackage.core.database;

import com.fasterxml.jackson.core.JsonProcessingException;
import copel.sesproductpackage.core.api.gpt.schema.entity.FilteringRules;
import copel.sesproductpackage.core.api.gpt.schema.entity.MatchEvaluateResponseSchema.EvaluateType;
import copel.sesproductpackage.core.database.base.Column;
import copel.sesproductpackage.core.database.base.EntityBase;
import copel.sesproductpackage.core.internal.SesAiAssistantWebAppNotifierSqsEntity;
import copel.sesproductpackage.core.unit.IngestLimitLevel;
import copel.sesproductpackage.core.unit.OriginalDateTime;
import copel.sesproductpackage.core.unit.Permission;
import copel.sesproductpackage.core.unit.TenantStatus;
import copel.sesproductpackage.core.util.DBConnection;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

/**
 * 【Entityクラス】 テナント情報マスタ(SES_AI_M_TENANT)テーブル.
 *
 * <p>マッチング強度（必須・尚可）は {@link EvaluateType} の列挙名の文字列で保存する。NotMet と NULL は制限なしとして扱う（{@link
 * #toFilteringRules()}）。
 *
 * <p>月次取込上限（{@link
 * #getMonthlyIngestLimit()}）に対する判定と、閾値を跨いだときの通知もこのクラスで行う。上限は自分の列の値であり、判定は自分のメソッドで行う。
 *
 * @author Copel Co., Ltd.
 */
@Slf4j
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class SES_AI_M_TENANT extends EntityBase {

  /**
   * 閾値の判定順（高い順）。複数の閾値を一度に跨いだ場合に、最大の閾値だけを通知するため、高い閾値から調べる。
   *
   * <p>例えば上限 1000 で 750 から 1000 に増えた場合、90% と 80% も跨いでいるが、停止（100%）の1件だけを通知する。
   */
  private static final List<IngestLimitLevel> ALERT_LEVELS_HIGH_FIRST =
      List.of(IngestLimitLevel.STOPPED, IngestLimitLevel.WARN90, IngestLimitLevel.WARN80);

  public SES_AI_M_TENANT(String tenantId) {
    super(tenantId);
  }

  /** INSERT文. */
  private static final String INSERT_SQL =
      "INSERT INTO SES_AI_M_TENANT (tenant_id, tenant_name, tenant_status_cd, match_must_level, "
          + "match_want_level, register_date, register_user, monthly_ingest_limit) "
          + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";

  /** SELECT文. */
  private static final String SELECT_SQL =
      "SELECT tenant_id, tenant_name, tenant_status_cd, match_must_level, match_want_level, "
          + "register_date, register_user, monthly_ingest_limit FROM SES_AI_M_TENANT "
          + "WHERE tenant_id = ?";

  /** UPDATE文. */
  private static final String UPDATE_SQL =
      "UPDATE SES_AI_M_TENANT SET tenant_name = ?, tenant_status_cd = ?, match_must_level = ?, "
          + "match_want_level = ?, monthly_ingest_limit = ? WHERE tenant_id = ?";

  /** DELETE文. */
  private static final String DELETE_SQL = "DELETE FROM SES_AI_M_TENANT WHERE tenant_id = ?";

  /** テナント名 / tenant_name */
  @Column(physicalName = "tenant_name", logicalName = "テナント名")
  private String tenantName;

  /** ステータス区分 / tenant_status_cd */
  @Column(physicalName = "tenant_status_cd", logicalName = "ステータス区分")
  private String tenantStatusCd;

  /** マッチング強度（必須）/ match_must_level. 新規の既定値は FullyMet（DDL の DEFAULT と同じ）。null と NotMet は制限なし。 */
  @Column(physicalName = "match_must_level", logicalName = "マッチング強度（必須）")
  private EvaluateType matchMustLevel = EvaluateType.FullyMet;

  /** マッチング強度（尚可）/ match_want_level. 新規の既定値は NotMet（DDL の DEFAULT と同じで制限なし）。null と NotMet は制限なし。 */
  @Column(physicalName = "match_want_level", logicalName = "マッチング強度（尚可）")
  private EvaluateType matchWantLevel = EvaluateType.NotMet;

  /**
   * 月次取込上限数 / monthly_ingest_limit. NULL は無制限。1 以上の整数で上限とする。0 以下が入っていても無制限として扱う（{@link
   * #isIngestUnlimited()}）。
   */
  @Column(physicalName = "monthly_ingest_limit", logicalName = "月次取込上限数")
  private Long monthlyIngestLimit;

  /**
   * テナント情報を1件登録する。テナントIDが主キーのため、テナント条件は付けない。
   *
   * @param connection DBコネクション
   * @return 登録件数
   * @throws SQLException DB 操作に失敗した場合
   */
  @Override
  public int insert(Connection connection) throws SQLException {
    return executeInsertWithoutTenantFilter(
        connection,
        INSERT_SQL,
        (stmt) -> {
          stmt.setString(1, this.tenantId);
          stmt.setString(2, this.tenantName);
          stmt.setString(3, this.tenantStatusCd);
          stmt.setString(4, this.matchMustLevel == null ? null : this.matchMustLevel.name());
          stmt.setString(5, this.matchWantLevel == null ? null : this.matchWantLevel.name());
          stmt.setTimestamp(6, this.registerDate == null ? null : this.registerDate.toTimestamp());
          stmt.setString(7, this.registerUser);
          stmt.setObject(8, this.monthlyIngestLimit);
        },
        "SES_AI_M_TENANT.insert");
  }

  /**
   * テナントIDが一致するテナント情報を読み込む。
   *
   * @param connection DBコネクション
   * @return 該当行があれば true
   * @throws SQLException DB 操作に失敗した場合
   */
  @Override
  public boolean selectByPk(Connection connection) throws SQLException {
    if (this.tenantId == null) {
      return false;
    }
    return executeSelectByPkWithoutTenantFilter(
        connection,
        SELECT_SQL,
        (stmt) -> stmt.setString(1, this.tenantId),
        (rs) -> {
          this.tenantId = rs.getString("tenant_id");
          this.tenantName = rs.getString("tenant_name");
          this.tenantStatusCd = rs.getString("tenant_status_cd");
          String mustLevel = rs.getString("match_must_level");
          this.matchMustLevel = mustLevel == null ? null : EvaluateType.valueOf(mustLevel);
          String wantLevel = rs.getString("match_want_level");
          this.matchWantLevel = wantLevel == null ? null : EvaluateType.valueOf(wantLevel);
          this.registerDate = new OriginalDateTime(rs.getString("register_date"));
          this.registerUser = rs.getString("register_user");
          this.monthlyIngestLimit =
              rs.getObject("monthly_ingest_limit") != null
                  ? rs.getLong("monthly_ingest_limit")
                  : null;
        },
        "SES_AI_M_TENANT.selectByPk");
  }

  /**
   * テナントIDが一致するテナント情報のテナント名、ステータス区分、マッチング強度を更新する。
   *
   * <p>マッチング強度と月次取込上限も更新するため、呼び出し側は selectByPk で読み込んだ後に変更すること。未設定のまま呼ぶと初期値（上限は NULL）で上書きされる。
   *
   * @param connection DBコネクション
   * @return 更新件数が1件以上の場合 true
   * @throws SQLException DB 操作に失敗した場合
   */
  @Override
  public boolean updateByPk(Connection connection) throws SQLException {
    if (this.tenantId == null) {
      return false;
    }
    return executeUpdateByPkWithoutTenantFilter(
        connection,
        UPDATE_SQL,
        (stmt) -> {
          stmt.setString(1, this.tenantName);
          stmt.setString(2, this.tenantStatusCd);
          stmt.setString(3, this.matchMustLevel == null ? null : this.matchMustLevel.name());
          stmt.setString(4, this.matchWantLevel == null ? null : this.matchWantLevel.name());
          stmt.setObject(5, this.monthlyIngestLimit);
          stmt.setString(6, this.tenantId);
        },
        "SES_AI_M_TENANT.updateByPk");
  }

  /**
   * テナントIDが一致するテナント情報を削除する。
   *
   * @param connection DBコネクション
   * @return 削除件数が1件以上の場合 true
   * @throws SQLException DB 操作に失敗した場合
   */
  @Override
  public boolean deleteByPk(Connection connection) throws SQLException {
    if (this.tenantId == null) {
      return false;
    }
    return executeDeleteByPkWithoutTenantFilter(
        connection,
        DELETE_SQL,
        (stmt) -> stmt.setString(1, this.tenantId),
        "SES_AI_M_TENANT.deleteByPk");
  }

  /**
   * マッチング強度の設定から、AIのマッチ判定に渡すフィルタリングルールを作成する.
   *
   * <p>FullyMet と PartiallyMet はそのまましきい値にする。NotMet、Unknown、NULL は制限なしとして、しきい値を null にする。
   * その他制約の必須フラグは true を設定する。ただし段階Bの MatchEvaluateResponseSchema では参照されず、
   * ChooseBestInfoResponseSchema の getFilteredSortedResults と getBestResult でのみ参照される。
   *
   * @return フィルタリングルール
   */
  public FilteringRules toFilteringRules() {
    EvaluateType must = this.matchMustLevel;
    EvaluateType mustThreshold =
        must == EvaluateType.FullyMet || must == EvaluateType.PartiallyMet ? must : null;
    EvaluateType want = this.matchWantLevel;
    EvaluateType wantThreshold =
        want == EvaluateType.FullyMet || want == EvaluateType.PartiallyMet ? want : null;
    return new FilteringRules(mustThreshold, wantThreshold, true);
  }

  /**
   * テナントが停止中かを判定する。
   *
   * <p>判定は {@link TenantStatus#isSuspended()} に委譲する。停止中のコード値以外は稼働扱いとし、取込を止めない。
   *
   * @return ステータス区分が停止中の場合 true
   */
  public boolean isSuspended() {
    return TenantStatus.getEnum(this.tenantStatusCd).isSuspended();
  }

  /**
   * 月次取込上限が無制限かを判定します.
   *
   * <p>上限が NULL、または 0 以下の場合は無制限とし、停止も通知もしない。DB に 0 以下の値が入っているのは想定外のため、無制限として扱うとともに WARN ログを出す。
   * 上限を誤って 0 にしたテナントを止めないためである。ログは呼ぶたびに出す。
   *
   * @return 上限が NULL または 0 以下の場合 true
   */
  public boolean isIngestUnlimited() {
    if (this.monthlyIngestLimit != null && this.monthlyIngestLimit <= 0) {
      log.warn(
          "月次取込上限が 0 以下のため無制限として扱います: tenantId={}, monthlyIngestLimit={}",
          this.tenantId,
          this.monthlyIngestLimit);
    }
    return this.monthlyIngestLimit == null || this.monthlyIngestLimit <= 0;
  }

  /**
   * 件数から取込状況の区分を判定します.
   *
   * <p>無制限の場合は常に {@link IngestLimitLevel#NONE} を返す。上限に達していれば停止、閾値に達していれば 90% または 80%
   * を返す。閾値は高い順に調べる。
   *
   * @param count 件数（EMAIL・LINE・WEB の合計）
   * @return 取込状況の区分
   */
  public IngestLimitLevel judge(final long count) {
    if (isIngestUnlimited()) {
      return IngestLimitLevel.NONE;
    }
    for (IngestLimitLevel level : ALERT_LEVELS_HIGH_FIRST) {
      if (level.isReachedBy(count, this.monthlyIngestLimit)) {
        return level;
      }
    }
    return IngestLimitLevel.NONE;
  }

  /**
   * 加算の前後で跨いだ閾値のうち最大のものを返します.
   *
   * <p>前の件数で閾値に達しておらず、後の件数で達した閾値を、高い閾値から順に調べる。複数の閾値を跨いでいても、最大の閾値だけを返す。 無制限の場合と、どの閾値も跨がない場合は {@link
   * IngestLimitLevel#NONE} を返す。
   *
   * @param before 加算の前の件数
   * @param after 加算の後の件数
   * @return 跨いだ閾値の区分。跨いでいなければ NONE
   */
  public IngestLimitLevel crossedLevel(final long before, final long after) {
    if (isIngestUnlimited()) {
      return IngestLimitLevel.NONE;
    }
    for (IngestLimitLevel level : ALERT_LEVELS_HIGH_FIRST) {
      if (!level.isReachedBy(before, this.monthlyIngestLimit)
          && level.isReachedBy(after, this.monthlyIngestLimit)) {
        return level;
      }
    }
    return IngestLimitLevel.NONE;
  }

  /**
   * 閾値を跨いだことを、テナントの管理者へ Web Push で通知します.
   *
   * <p>宛先は、このテナントのユーザーのうち {@link Permission#MANAGE_TENANT_SETTINGS} を持つ全員である。1 ユーザーに 1 メッセージを通知用の
   * SQS へ送る。 呼び出し側は {@link #crossedLevel(long, long)} で閾値を跨いだと判定した後に呼ぶ。
   *
   * <p>通知の失敗は取込に影響させない。宛先の取得に失敗した場合と送信に失敗した場合は WARN ログを出すだけで、例外を投げず、再送もしない。
   *
   * <p>二重通知は仕様として許容する。通知済みのフラグを持たないため、並行して実行された 2 つの処理が同じ閾値を跨ぐと、同じ通知が 2 回届くことがある。 通知済みのフラグを DB
   * に持つと、通知の失敗時に通知の記録と送信が食い違うため、割り切っている。
   *
   * <p>上限が有効（NULL ではなく 1 以上）な場合に、閾値の区分で呼ぶ。通知の本文に上限を埋めるため、上限が NULL の状態では呼ばないこと。
   *
   * @param level 跨いだ閾値の区分。NONE は呼ばない
   * @param count 加算後の件数
   */
  public void notifyIngestLimit(final IngestLimitLevel level, final long count) {
    SES_AI_WEBAPP_M_USERLot users = new SES_AI_WEBAPP_M_USERLot();
    try (Connection connection = DBConnection.getConnection()) {
      users.selectByPermission(connection, this.tenantId, Permission.MANAGE_TENANT_SETTINGS);
    } catch (SQLException | ClassNotFoundException | RuntimeException e) {
      // 接続の取得では、接続情報の初期化などで RuntimeException も起こりうるため、まとめて捕まえて取込を止めない
      log.warn(
          "取込上限の通知の宛先を取得できなかったため、通知しません: tenantId={}, tag={}",
          this.tenantId,
          level.getNotificationTag(),
          e);
      return;
    }

    for (SES_AI_WEBAPP_M_USER user : users) {
      try {
        new SesAiAssistantWebAppNotifierSqsEntity(
                level.buildNotificationRequest(user.getUserId(), count, this.monthlyIngestLimit))
            .sendMessage();
      } catch (JsonProcessingException | RuntimeException e) {
        log.warn(
            "取込上限の通知の送信に失敗しました。再送はしません: tenantId={}, userId={}, tag={}",
            this.tenantId,
            user.getUserId(),
            level.getNotificationTag(),
            e);
      }
    }
  }
}
