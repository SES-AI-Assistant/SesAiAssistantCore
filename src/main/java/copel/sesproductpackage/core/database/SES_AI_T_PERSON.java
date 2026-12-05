package copel.sesproductpackage.core.database;

import copel.sesproductpackage.core.database.base.Column;
import copel.sesproductpackage.core.database.base.SesAiTableEntityBase;
import copel.sesproductpackage.core.unit.Area;
import copel.sesproductpackage.core.unit.Gender;
import copel.sesproductpackage.core.unit.Money;
import copel.sesproductpackage.core.unit.MultiLineText;
import copel.sesproductpackage.core.unit.OfficeAvailability;
import copel.sesproductpackage.core.unit.OriginalDateTime;
import copel.sesproductpackage.core.util.OriginalStringUtils;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;

/**
 * 【Entityクラス】 要員情報(SES_AI_T_PERSON)テーブル.
 *
 * @author Copel Co., Ltd.
 */
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Slf4j
public class SES_AI_T_PERSON extends SesAiTableEntityBase {

  public SES_AI_T_PERSON(String tenantId) {
    super(tenantId);
    this.tenantId = tenantId;
  }

  // ================================
  // SQL
  // ================================
  /** INSERT文. */
  private static final String INSERT_SQL =
      "INSERT INTO SES_AI_T_PERSON (person_id, from_group, from_id, from_name, mail_subject, "
          + "raw_content, content_summary, file_id, unit_price, vector_data, name, age, gender, "
          + "nationality, start_date, place, area, office_availability, organization, "
          + "experiences, ng_requirements, other_requirements, url, register_date, "
          + "register_user, ttl) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::vector, ?, ?, "
          + "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

  /** SELECT文（tenantId フィルタなし、テンプレートメソッドが自動追加する）. */
  private static final String SELECT_SQL =
      "SELECT person_id, from_group, from_id, from_name, mail_subject, raw_content, "
          + "content_summary, file_id, unit_price, name, age, gender, nationality, "
          + "start_date, place, area, office_availability, organization, experiences, "
          + "ng_requirements, other_requirements, url, register_date, register_user, ttl "
          + "FROM SES_AI_T_PERSON WHERE person_id = ?";

  /** UPDATE文（tenantId フィルタなし、テンプレートメソッドが自動追加する）. */
  private static final String UPDATE_SQL =
      "UPDATE SES_AI_T_PERSON SET from_group = ?, from_id = ?, from_name = ?, mail_subject = ?, "
          + "raw_content = ?, content_summary = ?, file_id = ?, unit_price = ?, vector_data = "
          + "COALESCE(?::vector, vector_data), name = ?, age = ?, gender = ?, nationality = "
          + "?, start_date = ?, place "
          + "= ?, area = ?, office_availability = ?, organization = ?, experiences = ?, "
          + "ng_requirements = ?, other_requirements = ?, url = ?, ttl = ? WHERE "
          + "person_id = ?";

  /** UPDATE文(file_idのみ). */
  private static final String UPDATE_FILE_ID_SQL =
      "UPDATE SES_AI_T_PERSON SET file_id = ? WHERE person_id = ? AND tenant_id = ?";

  /** 重複チェック用SQL. */
  private static final String CHECK_SQL =
      "SELECT COUNT(*) FROM SES_AI_T_PERSON WHERE tenant_id = ? AND raw_content % ? AND "
          + "similarity(raw_content, ?) > ?";

  /** 単価等取得用・重複チェックSQL. */
  private static final String FIND_SIMILAR_SQL =
      "SELECT person_id, unit_price FROM SES_AI_T_PERSON WHERE tenant_id = ? AND "
          + "regexp_replace(raw_content, 'https?://[^\\s]+', '', 'g') % ? AND "
          + "similarity(regexp_replace(raw_content, 'https?://[^\\s]+', '', 'g'), ?) > ? LIMIT "
          + "1";

