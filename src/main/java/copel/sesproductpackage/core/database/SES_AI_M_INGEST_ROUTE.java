package copel.sesproductpackage.core.database;

import copel.sesproductpackage.core.database.base.Column;
import copel.sesproductpackage.core.database.base.EntityBase;
import copel.sesproductpackage.core.unit.OriginalDateTime;
import java.sql.Connection;
import java.sql.SQLException;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * 【Entityクラス】 テナント取込ルーティングマスタ(SES_AI_M_INGEST_ROUTE)テーブル.
 *
 * @author Copel Co., Ltd.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class SES_AI_M_INGEST_ROUTE extends EntityBase {

  public SES_AI_M_INGEST_ROUTE(String tenantId) {
    super(tenantId);
  }

  /**
   * チャネル種別の列挙型.
   *
   * <p>LINE と EMAIL は取込ルートに登録できる。WEB は月次の取込数の集計専用であり、取込ルートには登録できない（{@link #isRoutable()}）。
   * 月次の集計（SES_AI_TENANT_MONTHLY_INGEST_COUNT）の区分にも同じ列挙を使うため、WEB を含めている。
   */
  public enum ChannelType {
    /** LINE からの取込。取込ルートに登録できる。 */
    LINE("LINE", true),
    /** メールからの取込。取込ルートに登録できる。 */
    EMAIL("EMAIL", true),
    /** Web 画面からの取込。月次の集計専用のため、取込ルートには登録できない。 */
    WEB("WEB", false);

    /** DB と DynamoDB に保存する文字列。 */
    private final String value;

    /** 取込ルートに登録できるかどうか。 */
    private final boolean routable;

    /**
     * コンストラクタ.
     *
     * @param value DB と DynamoDB に保存する文字列
     * @param routable 取込ルートに登録できる場合 true
     */
    ChannelType(final String value, final boolean routable) {
      this.value = value;
      this.routable = routable;
    }

    /**
     * DB と DynamoDB に保存する文字列を返します.
     *
     * @return 保存する文字列
     */
    public String getValue() {
      return value;
    }

    /**
     * 取込ルートに登録できるチャネル種別かを判定します.
     *
     * <p>WEB は月次の取込数の集計専用であり、取込ルートに登録させない。登録の入口（Web API）では、この判定が false の値を 400 で拒否する。
     *
     * @return 取込ルートに登録できる場合 true（LINE・EMAIL）。WEB は false
     */
    public boolean isRoutable() {
      return routable;
    }

    /**
     * 文字列の値に対応するチャネル種別を返します。
     *
     * <p>DB からの読み取りでは WEB も対応する種別として返す。取込ルートに登録できるかは {@link #isRoutable()} で判定する。
     *
     * @param value チャネル種別の値
     * @return 対応するチャネル種別
     * @throws IllegalArgumentException 対応しない値の場合
     */
    public static ChannelType fromValue(String value) {
      for (ChannelType ct : ChannelType.values()) {
        if (ct.value.equals(value)) {
          return ct;
        }
      }
      throw new IllegalArgumentException("Invalid channel type: " + value);
    }
  }

  /** INSERT文. */
  private static final String INSERT_SQL =
      "INSERT INTO SES_AI_M_INGEST_ROUTE (channel_type, route_key, register_date, register_user) "
          + "VALUES (?, ?, ?, ?)";

  /** SELECT文（tenantId フィルタなし、テンプレートメソッドが自動追加する）. */
  private static final String SELECT_SQL =
      "SELECT channel_type, route_key, register_date, register_user FROM SES_AI_M_INGEST_ROUTE "
          + "WHERE channel_type = ? AND route_key = ?";

  /**
   * UPDATE文（tenantId 条件を含む）.
   *
   * <p>UPDATE 用の実行テンプレートは TenantFilterSql を通さず、tenant_id の条件を SQL に手書きする。テンプレートは条件を自動で付けないため。
   */
  private static final String UPDATE_SQL =
      "UPDATE SES_AI_M_INGEST_ROUTE SET register_user = ? WHERE channel_type = ? AND route_key = ? "
          + "AND tenant_id = ?";

  /**
   * DELETE文（tenantId 条件を含む）.
   *
   * <p>DELETE 用の実行テンプレートは TenantFilterSql を通さず、tenant_id の条件を SQL に手書きする。テンプレートは条件を自動で付けないため。
   */
  private static final String DELETE_SQL =
      "DELETE FROM SES_AI_M_INGEST_ROUTE WHERE channel_type = ? AND route_key = ? AND tenant_id = "
          + "?";

  /** 【PK】 チャネル種別 / channel_type */
  @Column(required = true, primary = true, physicalName = "channel_type", logicalName = "チャネル種別")
  private ChannelType channelType;

  /** 【PK】 ルートキー / route_key */
  @Column(required = true, primary = true, physicalName = "route_key", logicalName = "ルートキー")
  private String routeKey;

  @Override
  public int insert(Connection connection) throws SQLException {
    return executeInsert(
        connection,
        INSERT_SQL,
        this.tenantId,
        (stmt) -> {
          stmt.setString(1, this.channelType == null ? null : this.channelType.getValue());
          stmt.setString(2, this.routeKey);
          stmt.setTimestamp(3, this.registerDate == null ? null : this.registerDate.toTimestamp());
          stmt.setString(4, this.registerUser);
        },
        "SES_AI_M_INGEST_ROUTE.insert");
  }

  @Override
  public boolean selectByPk(Connection connection) throws SQLException {
    if (this.channelType == null || this.routeKey == null) {
      return false;
    }
    return executeSelectByPk(
        connection,
        SELECT_SQL,
        this.tenantId,
        (stmt) -> {
          stmt.setString(1, this.channelType.getValue());
          stmt.setString(2, this.routeKey);
        },
        (rs) -> {
          this.channelType = ChannelType.fromValue(rs.getString("channel_type"));
          this.routeKey = rs.getString("route_key");
          this.registerDate = new OriginalDateTime(rs.getString("register_date"));
          this.registerUser = rs.getString("register_user");
        },
        "SES_AI_M_INGEST_ROUTE.selectByPk");
  }

  @Override
  public boolean updateByPk(Connection connection) throws SQLException {
    if (this.channelType == null || this.routeKey == null) {
      return false;
    }
    return executeUpdateByPkWithoutTenantFilter(
        connection,
        UPDATE_SQL,
        (stmt) -> {
          stmt.setString(1, this.registerUser);
          stmt.setString(2, this.channelType.getValue());
          stmt.setString(3, this.routeKey);
          stmt.setString(4, this.tenantId);
        },
        "SES_AI_M_INGEST_ROUTE.updateByPk");
  }

  @Override
  public boolean deleteByPk(Connection connection) throws SQLException {
    if (this.channelType == null || this.routeKey == null) {
      return false;
    }
    return executeDeleteByPkWithoutTenantFilter(
        connection,
        DELETE_SQL,
        (stmt) -> {
          stmt.setString(1, this.channelType.getValue());
          stmt.setString(2, this.routeKey);
          stmt.setString(3, this.tenantId);
        },
        "SES_AI_M_INGEST_ROUTE.deleteByPk");
  }

  /**
   * 取込ルートの区分が取込ルートに登録できる種別かを判定します.
   *
   * <p>WEB は月次の取込数の集計専用のため、登録できない。区分が未設定の場合も登録できる種別とは判定しない。判定は {@link ChannelType#isRoutable()}
   * に委譲する。
   *
   * @return 取込ルートに登録できる区分の場合 true。区分が未設定または WEB の場合は false
   */
  public boolean isRoutable() {
    return this.channelType != null && this.channelType.isRoutable();
  }
}
