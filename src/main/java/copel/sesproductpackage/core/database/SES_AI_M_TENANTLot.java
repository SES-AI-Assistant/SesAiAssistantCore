package copel.sesproductpackage.core.database;

import copel.sesproductpackage.core.api.gpt.schema.entity.MatchEvaluateResponseSchema.EvaluateType;
import copel.sesproductpackage.core.database.base.EntityLotBase;
import copel.sesproductpackage.core.unit.OriginalDateTime;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * 【Lotクラス】 テナント情報マスタ(SES_AI_M_TENANT)テーブル.
 *
 * @author Copel Co., Ltd.
 */
public class SES_AI_M_TENANTLot extends EntityLotBase<SES_AI_M_TENANT> {
  /** 全件SELECT文. */
  private static final String SELECT_ALL_SQL =
      "SELECT tenant_id, tenant_name, tenant_status_cd, match_must_level, match_want_level, "
          + "register_date, register_user, monthly_ingest_limit FROM SES_AI_M_TENANT";

  public SES_AI_M_TENANTLot() {
    super();
  }

  @Override
  protected String getSelectAllSql() {
    return SELECT_ALL_SQL;
  }

  @Override
  public void selectAll(final Connection connection, final String tenantId) throws SQLException {
    this.entityLot = new ArrayList<>();
    List<SES_AI_M_TENANT> results =
        executeQuery(
            connection,
            SELECT_ALL_SQL,
            tenantId,
            this::mapResultSet,
            (stmt, paramIndex) -> paramIndex);
    this.entityLot.addAll(results);
  }

  /**
   * 全レコードを取得する（WithoutTenantFilter - バッチ処理専用）.
   *
   * <p>⚠️ このメソッドは全テナント対象です。 バッチ処理専用。コードレビュー必須。
   *
   * @param connection DBコネクション
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public void selectAllWithoutTenantFilter(final Connection connection) throws SQLException {
    this.entityLot = new ArrayList<>();
    List<SES_AI_M_TENANT> results =
        executeQueryWithoutTenantFilter(
            connection, SELECT_ALL_SQL, this::mapResultSet, (stmt, paramIndex) -> paramIndex);
    this.entityLot.addAll(results);
  }

  @Override
  protected SES_AI_M_TENANT mapResultSet(ResultSet resultSet) throws SQLException {
    String tenantId = resultSet.getString("tenant_id");
    SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(tenantId);
    tenant.setTenantName(resultSet.getString("tenant_name"));
    tenant.setTenantStatusCd(resultSet.getString("tenant_status_cd"));
    String mustLevel = resultSet.getString("match_must_level");
    tenant.setMatchMustLevel(mustLevel == null ? null : EvaluateType.valueOf(mustLevel));
    String wantLevel = resultSet.getString("match_want_level");
    tenant.setMatchWantLevel(wantLevel == null ? null : EvaluateType.valueOf(wantLevel));
    tenant.setRegisterDate(new OriginalDateTime(resultSet.getString("register_date")));
    tenant.setRegisterUser(resultSet.getString("register_user"));
    tenant.setMonthlyIngestLimit(
        resultSet.getObject("monthly_ingest_limit") != null
            ? resultSet.getLong("monthly_ingest_limit")
            : null);
    return tenant;
  }
}
