package copel.sesproductpackage.core.database;

import copel.sesproductpackage.core.database.base.EntityLotBase;
import copel.sesproductpackage.core.unit.OriginalDateTime;
import copel.sesproductpackage.core.unit.Vector;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * 【Entityクラス】 スキルシート情報(SES_AI_T_SKILLSHEET)テーブルのLotクラス.
 *
 * @author Copel Co., Ltd.
 */
public class SES_AI_T_SKILLSHEETLot extends EntityLotBase<SES_AI_T_SKILLSHEET> {

  /** SELECT文(file_name検索). */
  private static final String SELECT_BY_FILE_NAME_SQL =
      "SELECT from_group, from_id, from_name, file_id, file_name, file_content, "
          + "file_content_summary, register_date, register_user, ttl, tenant_id FROM "
          + "SES_AI_T_SKILLSHEET WHERE file_name = ?";

  /** 類似度閾値ベクトル検索用SQL（ページング用・LIMIT/OFFSET除外）. */
  private static final String RETRIEVE_WITH_THRESHOLD_SQL_WITHOUT_LIMIT =
      "SELECT from_group, from_id, from_name, file_id, file_name, file_content, "
          + "file_content_summary, register_date, register_user, ttl, "
          + "vector_data <=> ?::vector AS "
          + "distance, tenant_id FROM SES_AI_T_SKILLSHEET WHERE 1 - (vector_data <=> "
          + "?::vector) >= ? ORDER BY distance ASC";

  /** 期限切れスキルシート取得SQL前半（テナントIDなし、バッチ用）. */
  private static final String SELECT_EXPIRED_SKILLSHEETS_WITHOUT_TENANT_PREFIX =
      "SELECT from_group, from_id, from_name, file_id, file_name, file_content, "
          + "file_content_summary, register_date, register_user, ttl, tenant_id "
          + "FROM SES_AI_T_SKILLSHEET "
          + "WHERE ((ttl IS NOT NULL AND ttl < NOW()) "
          + "   OR (ttl IS NULL AND register_date IS NOT NULL AND (register_date + INTERVAL '";

  /**
   * 期限切れスキルシート取得SQL後半（テナントIDなし、バッチ用）.
   *
   * <p>ウォッチ中のスキルシート（対象IDがファイルID）は除外する。ウォッチの ttl が切れるまで残し、ウォッチ中に消えて表示できなくなるのを防ぐため。同じテナントの、ttl
   * が現在時刻より後のウォッチだけを対象にする。
   */
  private static final String SELECT_EXPIRED_SKILLSHEETS_WITHOUT_TENANT_SUFFIX =
      " days') < NOW())) "
          + "  AND NOT EXISTS (SELECT 1 FROM SES_AI_T_WATCH w "
          + "WHERE w.target_id = SES_AI_T_SKILLSHEET.file_id "
          + "AND w.target_type = 'SKILLSHEET' "
          + "AND w.tenant_id = SES_AI_T_SKILLSHEET.tenant_id "
          + "AND w.ttl IS NOT NULL AND w.ttl > NOW()) "
          + "ORDER BY register_date ASC, file_id ASC "
          + "LIMIT ? OFFSET ?";

  /** 要員に紐づくスキルシート取得SQL（テナントIDなし、バッチ用）. */
  private static final String SELECT_BUNDLED_WITH_PERSON_WITHOUT_TENANT_SQL =
      "SELECT from_group, from_id, from_name, file_id, file_name, file_content, "
          + "file_content_summary, register_date, register_user, ttl, tenant_id "
          + "FROM SES_AI_T_SKILLSHEET "
          + "WHERE from_group = ? AND from_id = ? AND DATE(register_date) = DATE(?) "
          + "AND tenant_id = ?";

  /**
   * 同じ送信者の、要員に紐づいていないスキルシートを登録日時の新しい順に取得するSQL（テナント条件は TenantFilterSql が付ける）.
   *
   * <p>要員の file_id に同じ値が無いスキルシートだけを残すため、LEFT JOIN で要員を結び、結びつく要員が無い行に絞る。 結合の条件に要員のテナントも入れ、別テナントの要員の
   * file_id では除かないようにする。 副問い合わせを使わないのは、TenantFilterSql が括弧の中の副問い合わせを拒否するためである。
   */
  private static final String SELECT_UNLINKED_BY_SENDER_SQL =
      "SELECT s.from_group, s.from_id, s.from_name, s.file_id, s.file_name, s.file_content, "
          + "s.file_content_summary, s.register_date, s.register_user, s.ttl, s.tenant_id "
          + "FROM SES_AI_T_SKILLSHEET s "
          + "LEFT JOIN SES_AI_T_PERSON p ON p.file_id = s.file_id "
          + "WHERE s.from_group = ? AND s.from_id = ? AND s.from_group <> ? "
          + "AND s.register_date >= ? AND p.person_id IS NULL "
          + "ORDER BY s.register_date DESC";

  /** コンストラクタ. */
  public SES_AI_T_SKILLSHEETLot() {
    super();
  }

