package copel.sesproductpackage.core.database;

import copel.sesproductpackage.core.database.base.EntityLotBase;
import copel.sesproductpackage.core.unit.OriginalDateTime;
import copel.sesproductpackage.core.unit.Permission;
import copel.sesproductpackage.core.unit.Plan;
import copel.sesproductpackage.core.unit.Role;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * 【Entityクラス】 システムユーザーマスタ(SES_AI_WEBAPP_M_USER)テーブルのLotクラス.
 *
 * @author Copel Co., Ltd.
 */
public class SES_AI_WEBAPP_M_USERLot extends EntityLotBase<SES_AI_WEBAPP_M_USER> {
  /** 全件SELECT文. */
  private static final String SELECT_ALL_SQL =
      "SELECT user_id, user_name, role_cd, plan_cd, register_date, register_user, tenant_id FROM "
          + "SES_AI_WEBAPP_M_USER";

  public SES_AI_WEBAPP_M_USERLot() {
    super();
  }

  @Override
  protected String getSelectAllSql() {
    return SELECT_ALL_SQL;
  }

  @Override
  public void selectAll(final Connection connection, final String tenantId) throws SQLException {
    this.entityLot = new ArrayList<>();
    List<SES_AI_WEBAPP_M_USER> results =
        executeQuery(
            connection,
            SELECT_ALL_SQL,
            tenantId,
            this::mapResultSet,
            (stmt, paramIndex) -> paramIndex);
    this.entityLot.addAll(results);
  }

  /**
   * テナントのユーザーのうち、指定の権限を持つユーザーだけを読み込みます.
   *
   * <p>ロールの番号は直接書かず、{@link Role#getPermissions()} で権限を判定する。ロールが未設定（NULL
   * や未知のコード）のユーザーは権限を持たないため除外する。 読み込みは {@link #selectAll(Connection, String)}
   * を使い、テナントIDの条件で絞り込んだ結果から権限で除外する。
   *
   * @param connection DBコネクション
   * @param tenantId テナントID。他テナントのユーザーを含めないために条件に使う
   * @param permission 必要な権限
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public void selectByPermission(
      final Connection connection, final String tenantId, final Permission permission)
      throws SQLException {
    selectAll(connection, tenantId);
    removeIf(
        user -> user.getRole() == null || !user.getRole().getPermissions().contains(permission));
  }

  /**
   * 全レコードを取得する（WithoutTenantFilter - バッチ処理専用）.
   *
   * <p>⚠️ このメソッドは全テナント対象です。 バッチ処理専用。コードレビュー必須。
   *
   * @param connection DBコネクション
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public void selectAllWithoutTenantId(final Connection connection) throws SQLException {
    this.entityLot = new ArrayList<>();
    List<SES_AI_WEBAPP_M_USER> results =
        executeQueryWithoutTenantFilter(
            connection, SELECT_ALL_SQL, this::mapResultSet, (stmt, paramIndex) -> paramIndex);
    this.entityLot.addAll(results);
  }

  /**
   * 全テナント対象でページング検索する（システム管理者用）.
   *
   * <p>⚠️ このメソッドは全テナント対象です。 システム管理者のみ使用。
   *
   * @param connection DBコネクション
   * @param page ページ番号
   * @param size ページサイズ
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public void selectAllPagedWithoutTenantId(
      final Connection connection, final int page, final int size) throws SQLException {
    this.entityLot = new ArrayList<>();
    requireConnection(connection);

    try (var stmt = connection.createStatement()) {
      // 全件数を取得
      try (var rs = stmt.executeQuery("SELECT COUNT(*) AS cnt FROM SES_AI_WEBAPP_M_USER")) {
        if (rs.next()) {
          this.totalCount = rs.getInt("cnt");
        }
      }
      this.pageSize = size;
      this.currentPageIndex = page;

      // 件数が 0 件の場合は一覧の問い合わせを行わない（出口を1つにするため条件分岐で囲む）
      if (totalCount != 0) {
        // ページング検索
        int offset = (page - 1) * size;
        String sql = SELECT_ALL_SQL + " LIMIT " + size + " OFFSET " + offset;
        List<SES_AI_WEBAPP_M_USER> results =
            executeQueryWithoutTenantFilter(
                connection, sql, this::mapResultSet, (s, paramIndex) -> paramIndex);
        this.entityLot.addAll(results);
      }
    }
  }

  @Override
  protected SES_AI_WEBAPP_M_USER mapResultSet(ResultSet resultSet) throws SQLException {
    SES_AI_WEBAPP_M_USER user = new SES_AI_WEBAPP_M_USER(resultSet.getString("tenant_id"));
    user.setUserId(resultSet.getString("user_id"));
    user.setUserName(resultSet.getString("user_name"));
    user.setRole(Role.getEnum(resultSet.getString("role_cd")));
    user.setPlan(Plan.getEnum(resultSet.getString("plan_cd")));
    user.setRegisterDate(new OriginalDateTime(resultSet.getString("register_date")));
    user.setRegisterUser(resultSet.getString("register_user"));
    return user;
  }
}
