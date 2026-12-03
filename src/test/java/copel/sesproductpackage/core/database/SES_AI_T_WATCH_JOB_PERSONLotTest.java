package copel.sesproductpackage.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import copel.sesproductpackage.core.database.SES_AI_T_WATCH.TargetType;
import copel.sesproductpackage.core.unit.Gender;
import copel.sesproductpackage.tools.testsupport.db.MockDbConnection;
import copel.sesproductpackage.tools.testsupport.jdbc.MockResultSetBuilder;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link SES_AI_T_WATCH_JOB_PERSONLot} の単体テスト。 */
class SES_AI_T_WATCH_JOB_PERSONLotTest {

  /** テナントID。 */
  private static final String TENANT_ID = "T001";

  /** 取得結果の列SELECT 文の列の順。 */
  private static final String[] COLUMNS = {
    "user_id",
    "target_id",
    "target_type",
    "memo",
    "register_date",
    "register_user",
    "ttl",
    "tenant_id",
    "job_title",
    "job_from_name",
    "job_mail_subject",
    "job_content_summary",
    "job_raw_content",
    "job_start_date",
    "job_office_requirements",
    "job_unit_price",
    "job_place",
    "job_area",
    "person_name",
    "person_from_name",
    "person_mail_subject",
    "person_content_summary",
    "person_raw_content",
    "person_age",
    "person_gender",
    "person_start_date",
    "person_office_availability",
    "person_unit_price",
    "person_place",
    "person_area",
    "skillsheet_file_id",
    "skillsheet_file_name",
    "skillsheet_file_content_summary"
  };

  /**
   * 案件と要員が結合できた行と、結合できなかった行削除済みの案件と要員、日時と対象種別が未設定の2行を持つ結果セットを作る。
   *
   * @return 2行の結果セット
   * @throws SQLException 結果セットの作成中に例外が起きた場合
   */
  private static ResultSet twoRows() throws SQLException {
    return MockResultSetBuilder.builder()
        .columns(COLUMNS)
        .row(
            "U001",
            "J001",
            "JOB",
            "メモ",
            "2026-01-15 10:00:00",
            "U000",
            "2026-02-15 10:00:00",
            TENANT_ID,
            "案件名",
            "送信者",
            "件名",
            "要約",
            "原文",
            "2026-03-01 00:00:00",
            2,
            new BigDecimal(1_500_000),
            "東京",
            "関東",
            "山田太郎",
            "要員送信者",
            "要員件名",
            "要員要約",
            "要員原文",
            35,
            "Man",
            "2026-04-01 00:00:00",
            5,
            new BigDecimal(500_000),
            "大阪",
            "関西",
            null,
            null,
            null)
        .row(
            "U002", "J002", null, null, null, "U000", null, TENANT_ID, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null)
        .build();
  }

  /**
   * スキルシートのウォッチの行を1件持つ結果セットを作る。案件と要員の項目は NULL とし、スキルシートの項目だけを指定の値にする。
   *
   * @param fileId スキルシートのファイルID。結合できない場合は null
   * @param fileName ファイル名
   * @param summary 要約
   * @return 1行の結果セット
   * @throws SQLException 結果セットの作成中に例外が起きた場合
   */
  private static ResultSet skillSheetRow(
      final String fileId, final String fileName, final String summary) throws SQLException {
    List<Object> values =
        new ArrayList<>(
            List.of(
                "U001",
                "S001",
                "SKILLSHEET",
                "メモ",
                "2026-01-15 10:00:00",
                "U000",
                "2026-02-15 10:00:00",
                TENANT_ID));
    for (int i = 0; i < 22; i++) {
      values.add(null);
    }
    values.add(fileId);
    values.add(fileName);
    values.add(summary);
    return MockResultSetBuilder.builder().columns(COLUMNS).row(values.toArray()).build();
  }

  @Nested
  class selectAll {

    @Nested
    class 異常系 {