  /**
   * 同一要員の検索SQL.
   *
   * <p>氏名・年齢・性別・場所の全てが一致する要員を同一とする。 年齢・性別・場所が記載されていないことも要員の特徴として扱い、記載なしどうしだけを一致とみなす。
   * 記載なしを何にでも一致させると、同じ氏名（イニシャル）の別人を同一視するためである。
   */
  private static final String FIND_SAME_PERSON_SQL =
      "SELECT person_id, unit_price FROM SES_AI_T_PERSON WHERE tenant_id = ? AND "
          + "btrim(name) = ? AND "
          + "age IS NOT DISTINCT FROM CAST(? AS INTEGER) AND "
          + "NULLIF(gender, 'Unknown') IS NOT DISTINCT FROM CAST(? AS VARCHAR) AND "
          + "NULLIF(btrim(place), '') IS NOT DISTINCT FROM CAST(? AS VARCHAR) AND "
          + "person_id <> ALL(?) ORDER BY register_date, person_id LIMIT 1";

  /** DELETE文. */
  private static final String DELETE_SQL = "DELETE FROM SES_AI_T_PERSON WHERE person_id = ?";

  /** 場所 / place カラムの最大文字数（DDL の VARCHAR(30) に対応）. */
  public static final int PLACE_MAX_LENGTH = 30;

  /** 経歴 / experiences カラムの最大文字数（DDL の VARCHAR(1000) に対応）. */
  public static final int EXPERIENCES_MAX_LENGTH = 1000;

  /**
   * 目標単価がスキル見合い（単価不問）の場合に、要員の単価へ掛ける既定の倍率.
   *
   * <p>単価倍率を指定しない {@link #getSummaryWithTargetPrice(Money)} は、この倍率（要員の単価の1.1倍）を使う。
   */
  private static final double DEFAULT_TARGET_PRICE_MULTIPLIER = 1.1;

  /** file_id 一致で file_id のみ NULL に戻す（スキルシート削除前の参照解除用）. */
  private static final String CLEAR_FILE_ID_BY_FILE_ID_SQL =
      "UPDATE SES_AI_T_PERSON SET file_id = NULL WHERE file_id = ?";

  // ================================
  // メンバ
  // ================================
  /** 要員ID(PK). */
  @Column(required = true, primary = true, physicalName = "person_id", logicalName = "要員ID")
  private String personId;

  /** 原文 / raw_content */
  @Column(physicalName = "raw_content", logicalName = "原文")
  private String rawContent;

  /** ファイルID / file_id. */
  @Column(physicalName = "file_id", logicalName = "ファイルID")
  private String fileId;

  /** 要約 / content_summary */
  @Column(physicalName = "content_summary", logicalName = "要約")
  private String contentSummary;

  /** 単価 / unit_price */
  @Column(physicalName = "unit_price", logicalName = "単価")
  private Money unitPrice;

  /** 氏名 / name */
  @Column(physicalName = "name", logicalName = "氏名")
  private String name;

  /** 年齢 / age */
  @Column(physicalName = "age", logicalName = "年齢")
  private Integer age;

  /** 性別 / gender */
  @Column(physicalName = "gender", logicalName = "性別")
  private Gender gender;

  /** 国籍 / nationality */
  @Column(physicalName = "nationality", logicalName = "国籍")
  private String nationality;

  /** 開始日 / start_date */
  @Column(physicalName = "start_date", logicalName = "開始日")
  private OriginalDateTime startDate;

  /** 場所 / place */
  @Column(physicalName = "place", logicalName = "場所")
  private String place;

  /** 地域 / area */
  @Column(physicalName = "area", logicalName = "地域")
  private Area area;

  /** 出社可能日数 / office_availability */
  @Column(physicalName = "office_availability", logicalName = "出社可能日数")
  private Integer officeAvailability;

  /** 所属 / organization */
  @Column(physicalName = "organization", logicalName = "所属")
  private String organization;

  /** 経歴 / experiences */
  @Column(physicalName = "experiences", logicalName = "経歴")
  private String experiences;

  /** NG条件 / ng_requirements */
  @Column(physicalName = "ng_requirements", logicalName = "NG条件")
  private String ngRequirements;

  /** その他条件 / other_requirements */
  @Column(physicalName = "other_requirements", logicalName = "その他条件")
  private String otherRequirements;

  /** URL / url */
  @Column(physicalName = "url", logicalName = "URL")
  private String url;