  /** SELECT_ALL_SQL - 全件取得（登録日降順）. */
  private static final String SELECT_ALL_SQL =
      "SELECT from_group, from_id, from_name, file_id, file_name, file_content, "
          + "file_content_summary, register_date, register_user, ttl, tenant_id FROM "
          + "SES_AI_T_SKILLSHEET ORDER BY register_date DESC";

  @Override
  protected String getSelectAllSql() {
    return SELECT_ALL_SQL;
  }

  /**
   * LLMに最もマッチするスキルシートのファイルIDを選出させるための文章に変換する.
   *
   * @return 変換後の文章
   */
  public String toSkillSheetSelectionText() {
    StringBuilder result = new StringBuilder();
    int i = 1;
    for (SES_AI_T_SKILLSHEET entity : this.entityLot) {
      result.append(i).append("人目：").append(entity.toSkillSheetSelectionText());
      i++;
    }
    return result.toString();
  }

  /**
   * 引数に指定したファイルIDを持つEntityを返却する.
   *
   * @param fileId ファイルID
   * @return SES_AI_T_SKILLSHEET
   */
  public SES_AI_T_SKILLSHEET getEntityByPk(final String fileId) {
    if (fileId == null) {
      return null;
    }
    for (SES_AI_T_SKILLSHEET entity : this.entityLot) {
      if (fileId.trim().equals(entity.getFileId().trim())) {
        return entity;
      }
    }
    return null;
  }

  /**
   * 類似度閾値を用いてベクトル検索を実行し結果をこのLotに保持します.
   *
   * @param connection DBコネクション
   * @param tenantId テナントID
   * @param query 検索ベクトル
   * @param similarityThreshold 類似度閾値 (0.0 ~ 1.0)
   * @param limit 取得上限件数
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public void retrieveWithThreshold(
      final Connection connection,
      final String tenantId,
      final Vector query,
      final double similarityThreshold,
      final int limit)
      throws SQLException {
    this.retrievePagedWithThreshold(connection, tenantId, query, similarityThreshold, 1, limit);
  }

  /**
   * 類似度閾値を用いてベクトル検索をページングで実行し結果をこのLotに保持します.
   *
   * @param connection DBコネクション
   * @param tenantId テナントID
   * @param query 検索ベクトル
   * @param similarityThreshold 類似度閾値 (0.0 ~ 1.0)
   * @param page ページ番号(1-based)
   * @param size 1ページあたりの件数
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public void retrievePagedWithThreshold(
      final Connection connection,
      final String tenantId,
      final Vector query,
      final double similarityThreshold,
      final int page,
      final int size)
      throws SQLException {
    requireConnection(connection);
    if (query == null) {
      return;
    }

    executeVectorPagedQuery(
        connection,
        RETRIEVE_WITH_THRESHOLD_SQL_WITHOUT_LIMIT,
        tenantId,
        query.toString(),
        similarityThreshold,
        (stmt, paramIndex, vectorValue, threshold) -> {
          stmt.setString(paramIndex, vectorValue);
          stmt.setDouble(paramIndex + 1, threshold);
          return paramIndex + 2;
        },
        page,
        size,
        rs -> {
          SES_AI_T_SKILLSHEET entity = mapResultSet(rs);
          entity.setDistance(rs.getDouble("distance"));
          return entity;
        },
        (stmt, paramIndex, vectorValue, threshold) -> {
          stmt.setString(paramIndex, vectorValue);
          stmt.setString(paramIndex + 1, vectorValue);
          stmt.setDouble(paramIndex + 2, threshold);
          return paramIndex + 3;
        });
  }

  /**
   * file_nameカラムで全文検索を実行し、結果をこのLotに保持します.
   *
   * @param connection DBコネクション
   * @param tenantId テナントID
   * @param fileName ファイル名
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public void selectByFileName(
      final Connection connection, final String tenantId, final String fileName)
      throws SQLException {
    requireConnection(connection);
    if (fileName == null) {
      this.entityLot = new ArrayList<>();
      return;
    }
    List<SES_AI_T_SKILLSHEET> results =
        executeQuery(
            connection,
            SELECT_BY_FILE_NAME_SQL,
            tenantId,
            this::mapResultSet,
            (stmt, paramIndex) -> {
              stmt.setString(paramIndex, fileName);
              return paramIndex + 1;
            });
    this.entityLot = results;
  }

  /**
   * 期限切れスキルシートを取得します（テナントID条件なし、バッチ用）.
   *
   * <p>⚠️ このメソッドは全テナント対象です。 バッチ処理専用。コードレビュー必須。
   *
   * @param connection DBコネクション
   * @param ttlDays TTL日数
   * @param offset オフセット
   * @param limit リミット
   * @throws SQLException SQL実行エラー
   */
  public void selectExpiredSkillsheetsWithoutTenantId(
      final Connection connection, final int ttlDays, final int offset, final int limit)
      throws SQLException {
    List<SES_AI_T_SKILLSHEET> results =
        executeTtlExpiredQueryWithoutTenantFilter(
            connection,
            SELECT_EXPIRED_SKILLSHEETS_WITHOUT_TENANT_PREFIX,
            SELECT_EXPIRED_SKILLSHEETS_WITHOUT_TENANT_SUFFIX,
            ttlDays,
            offset,
            limit,
            this::mapResultSet);
    this.entityLot = results;
  }