      /**
       * 全件の取得を呼び出すと、ユーザーIDによる取得を案内する例外を投げることを確かめる。 結合の一覧は必ずページ指定で取得する。
       *
       * @given 読み取り専用の結合Lot
       * @when selectAll を接続とテナントID "T001" で呼び出す
       * @then UnsupportedOperationExceptionを投げる
       */
      @Test
      void 呼び出された場合_UnsupportedOperationExceptionを投げる() {
        assertThatThrownBy(
                () -> new SES_AI_T_WATCH_JOB_PERSONLot().selectAll((Connection) null, TENANT_ID))
            .isInstanceOf(UnsupportedOperationException.class);
      }
    }
  }

  @Nested
  class getSelectAllSql {

    @Nested
    class 異常系 {

      /**
       * 全件用の SQL を求めると例外を投げることを確かめる。 結合の一覧は全件ではなくページ指定で取得する。
       *
       * @given 読み取り専用の結合Lot
       * @when selectAllPaged を接続、テナントID "T001"、ページ 1、サイズ 10 で呼び出す
       * @then UnsupportedOperationExceptionを投げる
       */
      @Test
      void selectAllPagedから呼ばれた場合_UnsupportedOperationExceptionを投げる() {
        assertThatThrownBy(
                () ->
                    new SES_AI_T_WATCH_JOB_PERSONLot()
                        .selectAllPaged((Connection) null, TENANT_ID, 1, 10))
            .isInstanceOf(UnsupportedOperationException.class);
      }
    }
  }

  @Nested
  class selectByUserIdPaged {

    @Nested
    class 正常系 {

      /**
       * 結合できた行と結合できなかった行の両方を読み込み、項目を変換することを確かめる。 削除済みの案件や要員があっても、ウォッチの一覧を表示する。
       *
       * @given 件数が 2 件、SELECT の結果が結合できた行と結合できなかった行の 2 行
       * @when selectByUserIdPaged を接続、テナントID "T001"、ユーザーID "U001"、ページ 1、サイズ 10 で実行する
       * @then 件数に 2 を保持し、1件目の対象種別を JOB、2件目の対象種別を null とした2件の一覧を返す
       */
      @MockDbConnection
      @Test
      void 結合できた行と結合できなかった行の場合_2件の一覧を返す(final Connection connection) throws SQLException {
        stubCountAndRows(connection, 2L, twoRows());
        SES_AI_T_WATCH_JOB_PERSONLot lot = new SES_AI_T_WATCH_JOB_PERSONLot();

        lot.selectByUserIdPaged(connection, TENANT_ID, "U001", 1, 10);

        assertThat(lot.getTotalCount()).isEqualTo(2L);
        assertThat(lot.size()).isEqualTo(2);
        assertThat(lot.get(0).getTargetType()).isEqualTo(TargetType.JOB);
        assertThat(lot.get(0).getPersonGender()).isEqualTo(Gender.Man);
        assertThat(lot.get(0).getTtl().toString()).isEqualTo("2026-02-15 10:00:00");
        assertThat(lot.get(1).getTargetType()).isNull();
        assertThat(lot.get(1).getJobUnitPrice().isEmpty()).isTrue();
        assertThat(lot.get(1).getPersonGender()).isNull();
      }

      /**
       * スキルシートのウォッチが結合できた場合に、ファイル名と要約を読み込むことを確かめる。 一覧カードは要約の全文を表示するため、切り詰めずに読み込む。
       *
       * @given 件数が 1 件、SELECT の結果が参照先のスキルシートが存在する SKILLSHEET の行 1 行、ファイル名 "経歴書.pdf"、要約
       *     "Java開発経験10年"
       * @when selectByUserIdPaged を接続、テナントID "T001"、ユーザーID "U001"、ページ 1、サイズ 10 で実行する
       * @then 対象種別 SKILLSHEET、ファイル名 "経歴書.pdf"、要約 "Java開発経験10年" を持つ1件の一覧を返す
       */
      @MockDbConnection
      @Test
      void スキルシートが結合できた場合_ファイル名と要約を含む1件の一覧を返す(final Connection connection) throws SQLException {
        stubCountAndRows(connection, 1L, skillSheetRow("S001", "経歴書.pdf", "Java開発経験10年"));
        SES_AI_T_WATCH_JOB_PERSONLot lot = new SES_AI_T_WATCH_JOB_PERSONLot();

        lot.selectByUserIdPaged(connection, TENANT_ID, "U001", 1, 10);

        assertThat(lot.get(0).getTargetType()).isEqualTo(TargetType.SKILLSHEET);
        assertThat(lot.get(0).hasSkillSheetInfo()).isTrue();
        assertThat(lot.get(0).getSkillSheetFileName()).isEqualTo("経歴書.pdf");
        assertThat(lot.get(0).getSkillSheetFileContentSummary()).isEqualTo("Java開発経験10年");
      }
    }