  // ================================
  // メソッド
  // ================================
  /**
   * LLMに最もマッチする要員の要員IDを選出させるための文章に変換する.
   *
   * @return 変換後の文章
   */
  public String to要員選出用文章() {
    return "要員ID：" + this.personId + "内容：" + this.rawContent;
  }

  /**
   * 場所を設定します.
   *
   * <p>場所はLLMの抽出結果をそのまま受け取ることが多く、スキーマの文字数指定（maxLength）が守られない場合がある （例:
   * 最寄駅の記載が無いと「フルリモート希望（…）」のような通勤条件の文章が入る）。カラム長を超えるとINSERT/UPDATEが
   * 失敗して要員情報の登録自体が失われるため、カラムの最大文字数で切り詰めて保持する.
   *
   * <p>また、LLMが「記載なし」を空文字や"null"・"Unknown"という文字列で返す場合があり、null判定のみの利用側（要約文や通知文）で
   * 「不明」扱いにならず空欄表示になるため、空とみなせる値はnullに正規化する.
   *
   * @param place 場所
   */
  public void setPlace(final String place) {
    this.place =
        OriginalStringUtils.isUnspecified(place)
            ? null
            : OriginalStringUtils.truncateByCodePoints(place, PLACE_MAX_LENGTH);
  }

  /**
   * 経歴を設定します.
   *
   * <p>経歴はLLMの抽出結果を改行でつないだだけの文字列であり、件数や文字数の上限が守られない場合がある。カラム長を超えるとINSERT/UPDATEが
   * 失敗して要員情報の登録自体が失われるため、カラムの最大文字数に収まるよう行単位で末尾から落として保持する。
   * 切り詰めが起きたときは、原因を追えるよう列名と文字数だけをWARNログに残す（経歴は個人情報を含むため本文は出さない）.
   *
   * @param experiences 経歴（改行区切り）
   */
  public void setExperiences(final String experiences) {
    this.experiences = new MultiLineText(experiences).truncateByLines(EXPERIENCES_MAX_LENGTH);
    if (experiences != null && !experiences.equals(this.experiences)) {
      log.warn(
          "【SesAiAssitantCore】経歴(experiences)がカラムの最大文字数を超えたため切り詰めました. 元の文字数={}, 切り詰め後の文字数={}",
          experiences.codePointCount(0, experiences.length()),
          this.experiences.codePointCount(0, this.experiences.length()));
    }
  }

  /**
   * このレコードがfile_idを持つかどうかを返却します.
   *
   * @return file_idを持つならtrue、そうでないならfalse
   */
  public boolean isスキルシート登録済() {
    return !OriginalStringUtils.isEmpty(this.fileId);
  }

  /**
   * このエンティティが持つファイルIDでレコードを更新します.
   *
   * @param connection DBコネクション
   * @return 更新成功すればtrue、それ以外はfalse
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public boolean updateFileIdByPk(final Connection connection) throws SQLException {
    requireConnection(connection);
    requireTenantId(this.tenantId);
    if (this.personId == null) {
      return false;
    }
    try (PreparedStatement preparedStatement = connection.prepareStatement(UPDATE_FILE_ID_SQL)) {
      preparedStatement.setString(1, this.fileId);
      preparedStatement.setString(2, this.personId);
      preparedStatement.setString(3, this.tenantId);
      return preparedStatement.executeUpdate() > 0;
    }
  }

  /**
   * 指定の file_id を参照している要員行の file_id を NULL に戻す.
   *
   * <p>スキルシート行を削除する前に呼び、参照整合性と TTL バッチのブロック条件を外す。
   *
   * @param connection DBコネクション
   * @param fileId ファイルID
   * @return 更新件数
   * @throws SQLException SQL例外
   */
  public static int clearFileIdWhereFileId(final Connection connection, final String fileId)
      throws SQLException {
    requireConnection(connection);
    if (fileId == null) {
      return 0;
    }
    try (PreparedStatement preparedStatement =
        connection.prepareStatement(CLEAR_FILE_ID_BY_FILE_ID_SQL)) {
      preparedStatement.setString(1, fileId);
      return preparedStatement.executeUpdate();
    }
  }