  /**
   * 指定された要員に紐づくスキルシート（同一送信元・同一登録日）を取得（WithoutTenantFilter - バッチ用）.
   *
   * <p>他テナントのスキルシートを巻き込まないよう、要員と同じテナントのスキルシートだけを取得する。メソッド名は呼び出し側との互換のために残している。
   *
   * @param connection DBコネクション
   * @param person 要員
   * @throws SQLException SQL実行エラー
   */
  public void selectBundledWithPersonWithoutTenantFilter(
      final Connection connection, final SES_AI_T_PERSON person) throws SQLException {
    requireConnection(connection);
    if (person == null) {
      return;
    }
    List<SES_AI_T_SKILLSHEET> results =
        executeQueryWithoutTenantFilter(
            connection,
            SELECT_BUNDLED_WITH_PERSON_WITHOUT_TENANT_SQL,
            this::mapResultSet,
            (stmt, paramIndex) -> {
              int idx = paramIndex;
              stmt.setString(idx, person.getFromGroup());
              stmt.setString(idx + 1, person.getFromId());
              stmt.setTimestamp(
                  idx + 2,
                  person.getRegisterDate() != null
                      ? person.getRegisterDate().toTimestamp()
                      : new OriginalDateTime().toTimestamp());
              stmt.setString(idx + 3, person.getTenantId());
              return idx + 4;
            });
    this.entityLot = results;
  }

  /**
   * 同じ送信者が登録した、要員に紐づいていないスキルシートを登録日時の新しい順に取得し、このLotに保持します.
   *
   * <p>要員登録時に、直前に同じ送信者が登録したスキルシートを探すために使う。テナントの条件は自動で付ける。 登録日時が since 以降（境界を含む）のものだけを対象にする。
   * 同じ送信元グループの画面登録（excludedFromGroup）は、送信者IDが一致しても別の資料のため除く。
   *
   * @param connection DBコネクション
   * @param tenantId テナントID
   * @param fromGroup 送信元グループ（要員の送信元グループ）
   * @param fromId 送信者ID（要員の送信者ID）
   * @param excludedFromGroup 候補から除く送信元グループ（画面登録を表す {@link SES_AI_T_SKILLSHEET#FROM_GROUP_WEBAPP}）
   * @param since この登録日時以降のスキルシートを対象にする下限
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public void selectUnlinkedBySender(
      final Connection connection,
      final String tenantId,
      final String fromGroup,
      final String fromId,
      final String excludedFromGroup,
      final OriginalDateTime since)
      throws SQLException {
    requireConnection(connection);
    List<SES_AI_T_SKILLSHEET> results =
        executeQuery(
            connection,
            SELECT_UNLINKED_BY_SENDER_SQL,
            tenantId,
            this::mapResultSet,
            (stmt, paramIndex) -> {
              stmt.setString(paramIndex, fromGroup);
              stmt.setString(paramIndex + 1, fromId);
              stmt.setString(paramIndex + 2, excludedFromGroup);
              stmt.setTimestamp(paramIndex + 3, since.toTimestamp());
              return paramIndex + 4;
            });
    this.entityLot = results;
  }

  @Override
  public void selectAll(final Connection connection, final String tenantId) throws SQLException {
    this.entityLot = new ArrayList<>();
    List<SES_AI_T_SKILLSHEET> results =
        executeQuery(
            connection,
            getSelectAllSql(),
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
    List<SES_AI_T_SKILLSHEET> results =
        executeQueryWithoutTenantFilter(
            connection, getSelectAllSql(), this::mapResultSet, (stmt, paramIndex) -> paramIndex);
    this.entityLot.addAll(results);
  }

  @Override
  protected SES_AI_T_SKILLSHEET mapResultSet(ResultSet resultSet) throws SQLException {
    SES_AI_T_SKILLSHEET skillsheet = new SES_AI_T_SKILLSHEET(resultSet.getString("tenant_id"));
    skillsheet.setFromGroup(resultSet.getString("from_group"));
    skillsheet.setFromId(resultSet.getString("from_id"));
    skillsheet.setFromName(resultSet.getString("from_name"));
    skillsheet.setFileId(resultSet.getString("file_id"));
    skillsheet.setFileName(resultSet.getString("file_name"));
    skillsheet.setFileContent(resultSet.getString("file_content"));
    skillsheet.setFileContentSummary(resultSet.getString("file_content_summary"));
    skillsheet.setRegisterDate(new OriginalDateTime(resultSet.getString("register_date")));
    skillsheet.setRegisterUser(resultSet.getString("register_user"));
    skillsheet.setTtl(new OriginalDateTime(resultSet.getString("ttl")));
    return skillsheet;
  }
}