    @Nested
    class 異常系 {

      /**
       * スキルシートが削除済みで結合できない場合に、ファイル名と要約を NULL のままにすることを確かめる。 ウォッチの行を一覧から消さず、共通項目だけを表示する。
       *
       * @given 件数が 1 件、SELECT の結果が参照先のスキルシートが無い SKILLSHEET の行 1 行、結合先の項目はすべて NULL
       * @when selectByUserIdPaged を接続、テナントID "T001"、ユーザーID "U001"、ページ 1、サイズ 10 で実行する
       * @then 対象種別 SKILLSHEET、ファイル名と要約が null、結合の判定が false の1件の一覧を返す
       */
      @MockDbConnection
      @Test
      void スキルシートが削除済みで結合できない場合_ファイル名と要約がnullの1件の一覧を返す(final Connection connection)
          throws SQLException {
        stubCountAndRows(connection, 1L, skillSheetRow(null, null, null));
        SES_AI_T_WATCH_JOB_PERSONLot lot = new SES_AI_T_WATCH_JOB_PERSONLot();

        lot.selectByUserIdPaged(connection, TENANT_ID, "U001", 1, 10);

        assertThat(lot.size()).isEqualTo(1);
        assertThat(lot.get(0).getTargetType()).isEqualTo(TargetType.SKILLSHEET);
        assertThat(lot.get(0).hasSkillSheetInfo()).isFalse();
        assertThat(lot.get(0).getSkillSheetFileName()).isNull();
        assertThat(lot.get(0).getSkillSheetFileContentSummary()).isNull();
      }

      /**
       * DB 接続が null の場合に検索を拒否することを確かめる。 接続が無いまま件数を数えられない。
       *
       * @given 接続が null、ユーザーIDが "U001"
       * @when selectByUserIdPaged を null の接続で実行する
       * @then IllegalArgumentExceptionを投げる
       */
      @Test
      void 接続がnullの場合_IllegalArgumentExceptionを投げる() {
        assertThatThrownBy(
                () ->
                    new SES_AI_T_WATCH_JOB_PERSONLot()
                        .selectByUserIdPaged(null, TENANT_ID, "U001", 1, 10))
            .isInstanceOf(IllegalArgumentException.class);
      }
    }

    @Nested
    class 境界値 {

      /**
       * ユーザーIDが null の場合に検索を行わないことを確かめる。 キーの無い検索は全ユーザーのウォッチを返す。
       *
       * @given ユーザーIDが null、テナントIDが "T001"
       * @when selectByUserIdPaged を接続、テナントID "T001"、ユーザーID null で実行する
       * @then SQL の準備を呼ばない
       */
      @MockDbConnection
      @Test
      void ユーザーIDがnullの場合_DBを呼ばない(final Connection connection) throws SQLException {
        new SES_AI_T_WATCH_JOB_PERSONLot().selectByUserIdPaged(connection, TENANT_ID, null, 1, 10);

        verify(connection, never()).prepareStatement(anyString());
      }
    }

    @Nested
    class テナント隔離 {

      /**
       * 件数と行の検索の条件にテナントIDを渡して、他テナントのウォッチを読まないことを確かめる。 他テナントの案件と要員の情報が漏えいする。
       *
       * @given 件数が 0 件
       * @when selectByUserIdPaged を接続、テナントID "T001"、ユーザーID "U001" で実行する
       * @then 件数の検索の条件に "T001" を設定し、空の一覧を返す
       */
      @MockDbConnection
      @Test
      void テナントIDがT001の場合_件数の条件にT001を設定して空の一覧を返す(final Connection connection) throws SQLException {
        PreparedStatement countStatement = mock(PreparedStatement.class);
        when(countStatement.executeQuery())
            .thenReturn(MockResultSetBuilder.builder().columns("cnt").row(0L).build());
        when(connection.prepareStatement(contains("COUNT(*)"))).thenReturn(countStatement);
        SES_AI_T_WATCH_JOB_PERSONLot lot = new SES_AI_T_WATCH_JOB_PERSONLot();

        lot.selectByUserIdPaged(connection, TENANT_ID, "U001", 1, 10);

        assertThat(lot.isEmpty()).isTrue();
        verify(countStatement).setString(2, TENANT_ID);
      }