  /**
   * URLを除外したテキストで類似レコードを検索し、存在する場合はそのレコードのIDと単価を返す.
   *
   * @param connection DBコネクション
   * @param tenantId テナントID
   * @param textToCheck チェック対象のテキスト
   * @param similarityThreshold 類似度のしきい値
   * @return 類似レコードが見つかった場合はそのSES_AI_T_PERSON、見つからなかった場合はnull
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public static SES_AI_T_PERSON findSimilarRecord(
      final Connection connection,
      final String tenantId,
      final String textToCheck,
      final double similarityThreshold)
      throws SQLException {
    if (connection == null || tenantId == null || textToCheck == null) {
      return null;
    }
    // 比較用にURLをマスキング
    String maskedText = textToCheck.replaceAll("https?://[^\\s]+", "");

    SES_AI_T_PERSON result = null;
    try (PreparedStatement preparedStatement = connection.prepareStatement(FIND_SIMILAR_SQL)) {
      preparedStatement.setString(1, tenantId);
      preparedStatement.setString(2, maskedText);
      preparedStatement.setString(3, maskedText);
      preparedStatement.setDouble(4, similarityThreshold);
      try (ResultSet resultSet = preparedStatement.executeQuery()) {
        if (resultSet.next()) {
          result = new SES_AI_T_PERSON(tenantId);
          result.setPersonId(resultSet.getString("person_id"));
          BigDecimal unitPriceValue = resultSet.getBigDecimal("unit_price");
          result.setUnitPrice(unitPriceValue == null ? Money.empty() : new Money(unitPriceValue));
        }
      }
    }
    return result;
  }

  /**
   * 氏名・年齢・性別・場所が一致する同一要員を検索し、存在する場合はそのレコードのIDと単価を返す.
   *
   * <p>1通のメールに複数の要員が書かれていても、本文の類似度では区別できない。 そのため要員本人の属性で同一かを判定する。
   *
   * <p>氏名・年齢・性別・場所の全てが一致する要員を同一とする。年齢が0以下、性別が null または Unknown、場所が null または空の場合は
   * 記載なしとして扱い、記載なしどうしだけを一致とみなす。記載されていないことも要員の特徴であり、 記載なしを何にでも一致させると、同じ氏名（イニシャル）の別人を同一視するためである。
   * 複数見つかった場合は、最も早く登録された要員を返す。
   *
   * @param connection DBコネクション
   * @param tenantId テナントID
   * @param name 氏名
   * @param age 年齢（0以下は不明）
   * @param gender 性別（null または Unknown は不明）
   * @param place 場所（null または空は不明。保存時と同じく30文字を超える分は切って比べる）
   * @param excludePersonIds 検索から除く要員ID。同じメッセージで登録済みの要員を除くために使う
   * @return 同一要員が見つかった場合はそのSES_AI_T_PERSON、見つからなかった場合はnull
   * @throws SQLException DB 操作（SQL の実行・結果の読み取り）に失敗した場合
   */
  public static SES_AI_T_PERSON findSamePerson(
      final Connection connection,
      final String tenantId,
      final String name,
      final int age,
      final Gender gender,
      final String place,
      final Collection<String> excludePersonIds)
      throws SQLException {
    if (connection == null || tenantId == null || name == null || name.trim().isEmpty()) {
      return null;
    }
    Integer ageCondition = age > 0 ? age : null;
    String genderCondition = gender == null || gender == Gender.Unknown ? null : gender.toString();
    // 保存時（setPlace）と同じ順序で、先に上限の文字数で切ってから前後の空白を除く。
    // 切らずに比べると、上限を超える場所は保存された値と一致せず、同じ要員が重複して登録される
    String truncatedPlace = OriginalStringUtils.truncateByCodePoints(place, PLACE_MAX_LENGTH);
    String placeCondition =
        truncatedPlace == null || truncatedPlace.trim().isEmpty() ? null : truncatedPlace.trim();

    SES_AI_T_PERSON result = null;
    try (PreparedStatement preparedStatement = connection.prepareStatement(FIND_SAME_PERSON_SQL)) {
      preparedStatement.setString(1, tenantId);
      preparedStatement.setString(2, name.trim());
      preparedStatement.setObject(3, ageCondition);
      preparedStatement.setString(4, genderCondition);
      preparedStatement.setString(5, placeCondition);
      preparedStatement.setArray(
          6, connection.createArrayOf("varchar", excludePersonIds.toArray(new String[0])));
      try (ResultSet resultSet = preparedStatement.executeQuery()) {
        if (resultSet.next()) {
          result = new SES_AI_T_PERSON(tenantId);
          result.setPersonId(resultSet.getString("person_id"));
          BigDecimal unitPriceValue = resultSet.getBigDecimal("unit_price");
          result.setUnitPrice(unitPriceValue == null ? Money.empty() : new Money(unitPriceValue));
        }
      }
    }
    return result;
  }

  // ================================
  // Overrideメソッド
  // ================================
  @Override
  public String getRawContent() {
    return this.rawContent;
  }

  @Override
  public String getContentSummary() {
    return this.contentSummary;
  }

  @Override
  public String getCheckSql() {
    return CHECK_SQL;
  }

  /**
   * この要員情報をデータベースに挿入します.
   *
   * @param connection DBコネクション
   * @return 挿入に影響を受けた行数
   * @throws SQLException DB操作エラー
   */
  @Override
  public int insert(final Connection connection) throws SQLException {
    // 要員IDを発行
    this.personId = UUID.randomUUID().toString().replace("-", "").substring(0, 10);

    return executeInsert(
        connection,
        INSERT_SQL,
        this.tenantId,
        (stmt) -> {
          stmt.setString(1, this.personId);
          stmt.setString(2, this.fromGroup);
          stmt.setString(3, this.fromId);
          stmt.setString(4, this.fromName);
          stmt.setString(5, this.mailSubject);
          stmt.setString(6, this.rawContent);
          stmt.setString(7, this.contentSummary);
          stmt.setString(8, this.fileId);
          stmt.setObject(9, this.unitPrice == null ? null : this.unitPrice.getValue());
          stmt.setString(10, this.vectorData == null ? null : this.vectorData.toString());
          stmt.setString(11, this.name);
          stmt.setObject(12, this.age);
          stmt.setString(13, this.gender == null ? null : this.gender.toString());
          stmt.setString(14, this.nationality);
          stmt.setTimestamp(15, this.startDate == null ? null : this.startDate.toTimestamp());
          stmt.setString(16, this.place);
          stmt.setString(17, this.area == null ? null : this.area.toString());
          stmt.setObject(18, this.officeAvailability);
          stmt.setString(19, this.organization);
          stmt.setString(20, this.experiences);
          stmt.setString(21, this.ngRequirements);
          stmt.setString(22, this.otherRequirements);
          stmt.setString(23, this.url);
          stmt.setTimestamp(24, this.registerDate == null ? null : this.registerDate.toTimestamp());
          stmt.setString(25, this.registerUser);
          stmt.setTimestamp(26, this.ttl == null ? null : this.ttl.toTimestamp());
        },
        "SES_AI_T_PERSON.insert");
  }

  /**
   * 主キーに基づいて要員情報を更新します.
   *
   * @param connection DBコネクション
   * @return 更新成功時はtrue、それ以外はfalse
   * @throws SQLException DB操作エラー
   */
  @Override
  public boolean updateByPk(final Connection connection) throws SQLException {
    if (this.personId == null) {
      return false;
    }
    return executeUpdateByPk(
        connection,
        UPDATE_SQL,
        this.tenantId,
        (stmt) -> {
          stmt.setString(1, this.fromGroup);
          stmt.setString(2, this.fromId);
          stmt.setString(3, this.fromName);
          stmt.setString(4, this.mailSubject);
          stmt.setString(5, this.rawContent);
          stmt.setString(6, this.contentSummary);
          stmt.setString(7, this.fileId);
          stmt.setObject(8, this.unitPrice == null ? null : this.unitPrice.getValue());
          stmt.setString(9, this.vectorData == null ? null : this.vectorData.toString());
          stmt.setString(10, this.name);
          stmt.setObject(11, this.age);
          stmt.setString(12, this.gender == null ? null : this.gender.toString());
          stmt.setString(13, this.nationality);
          stmt.setTimestamp(14, this.startDate == null ? null : this.startDate.toTimestamp());
          stmt.setString(15, this.place);
          stmt.setString(16, this.area == null ? null : this.area.toString());
          stmt.setObject(17, this.officeAvailability);
          stmt.setString(18, this.organization);
          stmt.setString(19, this.experiences);
          stmt.setString(20, this.ngRequirements);
          stmt.setString(21, this.otherRequirements);
          stmt.setString(22, this.url);
          stmt.setTimestamp(23, this.ttl == null ? null : this.ttl.toTimestamp());
          stmt.setString(24, this.personId);
        },
        "SES_AI_T_PERSON.updateByPk");
  }