      /**
       * 案件と要員の結合条件に、ウォッチと同じテナントIDの一致が付くことを確かめる。 ウォッチの対象IDに他テナントの案件や要員のIDが入っていても、その内容を一覧に出さないためである。
       *
       * @given 件数が 0 件
       * @when selectByUserIdPaged を接続、テナントID "T001"、ユーザーID "U001" で実行する
       * @then 件数の検索の SQL に、案件と要員それぞれの tenant_id がウォッチの tenant_id と一致する条件を含む
       */
      @MockDbConnection
      @Test
      void 結合する場合_案件と要員のテナントIDをウォッチと一致させたSQLを送信する(final Connection connection) throws SQLException {
        PreparedStatement countStatement = mock(PreparedStatement.class);
        when(countStatement.executeQuery())
            .thenReturn(MockResultSetBuilder.builder().columns("cnt").row(0L).build());
        when(connection.prepareStatement(contains("COUNT(*)"))).thenReturn(countStatement);

        new SES_AI_T_WATCH_JOB_PERSONLot()
            .selectByUserIdPaged(connection, TENANT_ID, "U001", 1, 10);

        verify(connection).prepareStatement(contains("j.tenant_id = w.tenant_id"));
        verify(connection).prepareStatement(contains("p.tenant_id = w.tenant_id"));
        verify(connection).prepareStatement(contains("s.tenant_id = w.tenant_id"));
      }

      /**
       * スキルシートの結合条件が、SKILLSHEET の行だけに限られていることを確かめる。 案件や要員の行に、スキルシートの情報を混ぜない。
       *
       * @given 件数が 0 件
       * @when selectByUserIdPaged を接続、テナントID "T001"、ユーザーID "U001" で実行する
       * @then 件数の検索の SQL に、スキルシートの結合が target_type が 'SKILLSHEET' の条件と file_id の一致で書かれている
       */
      @MockDbConnection
      @Test
      void 結合する場合_スキルシートはSKILLSHEETの行だけを結合したSQLを送信する(final Connection connection)
          throws SQLException {
        PreparedStatement countStatement = mock(PreparedStatement.class);
        when(countStatement.executeQuery())
            .thenReturn(MockResultSetBuilder.builder().columns("cnt").row(0L).build());
        when(connection.prepareStatement(contains("COUNT(*)"))).thenReturn(countStatement);

        new SES_AI_T_WATCH_JOB_PERSONLot()
            .selectByUserIdPaged(connection, TENANT_ID, "U001", 1, 10);

        verify(connection).prepareStatement(contains("LEFT JOIN SES_AI_T_SKILLSHEET s ON"));
        verify(connection).prepareStatement(contains("w.target_type = 'SKILLSHEET'"));
      }
    }
  }

  /**
   * 件数の問い合わせと結果の問い合わせに、それぞれ別の準備文を返すように設定する。
   *
   * @param connection 接続のモック
   * @param count 件数
   * @param rows 行の結果セット順に返す
   * @throws SQLException 設定中に例外が起きた場合
   */
  private static void stubCountAndRows(
      final Connection connection, final long count, final ResultSet rows) throws SQLException {
    PreparedStatement countStatement = mock(PreparedStatement.class);
    when(countStatement.executeQuery())
        .thenReturn(MockResultSetBuilder.builder().columns("cnt").row(count).build());
    PreparedStatement rowStatement = mock(PreparedStatement.class);
    when(rowStatement.executeQuery()).thenReturn(rows);
    when(connection.prepareStatement(anyString())).thenReturn(rowStatement);
    when(connection.prepareStatement(contains("COUNT(*)"))).thenReturn(countStatement);
  }
}