  /**
   * 主キーに基づいて要員情報を検索します.
   *
   * @param connection DBコネクション
   * @throws SQLException DB操作エラー
   */
  @Override
  public boolean selectByPk(final Connection connection) throws SQLException {
    if (this.personId == null) {
      return false;
    }
    return executeSelectByPk(
        connection,
        SELECT_SQL,
        this.tenantId,
        (stmt) -> stmt.setString(1, this.personId),
        (rs) -> {
          this.fromGroup = rs.getString("from_group");
          this.fromId = rs.getString("from_id");
          this.fromName = rs.getString("from_name");
          this.mailSubject = rs.getString("mail_subject");
          this.rawContent = rs.getString("raw_content");
          this.contentSummary = rs.getString("content_summary");
          this.fileId = rs.getString("file_id");
          BigDecimal unitPriceValue = rs.getBigDecimal("unit_price");
          this.unitPrice = unitPriceValue == null ? Money.empty() : new Money(unitPriceValue);
          this.name = rs.getString("name");
          this.age = rs.getObject("age") == null ? null : rs.getInt("age");
          String genderStr = rs.getString("gender");
          this.gender = genderStr == null ? null : Gender.valueOf(genderStr);
          this.nationality = rs.getString("nationality");
          this.startDate = new OriginalDateTime(rs.getString("start_date"));
          // 既存行に残る空文字や"null"文字列も表示されないよう、setPlaceで正規化して保持する
          this.setPlace(rs.getString("place"));
          String areaStr = rs.getString("area");
          this.area = areaStr == null ? null : Area.valueOf(areaStr);
          this.officeAvailability =
              rs.getObject("office_availability") == null ? null : rs.getInt("office_availability");
          this.organization = rs.getString("organization");
          this.experiences = rs.getString("experiences");
          this.otherRequirements = rs.getString("other_requirements");
          this.ngRequirements = rs.getString("ng_requirements");
          this.url = rs.getString("url");
          this.registerDate = new OriginalDateTime(rs.getString("register_date"));
          this.registerUser = rs.getString("register_user");
          this.ttl = new OriginalDateTime(rs.getString("ttl"));
        },
        "SES_AI_T_PERSON.selectByPk");
  }

  /**
   * 主キーに基づいて要員情報を削除します.
   *
   * @param connection DBコネクション
   * @return 削除成功時はtrue、それ以外はfalse
   * @throws SQLException DB操作エラー
   */
  @Override
  public boolean deleteByPk(Connection connection) throws SQLException {
    if (this.personId == null) {
      return false;
    }
    return executeDeleteByPk(
        connection,
        DELETE_SQL,
        this.tenantId,
        (stmt) -> stmt.setString(1, this.personId),
        "SES_AI_T_PERSON.deleteByPk");
  }

  /**
   * 要員情報を「名前 年齢歳 性別｜単価」形式で返す.
   *
   * <p>プッシュ通知の本文で要員を1行で表示するために使用する。スマホの通知は1行あたりの表示幅が狭く、
   * 「年齢不詳」「不明」のような情報量の無い文字列で行が折り返されると要点が隠れてしまうため、年齢・性別・単価は
   * 不明な場合に項目ごと省略する。氏名は要員を識別する起点となるため、未設定（LLMが返す「Unknown」を含む）でも「氏名不明」と表示する.
   *
   * @return フォーマットされた要員情報（例：「CSK 35歳 男性｜70万円」「T.T 男性」「氏名不明｜応相談」）
   */
  public String toNotificationInfo() {
    StringBuilder sb =
        new StringBuilder(OriginalStringUtils.isUnspecified(this.name) ? "氏名不明" : this.name);
    // 年齢は不明な場合にnullで保存される（Registerで0以下をnullに変換）が、旧データの0も考慮する
    if (this.age != null && this.age > 0) {
      sb.append(' ').append(this.age).append("歳");
    }
    if (this.gender != null && this.gender != Gender.Unknown) {
      sb.append(' ').append(this.gender.toJapanese());
    }
    String priceLabel = this.unitPrice == null ? null : this.unitPrice.toPriceLabel();
    if (priceLabel != null) {
      sb.append('｜').append(priceLabel);
    }
    return sb.toString();
  }

  /**
   * 経験を改行区切りの文字列配列として取得します.
   *
   * @return 経験リスト
   */
  public List<String> getExperiencesAsList() {
    return new MultiLineText(this.experiences).toLines();
  }

  /**
   * その他条件を改行区切りの文字列配列として取得します.
   *
   * @return その他条件リスト
   */
  public List<String> getOtherRequirementsAsList() {
    return new MultiLineText(this.otherRequirements).toLines();
  }

  /**
   * NG条件を改行区切りの文字列配列として取得します.
   *
   * @return NG条件リスト
   */
  public List<String> getNgRequirementsAsList() {
    return new MultiLineText(this.ngRequirements).toLines();
  }

  /**
   * 指定した単価に書き換えた要員サマリを作成する。提案用のため、その他条件やNG条件は除外する。
   * 指定された単価がスキル見合い単価である場合、要員の単価に指定された乗数をかけた金額を記載する。（未指定の場合は1.1倍） 単価が未指定の場合は単価未記載のサマリを作成する。
   *
   * @param targetPrice 指定単価
   * @return 要員サマリ
   */
  public String getSummaryWithTargetPrice(Money targetPrice) {
    return getSummaryWithTargetPrice(targetPrice, DEFAULT_TARGET_PRICE_MULTIPLIER);
  }

  /**
   * 指定した単価と単価倍率に書き換えた要員サマリを作成する。単価倍率の扱いは {@link #getSummaryWithTargetPrice(Money)} と同じ。
   *
   * @param targetPrice 指定単価
   * @param multiplier 単価倍率
   * @return 要員サマリ
   */
  public String getSummaryWithTargetPrice(Money targetPrice, double multiplier) {
    StringBuilder sb = new StringBuilder();
    // 1. 名前
    sb.append("■名前: ").append(this.name).append("\n");
    // 2. 年齢
    if (this.age != null && this.age > 0) {
      sb.append("■年齢: ").append(this.age).append("歳\n");
    }
    // 2. 性別
    sb.append("■性別: ").append(this.gender != null ? this.gender.toJapanese() : "-").append("\n");
    // 3. 国籍
    sb.append("■国籍: ").append(this.nationality).append("\n");
    // 4. 稼働開始可能月
    if (this.startDate != null && !this.startDate.isEmpty()) {
      sb.append("■開始: ").append(this.startDate.month()).append("\n");
    }
    // 5. 単価（目標単価が未指定の場合は行を出さない）
    if (targetPrice != null) {
      sb.append(targetPrice.toSummaryPriceLine(this.unitPrice, multiplier));
    }
    // 6. 所属形態
    // TODO: organizationの型をOrganization型にし、1社インクリメントしてセットする実装をする
    // 7. 場所
    // setPlace は空の値を null に正規化するため、null のみを判定する
    if (this.place != null) {
      sb.append("■場所: ").append(this.place).append("\n");
    }
    // 8. 出社可否
    if (this.officeAvailability != null) {
      sb.append("■出社: ")
          .append(new OfficeAvailability(this.officeAvailability).toDisplayString())
          .append("\n");
    }
    // 9. 経歴
    if (this.experiences != null && !this.experiences.isEmpty()) {
      sb.append("■経歴\n").append(this.experiences).append("\n");
    }
    // 7. 場所
    if (this.url != null && !this.url.isEmpty()) {
      sb.append("■URL: ").append(this.url).append("\n");
    }
    return sb.toString();
  }
}
