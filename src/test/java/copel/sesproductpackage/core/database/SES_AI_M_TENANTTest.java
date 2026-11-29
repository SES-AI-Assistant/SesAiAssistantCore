package copel.sesproductpackage.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.amazonaws.regions.Regions;
import com.amazonaws.services.sqs.AmazonSQS;
import com.amazonaws.services.sqs.AmazonSQSClientBuilder;
import com.amazonaws.services.sqs.model.SendMessageRequest;
import com.amazonaws.services.sqs.model.SendMessageResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import copel.sesproductpackage.core.api.gpt.schema.entity.FilteringRules;
import copel.sesproductpackage.core.api.gpt.schema.entity.MatchEvaluateResponseSchema.EvaluateType;
import copel.sesproductpackage.core.internal.SesAiAssistantWebAppNotifierRequestEntity;
import copel.sesproductpackage.core.unit.IngestLimitLevel;
import copel.sesproductpackage.core.unit.OriginalDateTime;
import copel.sesproductpackage.core.util.DBConnection;
import copel.sesproductpackage.core.util.ObjectMapperFactory;
import copel.sesproductpackage.tools.testsupport.config.TestProperty;
import copel.sesproductpackage.tools.testsupport.db.JdbcMocks;
import copel.sesproductpackage.tools.testsupport.db.MockDbConnection;
import copel.sesproductpackage.tools.testsupport.jdbc.MockResultSetBuilder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkClientException;

/** {@link SES_AI_M_TENANT} の単体テスト。 */
@TestProperty(
    key = "infrastructure/messaging/notifier-queue/url",
    value = "https://sqs.ap-northeast-1.amazonaws.com/123/notifier-queue")
class SES_AI_M_TENANTTest {

  /** テナントID。 テナント情報マスタの主キーであり、テナント条件を付けない。 */
  private static final String TENANT_ID = "T001";

  /** 登録日時の文字列。 */
  private static final String REGISTER_DATE_TEXT = "2026-01-15 10:00:00";

  /** 取得結果の列。 マッチング強度の列を含む。 */
  private static final String[] COLUMNS = {
    "tenant_id",
    "tenant_name",
    "tenant_status_cd",
    "match_must_level",
    "match_want_level",
    "register_date",
    "register_user",
    "monthly_ingest_limit"
  };

  /**
   * 準備文のモックを作り、接続の prepareStatement がその準備文を返すように設定する。
   *
   * @param connection 接続のモック
   * @param updated executeUpdate が返す更新件数
   * @return 準備文のモック
   * @throws SQLException 設定中に例外が起きた場合
   */
  private static PreparedStatement stubUpdate(final Connection connection, final int updated)
      throws SQLException {
    PreparedStatement statement = mock(PreparedStatement.class);
    when(statement.executeUpdate()).thenReturn(updated);
    when(connection.prepareStatement(anyString())).thenReturn(statement);
    return statement;
  }

  @Nested
  class コンストラクタ {

    @Nested
    class 異常系 {

      /**
       * テナントIDが null の場合に生成を拒否することを確かめる。 テナント情報は主キーのテナントIDで識別する。
       *
       * @given テナントIDが null
       * @when SES_AI_M_TENANT を null で生成する
       * @then IllegalArgumentExceptionを投げる
       */
      @Test
      void テナントIDがnullの場合_IllegalArgumentExceptionを投げる() {
        assertThatThrownBy(() -> new SES_AI_M_TENANT(null))
            .isInstanceOf(IllegalArgumentException.class);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 新規のテナントのマッチング強度が DDL の既定値と同じになることを確かめる。 新規登録で既存テナントと同じ既定の絞り込みを保つため、既定値を固定する。
       *
       * @given テナントIDが "T001" だけを指定して生成する
       * @when マッチング強度の必須と尚可を取得する
       * @then 必須に FullyMet、尚可に NotMet を返す
       */
      @Test
      void テナントIDだけで生成した場合_必須にFullyMetと尚可にNotMetを返す() {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);

        assertThat(tenant.getMatchMustLevel()).isEqualTo(EvaluateType.FullyMet);
        assertThat(tenant.getMatchWantLevel()).isEqualTo(EvaluateType.NotMet);
      }
    }
  }

  @Nested
  class insert {

    @Nested
    class 正常系 {

      /**
       * テナント情報を登録するSQLにマッチング強度の列を含めて実行することを確かめる。 テナント情報の列が欠けると登録できないため、列の並びを固定する。
       *
       * @given テナントIDが "T001"、テナント名が "テナントA"、ステータス区分が "01"、登録日時が "2026-01-15 10:00:00"、登録ユーザーが
       *     "U001"
       * @when insert を接続で実行する
       * @then 8個の列を含むINSERT文を準備し、テナント情報を設定して1件を返し、月次取込上限に nullを設定する
       */
      @MockDbConnection
      @Test
      void テナント情報が揃っている場合_1件を返す(final Connection connection) throws SQLException {
        PreparedStatement statement = stubUpdate(connection, 1);
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setTenantName("テナントA");
        tenant.setTenantStatusCd("01");
        tenant.setRegisterDate(new OriginalDateTime(REGISTER_DATE_TEXT));
        tenant.setRegisterUser("U001");

        assertThat(tenant.insert(connection)).isEqualTo(1);

        verify(connection)
            .prepareStatement(
                "INSERT INTO SES_AI_M_TENANT (tenant_id, tenant_name, tenant_status_cd,"
                    + " match_must_level, match_want_level, register_date, register_user,"
                    + " monthly_ingest_limit) VALUES (?, ?, ?, ?, ?, ?, ?, ?)");
        verify(statement).setString(1, TENANT_ID);
        verify(statement).setString(2, "テナントA");
        verify(statement).setString(3, "01");
        verify(statement).setTimestamp(6, Timestamp.valueOf(REGISTER_DATE_TEXT));
        verify(statement).setString(7, "U001");
        verify(statement).setObject(8, null);
      }

      /**
       * 月次取込上限を指定して登録すると、上限の値を登録することを確かめる。 テナントごとの取込上限は登録時に保存する必要があるためである。
       *
       * @given テナントIDが "T001"、月次取込上限が 1000、更新件数が 1 件
       * @when insert を接続で実行する
       * @then 月次取込上限の位置に 1000 を設定し、1件を返す
       */
      @MockDbConnection
      @Test
      void 月次取込上限が指定されている場合_上限の値を設定して1件を返す(final Connection connection) throws SQLException {
        PreparedStatement statement = stubUpdate(connection, 1);
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMonthlyIngestLimit(1000L);

        assertThat(tenant.insert(connection)).isEqualTo(1);

        verify(statement).setObject(8, 1000L);
      }

      /**
       * マッチング強度を指定して登録すると、指定した列挙名の文字列で保存することを確かめる。 テナントごとの絞り込みの強さを登録時に保存する。
       *
       * @given テナントIDが "T001"、必須が PartiallyMet、尚可が FullyMet、更新件数が 1 件
       * @when insert を接続で実行する
       * @then 必須に "PartiallyMet"、尚可に "FullyMet" を設定し、1件を返す
       */
      @MockDbConnection
      @Test
      void マッチング強度が指定されている場合_必須PartiallyMetと尚可FullyMetを設定して1件を返す(final Connection connection)
          throws SQLException {
        PreparedStatement statement = stubUpdate(connection, 1);
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMatchMustLevel(EvaluateType.PartiallyMet);
        tenant.setMatchWantLevel(EvaluateType.FullyMet);

        assertThat(tenant.insert(connection)).isEqualTo(1);

        verify(statement).setString(4, "PartiallyMet");
        verify(statement).setString(5, "FullyMet");
      }

      /**
       * マッチング強度を指定せず生成したテナントを、既定値で登録することを確かめる。 新規テナントの絞り込みを既存テナントと同じ既定値にそろえる。
       *
       * @given テナントIDが "T001" だけを指定して生成され、更新件数が 1 件
       * @when insert を接続で実行する
       * @then 必須に FullyMet、尚可に NotMet を設定し、1件を返す
       */
      @MockDbConnection
      @Test
      void マッチング強度が既定値の場合_必須FullyMetと尚可NotMetを設定して1件を返す(final Connection connection)
          throws SQLException {
        PreparedStatement statement = stubUpdate(connection, 1);

        assertThat(new SES_AI_M_TENANT(TENANT_ID).insert(connection)).isEqualTo(1);

        verify(statement).setString(4, "FullyMet");
        verify(statement).setString(5, "NotMet");
      }
    }

    @Nested
    class 境界値 {

      /**
       * 登録日時が未設定の場合に日時にnullを設定することを確かめる。 登録日時は必須の列ではないため、未設定でも登録できる必要がある。
       *
       * @given テナントIDが "T001"、登録日時が未設定、更新件数が 1 件
       * @when insert を接続で実行する
       * @then 登録日時の位置に null を設定し、1件を返す
       */
      @MockDbConnection
      @Test
      void 登録日時が未設定の場合_登録日時にnullを設定して1件を返す(final Connection connection) throws SQLException {
        PreparedStatement statement = stubUpdate(connection, 1);

        assertThat(new SES_AI_M_TENANT(TENANT_ID).insert(connection)).isEqualTo(1);

        verify(statement).setTimestamp(6, null);
      }

      /**
       * マッチング強度が未設定の場合に、両方の列にnullを設定することを確かめる。 null は制限なしとして保存するため、値を書き込まないことを守る。
       *
       * @given テナントIDが "T001"、必須と尚可が null、更新件数が 1 件
       * @when insert を接続で実行する
       * @then マッチング強度の位置に null を設定し、1件を返す
       */
      @MockDbConnection
      @Test
      void マッチング強度が未設定の場合_NULLを設定して1件を返す(final Connection connection) throws SQLException {
        PreparedStatement statement = stubUpdate(connection, 1);
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMatchMustLevel(null);
        tenant.setMatchWantLevel(null);

        assertThat(tenant.insert(connection)).isEqualTo(1);

        verify(statement).setString(4, null);
        verify(statement).setString(5, null);
      }
    }
  }

  @Nested
  class selectByPk {

    @Nested
    class 正常系 {

      /**
       * テナントIDが一致する行の項目とマッチング強度を読み込むことを確かめる。 画面で編集する前に、保存済みのテナント情報とマッチング強度を読み込む必要がある。
       *
       * @given テナントIDが "T001"、SELECT の結果が 1 行、テナント名 "テナントA"、ステータス区分 "01"、必須 PartiallyMet、尚可
       *     NotMet、月次取込上限 1000
       * @when selectByPk を接続で実行する
       * @then trueを返し、テナント名、ステータス区分、必須と尚可のマッチング強度、月次取込上限 1000 を読み込む
       */
      @MockDbConnection
      @Test
      void 該当行がある場合_trueを返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row(
                    TENANT_ID,
                    "テナントA",
                    "01",
                    "PartiallyMet",
                    "NotMet",
                    REGISTER_DATE_TEXT,
                    "U001",
                    1000L)
                .build());
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);

        assertThat(tenant.selectByPk(connection)).isTrue();

        assertThat(tenant.getTenantName()).isEqualTo("テナントA");
        assertThat(tenant.getTenantStatusCd()).isEqualTo("01");
        assertThat(tenant.getMatchMustLevel()).isEqualTo(EvaluateType.PartiallyMet);
        assertThat(tenant.getMatchWantLevel()).isEqualTo(EvaluateType.NotMet);
        assertThat(tenant.getMonthlyIngestLimit()).isEqualTo(1000L);
      }

      /**
       * 該当行が無い場合に false を返し、項目を変えないことを確かめる。 存在しないテナントを読み込んでも、入力中の値を壊さない。
       *
       * @given テナントIDが "T001"、SELECT の結果が 0 行
       * @when selectByPk を接続で実行する
       * @then falseを返し、テナント名を変えない
       */
      @MockDbConnection
      @Test
      void 該当行が無い場合_falseを返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(connection, MockResultSetBuilder.builder().columns(COLUMNS).build());
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);

        assertThat(tenant.selectByPk(connection)).isFalse();

        assertThat(tenant.getTenantName()).isNull();
      }
    }

    @Nested
    class 境界値 {

      /**
       * マッチング強度の列が NULL の行を読み込む場合に、強度を null として読み込むことを確かめる。 NULL は制限なしとして扱うため、列挙値に変換せずに読み込む。
       *
       * @given テナントIDが "T001"、SELECT の結果が 1 行で必須と尚可の列が NULL
       * @when selectByPk を接続で実行する
       * @then trueを返し、必須と尚可のマッチング強度を null のまま読み込む
       */
      @MockDbConnection
      @Test
      void マッチング強度が未設定の行の場合_強度をnullで読み込んでtrueを返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row(TENANT_ID, "テナントA", "01", null, null, REGISTER_DATE_TEXT, "U001", 1000L)
                .build());
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);

        assertThat(tenant.selectByPk(connection)).isTrue();

        assertThat(tenant.getMatchMustLevel()).isNull();
        assertThat(tenant.getMatchWantLevel()).isNull();
      }

      /**
       * 月次取込上限の列が NULL の行を読み込む場合に、上限を null として読み込むことを確かめる。 NULL は無制限として扱うため、0 のような値に変換しない。
       *
       * @given テナントIDが "T001"、SELECT の結果が 1 行で月次取込上限が NULL
       * @when selectByPk を接続で実行する
       * @then trueを返し、月次取込上限を null のまま読み込む
       */
      @MockDbConnection
      @Test
      void 月次取込上限が未設定の行の場合_上限をnullで読み込んでtrueを返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row(
                    TENANT_ID,
                    "テナントA",
                    "01",
                    "FullyMet",
                    "NotMet",
                    REGISTER_DATE_TEXT,
                    "U001",
                    null)
                .build());
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);

        assertThat(tenant.selectByPk(connection)).isTrue();

        assertThat(tenant.getMonthlyIngestLimit()).isNull();
      }

      /**
       * テナントIDが null の場合に DB を呼ばないことを確かめる。 キーの無い問い合わせは全件を返す恐れがある。
       *
       * @given テナントIDが null
       * @when selectByPk を接続で実行する
       * @then falseを返し、SQL の準備を呼ばない
       */
      @MockDbConnection
      @Test
      void テナントIDがnullの場合_DBを呼ばずfalseを返す(final Connection connection) throws SQLException {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setTenantId(null);

        assertThat(tenant.selectByPk(connection)).isFalse();

        verify(connection, never()).prepareStatement(anyString());
      }
    }
  }

  @Nested
  class updateByPk {

    @Nested
    class 正常系 {

      /**
       * テナントIDが一致する行のテナント名、ステータス区分、マッチング強度、月次取込上限を更新することを確かめる。 テナント情報と上限の変更を保存する。
       *
       * @given テナントIDが "T001"、テナント名が "テナントB"、ステータス区分が "02"、必須が PartiallyMet、尚可が FullyMet、月次取込上限が
       *     2000、更新件数が 1 件
       * @when updateByPk を接続で実行する
       * @then テナント名、ステータス区分、必須、尚可、月次取込上限、テナントIDの順に設定して更新し、trueを返す
       */
      @MockDbConnection
      @Test
      void 更新件数が1件の場合_更新してtrueを返す(final Connection connection) throws SQLException {
        PreparedStatement statement = stubUpdate(connection, 1);
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setTenantName("テナントB");
        tenant.setTenantStatusCd("02");
        tenant.setMatchMustLevel(EvaluateType.PartiallyMet);
        tenant.setMatchWantLevel(EvaluateType.FullyMet);
        tenant.setMonthlyIngestLimit(2000L);

        assertThat(tenant.updateByPk(connection)).isTrue();

        verify(connection)
            .prepareStatement(
                "UPDATE SES_AI_M_TENANT SET tenant_name = ?, tenant_status_cd = ?,"
                    + " match_must_level = ?, match_want_level = ?, monthly_ingest_limit = ?"
                    + " WHERE tenant_id = ?");
        verify(statement).setString(1, "テナントB");
        verify(statement).setString(2, "02");
        verify(statement).setString(3, "PartiallyMet");
        verify(statement).setString(4, "FullyMet");
        verify(statement).setObject(5, 2000L);
        verify(statement).setString(6, TENANT_ID);
      }
    }

    @Nested
    class 異常系 {

      /**
       * 更新件数が 0 件の場合に false を返すことを確かめる。 対象のテナントが無いときに更新成功と誤認しない。
       *
       * @given テナントIDが "T001"、更新件数が 0 件
       * @when updateByPk を接続で実行する
       * @then falseを返す
       */
      @MockDbConnection
      @Test
      void 更新件数が0件の場合_falseを返す(final Connection connection) throws SQLException {
        stubUpdate(connection, 0);

        assertThat(new SES_AI_M_TENANT(TENANT_ID).updateByPk(connection)).isFalse();
      }
    }

    @Nested
    class 境界値 {

      /**
       * マッチング強度が未設定の場合に、両方の列へnullを設定して更新することを確かめる。 null は制限なしとして保存するため、既存の強度を残さず書き換えることを守る。
       *
       * @given テナントIDが "T001"、必須と尚可が null、更新件数が 1 件
       * @when updateByPk を接続で実行する
       * @then マッチング強度の位置に null を設定し、trueを返す
       */
      @MockDbConnection
      @Test
      void マッチング強度が未設定の場合_NULLを設定して更新しtrueを返す(final Connection connection) throws SQLException {
        PreparedStatement statement = stubUpdate(connection, 1);
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMatchMustLevel(null);
        tenant.setMatchWantLevel(null);

        assertThat(tenant.updateByPk(connection)).isTrue();

        verify(statement).setString(3, null);
        verify(statement).setString(4, null);
      }

      /**
       * テナントIDが null の場合に DB を呼ばずに false を返すことを確かめる。 キーの無い更新は全テナントを書き換える恐れがある。
       *
       * @given テナントIDが null
       * @when updateByPk を接続で実行する
       * @then SQL の準備を呼ばず、falseを返す
       */
      @MockDbConnection
      @Test
      void テナントIDがnullの場合_DBを呼ばずにfalseを返す(final Connection connection) throws SQLException {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setTenantId(null);

        assertThat(tenant.updateByPk(connection)).isFalse();

        verify(connection, never()).prepareStatement(anyString());
      }
    }
  }

  @Nested
  class deleteByPk {

    @Nested
    class 正常系 {

      /**
       * テナントIDが一致する行を削除することを確かめる。 不要になったテナント情報を残さない。
       *
       * @given テナントIDが "T001"、削除件数が 1 件
       * @when deleteByPk を接続で実行する
       * @then テナントIDを条件にして削除し、trueを返す
       */
      @MockDbConnection
      @Test
      void 削除件数が1件の場合_削除してtrueを返す(final Connection connection) throws SQLException {
        PreparedStatement statement = stubUpdate(connection, 1);

        assertThat(new SES_AI_M_TENANT(TENANT_ID).deleteByPk(connection)).isTrue();

        verify(connection).prepareStatement("DELETE FROM SES_AI_M_TENANT WHERE tenant_id = ?");
        verify(statement).setString(1, TENANT_ID);
      }

      /**
       * 削除件数が 0 件の場合に false を返すことを確かめる。 対象のテナントが無いときに削除成功と誤認しない。
       *
       * @given テナントIDが "T001"、削除件数が 0 件
       * @when deleteByPk を接続で実行する
       * @then falseを返す
       */
      @MockDbConnection
      @Test
      void 削除件数が0件の場合_falseを返す(final Connection connection) throws SQLException {
        stubUpdate(connection, 0);

        assertThat(new SES_AI_M_TENANT(TENANT_ID).deleteByPk(connection)).isFalse();
      }
    }

    @Nested
    class 境界値 {

      /**
       * テナントIDが null の場合に DB を呼ばずに false を返すことを確かめる。 キーの無い削除は全テナントを消す恐れがある。
       *
       * @given テナントIDが null
       * @when deleteByPk を接続で実行する
       * @then SQL の準備を呼ばず、falseを返す
       */
      @MockDbConnection
      @Test
      void テナントIDがnullの場合_DBを呼ばずにfalseを返す(final Connection connection) throws SQLException {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setTenantId(null);

        assertThat(tenant.deleteByPk(connection)).isFalse();

        verify(connection, never()).prepareStatement(anyString());
      }
    }
  }

  @Nested
  class toFilteringRules {

    @Nested
    class 正常系 {

      /**
       * 必須と尚可が FullyMet か PartiallyMet の場合に、その強度をしきい値にすることを確かめる。 画面で選べる強度を、そのまま AI の絞り込みに渡す。
       *
       * @given 必須が CsvSource の1列目、尚可が2列目の強度で、3列目と4列目が期待するしきい値
       * @when toFilteringRules を呼び出す
       * @then 必須と尚可のしきい値に指定した強度を設定し、その他制約を必須にしたルールを返す
       */
      @ParameterizedTest
      @CsvSource({
        "FullyMet, FullyMet, FullyMet, FullyMet",
        "FullyMet, PartiallyMet, FullyMet, PartiallyMet",
        "PartiallyMet, FullyMet, PartiallyMet, FullyMet",
        "PartiallyMet, PartiallyMet, PartiallyMet, PartiallyMet"
      })
      void 必須と尚可がFullyMetかPartiallyMetの場合_指定した強度をしきい値にしたルールを返す(
          final EvaluateType must,
          final EvaluateType want,
          final EvaluateType expectedMust,
          final EvaluateType expectedWant) {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMatchMustLevel(must);
        tenant.setMatchWantLevel(want);

        FilteringRules rules = tenant.toFilteringRules();

        assertThat(rules.getMustSkillLevel()).isEqualTo(expectedMust);
        assertThat(rules.getWantSkillLevel()).isEqualTo(expectedWant);
        assertThat(rules.isOtherConstraintsRequired()).isTrue();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 尚可が NotMet の場合に、尚可のしきい値を null にすることを確かめる。 NotMet は制限なしを表すため、尚可の判定を外すことを守る。
       *
       * @given 必須が CsvSource の1列目、尚可が NotMet で、2列目が期待する必須のしきい値
       * @when toFilteringRules を呼び出す
       * @then 必須のしきい値に指定した強度を設定し、尚可のしきい値を null にしたルールを返す
       */
      @ParameterizedTest
      @CsvSource({"FullyMet, FullyMet", "PartiallyMet, PartiallyMet"})
      void 尚可がNotMetの場合_尚可のしきい値をnullにしたルールを返す(
          final EvaluateType must, final EvaluateType expectedMust) {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMatchMustLevel(must);
        tenant.setMatchWantLevel(EvaluateType.NotMet);

        FilteringRules rules = tenant.toFilteringRules();

        assertThat(rules.getMustSkillLevel()).isEqualTo(expectedMust);
        assertThat(rules.getWantSkillLevel()).isNull();
      }

      /**
       * 必須が NotMet の場合に、必須のしきい値を null にすることを確かめる。 NotMet は制限なしを表すため、必須の判定を外すことを守る。
       *
       * @given 必須が NotMet、尚可が CsvSource の2列目の強度で、2列目が期待する尚可のしきい値
       * @when toFilteringRules を呼び出す
       * @then 必須のしきい値を null にし、尚可のしきい値に指定した強度を設定したルールを返す
       */
      @ParameterizedTest
      @CsvSource({"FullyMet, FullyMet", "PartiallyMet, PartiallyMet"})
      void 必須がNotMetの場合_必須のしきい値をnullにしたルールを返す(
          final EvaluateType want, final EvaluateType expectedWant) {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMatchMustLevel(EvaluateType.NotMet);
        tenant.setMatchWantLevel(want);

        FilteringRules rules = tenant.toFilteringRules();

        assertThat(rules.getMustSkillLevel()).isNull();
        assertThat(rules.getWantSkillLevel()).isEqualTo(expectedWant);
      }

      /**
       * 必須と尚可が NotMet の場合に、両方のしきい値を null にすることを確かめる。 両方が制限なしの設定で、どちらの判定も外すことを守る。
       *
       * @given 必須と尚可が NotMet
       * @when toFilteringRules を呼び出す
       * @then 必須と尚可のしきい値を null にしたルールを返す
       */
      @Test
      void 必須と尚可がNotMetの場合_両方のしきい値をnullにしたルールを返す() {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMatchMustLevel(EvaluateType.NotMet);
        tenant.setMatchWantLevel(EvaluateType.NotMet);

        FilteringRules rules = tenant.toFilteringRules();

        assertThat(rules.getMustSkillLevel()).isNull();
        assertThat(rules.getWantSkillLevel()).isNull();
      }

      /**
       * 必須と尚可が未設定の場合に、両方のしきい値を null にすることを確かめる。 未設定は制限なしとして扱うため、判定を外すことを守る。
       *
       * @given 必須と尚可が null
       * @when toFilteringRules を呼び出す
       * @then 必須と尚可のしきい値を null にしたルールを返す
       */
      @Test
      void 必須と尚可が未設定の場合_両方のしきい値をnullにしたルールを返す() {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMatchMustLevel(null);
        tenant.setMatchWantLevel(null);

        FilteringRules rules = tenant.toFilteringRules();

        assertThat(rules.getMustSkillLevel()).isNull();
        assertThat(rules.getWantSkillLevel()).isNull();
      }

      /**
       * 必須と尚可が Unknown の場合に、両方のしきい値を null にすることを確かめる。 Unknown
       * をしきい値にすると判定の全件が除外されるため、制限なしとして扱うことを守る。
       *
       * @given 必須と尚可が Unknown
       * @when toFilteringRules を呼び出す
       * @then 必須と尚可のしきい値を null にしたルールを返す
       */
      @Test
      void 必須と尚可がUnknownの場合_両方のしきい値をnullにしたルールを返す() {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setMatchMustLevel(EvaluateType.Unknown);
        tenant.setMatchWantLevel(EvaluateType.Unknown);

        FilteringRules rules = tenant.toFilteringRules();

        assertThat(rules.getMustSkillLevel()).isNull();
        assertThat(rules.getWantSkillLevel()).isNull();
      }
    }
  }

  @Nested
  class isSuspended {

    @Nested
    class 正常系 {

      /**
       * ステータス区分が "02" の行を読み込んだ場合に、停止中と判定することを確かめる。 停止中のテナントは取込を止める必要があるため、"02" だけを停止として扱うことを守る。
       *
       * @given テナントIDが "T001"、SELECT の結果が 1 行でステータス区分が "02"
       * @when 行を selectByPk で読み込んだ後に isSuspended を呼び出す
       * @then selectByPk が true を返し、isSuspended が true を返す
       */
      @MockDbConnection
      @Test
      void ステータス区分が02の場合_trueを返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row(
                    TENANT_ID,
                    "テナントA",
                    "02",
                    "PartiallyMet",
                    "NotMet",
                    REGISTER_DATE_TEXT,
                    "U001",
                    null)
                .build());
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        assertThat(tenant.selectByPk(connection)).isTrue();

        assertThat(tenant.isSuspended()).isTrue();
      }

      /**
       * ステータス区分が "01" の行を読み込んだ場合に、稼働中と判定して取込を止めないことを確かめる。
       * 稼働中のテナントは取込とマッチングを通常どおり行う必要があるため、停止と判定しないことを守る。
       *
       * @given テナントIDが "T001"、SELECT の結果が 1 行でステータス区分が "01"
       * @when 行を selectByPk で読み込んだ後に isSuspended を呼び出す
       * @then selectByPk が true を返し、isSuspended が false を返す
       */
      @MockDbConnection
      @Test
      void ステータス区分が01の場合_falseを返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row(
                    TENANT_ID,
                    "テナントA",
                    "01",
                    "PartiallyMet",
                    "NotMet",
                    REGISTER_DATE_TEXT,
                    "U001",
                    null)
                .build());
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        assertThat(tenant.selectByPk(connection)).isTrue();

        assertThat(tenant.isSuspended()).isFalse();
      }
    }

    @Nested
    class 境界値 {

      /**
       * "02" 以外のステータス区分の値は稼働扱いとし、停止と判定しないことを確かめる。 旧データや未設定の行で誤って取込を止めないため、停止は "02" だけに限ることを守る。
       *
       * @given tenant_status_cd が NullSource と ValueSource の各値で、null、空文字、"00"、"1" のいずれか
       * @when isSuspended を呼び出す
       * @then falseを返す
       */
      @ParameterizedTest
      @NullSource
      @ValueSource(strings = {"", "00", "1"})
      void ステータス区分が00や1や空文字やnullの場合_falseを返す(final String statusCd) {
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        tenant.setTenantStatusCd(statusCd);

        assertThat(tenant.isSuspended()).isFalse();
      }

      /**
       * テナント情報の行が無い場合に、停止と判定しないことを確かめる。 存在しないテナントを停止扱いにすると、取込の判定が誤るため稼働扱いにすることを守る。
       *
       * @given テナントIDが "T001"、SELECT の結果が 0 行で selectByPk が false を返す
       * @when isSuspended を呼び出す
       * @then falseを返す
       */
      @MockDbConnection
      @Test
      void テナント情報の行が無い場合_falseを返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(connection, MockResultSetBuilder.builder().columns(COLUMNS).build());
        SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
        assertThat(tenant.selectByPk(connection)).isFalse();

        assertThat(tenant.isSuspended()).isFalse();
      }
    }
  }

  /** 通知のタイトル。 仕様の文言と同じにする。 */
  private static final String NOTIFY_TITLE = "取込上限のお知らせ";

  /** 利用者の取得結果の列。 */
  private static final String[] USER_COLUMNS = {
    "user_id", "user_name", "role_cd", "plan_cd", "register_date", "register_user", "tenant_id"
  };

  /** SQS クライアントのビルダーの静的メソッドのモック。テスト後に解除する。 */
  private MockedStatic<AmazonSQSClientBuilder> builderStatic;

  /** SQS クライアントのモック。送信された要求を確かめる。 */
  private AmazonSQS sqsClient;

  /** SQS クライアントの作成をモックに差し替える。 生成時に実 AWS へ接続しないようにするため。 */
  @BeforeEach
  void SQSクライアントの作成をモックに差し替える() {
    builderStatic = mockStatic(AmazonSQSClientBuilder.class);
    AmazonSQSClientBuilder builder = mock(AmazonSQSClientBuilder.class);
    lenient().when(builder.withRegion(any(Regions.class))).thenReturn(builder);
    lenient().when(builder.withEndpointConfiguration(any())).thenReturn(builder);
    lenient().when(builder.withCredentials(any())).thenReturn(builder);
    sqsClient = mock(AmazonSQS.class);
    when(builder.build()).thenReturn(sqsClient);
    builderStatic.when(AmazonSQSClientBuilder::standard).thenReturn(builder);
    lenient()
        .when(sqsClient.sendMessage(any(SendMessageRequest.class)))
        .thenReturn(new SendMessageResult());
  }

  /** SQS クライアントの作成のモックを解除する。 */
  @AfterEach
  void SQSクライアントの作成のモックを解除する() {
    builderStatic.close();
  }

  /**
   * 上限を指定したテナントを作る。
   *
   * @param limit 月次取込上限。null は無制限
   * @return テナント
   */
  private static SES_AI_M_TENANT テナントを作る(final Long limit) {
    SES_AI_M_TENANT tenant = new SES_AI_M_TENANT(TENANT_ID);
    tenant.setMonthlyIngestLimit(limit);
    return tenant;
  }

  /**
   * 利用者の1行を作る。 ロールの番号は null を含めて指定する。
   *
   * @param userId ユーザーID
   * @param roleCode ロールのコード値。null は未設定
   * @param tenantId 利用者のテナントID
   * @return 利用者の1行
   */
  private static Object[] 利用者の行(final String userId, final String roleCode, final String tenantId) {
    return new Object[] {userId, "利用者", roleCode, "10", "2026-01-15 10:00:00", "U000", tenantId};
  }

  /**
   * 利用者の取得結果を返す準備文を設定する。
   *
   * @param connection DB 接続のモック
   * @param rows 利用者の行
   * @return 準備文のモック
   * @throws SQLException 設定中に例外が起きた場合
   */
  private static PreparedStatement 利用者を返すように設定する(
      final Connection connection, final Object[]... rows) throws SQLException {
    MockResultSetBuilder builder = MockResultSetBuilder.builder().columns(USER_COLUMNS);
    for (Object[] row : rows) {
      builder = builder.row(row);
    }
    return JdbcMocks.stubQuery(connection, builder.build());
  }

  /**
   * 送信された通知を、送信の順に読み直す。
   *
   * @return 送信された通知
   * @throws JsonProcessingException 本文の読み直しに失敗した場合
   */
  private List<SesAiAssistantWebAppNotifierRequestEntity> 送信された通知() throws JsonProcessingException {
    ArgumentCaptor<SendMessageRequest> captor = ArgumentCaptor.forClass(SendMessageRequest.class);
    verify(sqsClient, atLeast(0)).sendMessage(captor.capture());
    List<SesAiAssistantWebAppNotifierRequestEntity> sent = new ArrayList<>();
    for (SendMessageRequest request : captor.getAllValues()) {
      sent.add(
          ObjectMapperFactory.OBJECT_MAPPER.readValue(
              request.getMessageBody(), SesAiAssistantWebAppNotifierRequestEntity.class));
    }
    return sent;
  }

  /**
   * テナントのクラスのログを集めるアペンダーを付ける。 テストの後に外す必要があるため、呼び出し側で detach する。
   *
   * @return 付けたアペンダー
   */
  private static ListAppender<ILoggingEvent> ログを集める() {
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    ((Logger) LoggerFactory.getLogger(SES_AI_M_TENANT.class)).addAppender(appender);
    return appender;
  }

  /**
   * テナントのクラスのログを集めるアペンダーを外す。
   *
   * @param appender 外すアペンダー
   */
  private static void ログの収集を止める(final ListAppender<ILoggingEvent> appender) {
    ((Logger) LoggerFactory.getLogger(SES_AI_M_TENANT.class)).detachAppender(appender);
  }

  @Nested
  class isIngestUnlimited {

    @Nested
    class 正常系 {

      /**
       * 上限が1000の場合に、無制限ではないと判定することを確かめる。 有効な上限のテナントだけ停止と通知を判定する仕様を守るためである。
       *
       * @given テナントIDが "T001"、月次取込上限が 1000
       * @when isIngestUnlimited を実行する
       * @then falseを返す
       */
      @Test
      void 上限が1000の場合_falseを返す() {
        assertThat(テナントを作る(1000L).isIngestUnlimited()).isFalse();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 上限が未設定の場合に、無制限と判定することを確かめる。 上限が NULL のテナントは停止も通知もしない仕様を守るためである。
       *
       * @given テナントIDが "T001"、月次取込上限が null
       * @when isIngestUnlimited を実行する
       * @then trueを返す
       */
      @Test
      void 上限がnullの場合_trueを返す() {
        assertThat(テナントを作る(null).isIngestUnlimited()).isTrue();
      }

      /**
       * 上限が 0 以下の場合に、無制限と判定して WARN のログを残すことを確かめる。 DB の想定外の値で取込を誤って止めないため、運用で気付けるようにするためである。
       *
       * @given テナントIDが "T001"、月次取込上限が 0 または -1
       * @when isIngestUnlimited を実行する
       * @then trueを返し、WARN のログを1件以上残す
       */
      @ParameterizedTest
      @ValueSource(longs = {0L, -1L})
      void 上限が0以下の場合_trueを返す(final long limit) {
        ListAppender<ILoggingEvent> appender = ログを集める();
        boolean unlimited;
        try {
          unlimited = テナントを作る(limit).isIngestUnlimited();
        } finally {
          ログの収集を止める(appender);
        }

        assertThat(unlimited).isTrue();
        assertThat(appender.list)
            .anyMatch(
                event ->
                    event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains(TENANT_ID));
      }
    }
  }

  @Nested
  class judge {

    @Nested
    class 正常系 {

      /**
       * 件数が閾値に達しない場合に、区分 NONE を返すことを確かめる。 閾値に達するまでは取込を止めず、通知も送らないためである。
       *
       * @given 上限と件数が CsvSource の各行の値、件数は 80 パーセント未満
       * @when judge を件数で実行する
       * @then NONEを返す
       */
      @ParameterizedTest
      @CsvSource({"1000, 799", "7, 5"})
      void 件数が閾値未満の場合_NONEを返す(final long limit, final long count) {
        assertThat(テナントを作る(limit).judge(count)).isEqualTo(IngestLimitLevel.NONE);
      }

      /**
       * 件数が 80 パーセント以上の場合に、区分 WARN80 を返すことを確かめる。 90 パーセントに達する前に、利用者へ警告するためである。
       *
       * @given 上限と件数が CsvSource の各行の値、件数は 80 パーセント以上 90 パーセント未満
       * @when judge を件数で実行する
       * @then WARN80を返す
       */
      @ParameterizedTest
      @CsvSource({"1000, 800", "7, 6"})
      void 件数が80パーセント以上の場合_WARN80を返す(final long limit, final long count) {
        assertThat(テナントを作る(limit).judge(count)).isEqualTo(IngestLimitLevel.WARN80);
      }

      /**
       * 件数が 90 パーセント以上の場合に、区分 WARN90 を返すことを確かめる。 停止の前に、より強い警告を利用者に伝えるためである。
       *
       * @given 上限が 1000、件数が 900
       * @when judge を件数で実行する
       * @then WARN90を返す
       */
      @Test
      void 件数が90パーセント以上の場合_WARN90を返す() {
        assertThat(テナントを作る(1000L).judge(900L)).isEqualTo(IngestLimitLevel.WARN90);
      }

      /**
       * 件数が上限以上の場合に、区分 STOPPED を返すことを確かめる。 上限に達したら取込を止めるため、停止の区分を返す必要がある。
       *
       * @given 上限が 1000、件数が上限ちょうどと上限超えの CsvSource の各行の値
       * @when judge を件数で実行する
       * @then STOPPEDを返す
       */
      @ParameterizedTest
      @CsvSource({"1000, 1000", "1000, 1001"})
      void 件数が上限以上の場合_STOPPEDを返す(final long limit, final long count) {
        assertThat(テナントを作る(limit).judge(count)).isEqualTo(IngestLimitLevel.STOPPED);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 上限が未設定の場合に、件数が多くても停止や警告にならないことを確かめる。 上限が NULL のテナントは件数に関係なく取込を止めないためである。
       *
       * @given テナントIDが "T001"、月次取込上限が null、件数が 100000
       * @when judge を件数で実行する
       * @then NONEを返す
       */
      @Test
      void 上限がnullの場合_件数が100000でもNONEを返す() {
        assertThat(テナントを作る(null).judge(100000L)).isEqualTo(IngestLimitLevel.NONE);
      }

      /**
       * 上限が 0 以下の場合に、件数が多くても停止や警告にならないことを確かめる。 DB の想定外の値で、テナントを誤って止めないためである。
       *
       * @given テナントIDが "T001"、月次取込上限が 0 または -1、件数が 100000
       * @when judge を件数で実行する
       * @then NONEを返す
       */
      @ParameterizedTest
      @ValueSource(longs = {0L, -1L})
      void 上限が0以下の場合_件数が100000でもNONEを返す(final long limit) {
        assertThat(テナントを作る(limit).judge(100000L)).isEqualTo(IngestLimitLevel.NONE);
      }

      /**
       * 翌月になり件数が 0 に戻った場合に、区分 NONE を返して取込を再開できることを確かめる。 停止は翌月の件数で自動的に解除されるためである。
       *
       * @given 上限が 1000、件数が 0
       * @when judge を件数で実行する
       * @then NONEを返す
       */
      @Test
      void 件数が0の場合_NONEを返す() {
        assertThat(テナントを作る(1000L).judge(0L)).isEqualTo(IngestLimitLevel.NONE);
      }

      /**
       * 上限を引き上げた当月で、件数が新しい上限より少なければ取込を再開できることを確かめる。 上限を増やしたときに、当月中でも停止を解除するためである。
       *
       * @given 上限が 2000 に引き上げられ、件数が 1000
       * @when judge を件数で実行する
       * @then NONEを返す
       */
      @Test
      void 上限を2000に引き上げた件数が1000の場合_NONEを返す() {
        assertThat(テナントを作る(2000L).judge(1000L)).isEqualTo(IngestLimitLevel.NONE);
      }
    }
  }

  @Nested
  class crossedLevel {

    @Nested
    class 正常系 {

      /**
       * 件数が 80 パーセントを跨いだ場合に、区分 WARN80 を返すことを確かめる。 通知は閾値を跨いだときだけ送るため、跨いだ区分を判定の結果にする。
       *
       * @given 上限と加算の前の件数と加算の後の件数が CsvSource の各行の値、799 から 800 と 5 から 6
       * @when crossedLevel を加算の前後の件数で実行する
       * @then WARN80を返す
       */
      @ParameterizedTest
      @CsvSource({"1000, 799, 800", "7, 5, 6"})
      void 件数が80パーセントを跨いだ場合_WARN80を返す(final long limit, final long before, final long after) {
        assertThat(テナントを作る(limit).crossedLevel(before, after)).isEqualTo(IngestLimitLevel.WARN80);
      }

      /**
       * 件数が 90 パーセントを跨いだ場合に、区分 WARN90 を返すことを確かめる。 停止の前に、90 パーセントの通知を1回だけ送るためである。
       *
       * @given 上限が 1000、加算の前が 899、加算の後が 900
       * @when crossedLevel を加算の前後の件数で実行する
       * @then WARN90を返す
       */
      @Test
      void 件数が90パーセントを跨いだ場合_WARN90を返す() {
        assertThat(テナントを作る(1000L).crossedLevel(899L, 900L)).isEqualTo(IngestLimitLevel.WARN90);
      }

      /**
       * 80 パーセントと 90 パーセントを一度に跨いだ場合に、最大の閾値の WARN90 だけを返すことを確かめる。 同じ加算で通知が複数届くと利用者が混乱するためである。
       *
       * @given 上限が 1000、加算の前が 750、加算の後が 950
       * @when crossedLevel を加算の前後の件数で実行する
       * @then WARN90を返す
       */
      @Test
      void 件数が80パーセントと90パーセントを一度に跨いだ場合_WARN90を返す() {
        assertThat(テナントを作る(1000L).crossedLevel(750L, 950L)).isEqualTo(IngestLimitLevel.WARN90);
      }

      /**
       * 件数が上限を跨いだ場合に、区分 STOPPED を返すことを確かめる。 上限に達した時点で取込を止めたことを利用者に伝えるためである。
       *
       * @given 上限が 1000、加算の前が 999、加算の後が 1000
       * @when crossedLevel を加算の前後の件数で実行する
       * @then STOPPEDを返す
       */
      @Test
      void 件数が上限を跨いだ場合_STOPPEDを返す() {
        assertThat(テナントを作る(1000L).crossedLevel(999L, 1000L)).isEqualTo(IngestLimitLevel.STOPPED);
      }

      /**
       * 件数が一度に上限まで跨いだ場合に、停止の STOPPED だけを返すことを確かめる。 80 と 90 と 100 を同時に跨いでも、停止の通知の1件だけにするためである。
       *
       * @given 上限が 1000、加算の前が 750、加算の後が 1000
       * @when crossedLevel を加算の前後の件数で実行する
       * @then STOPPEDを返す
       */
      @Test
      void 件数が一度に上限まで跨いだ場合_STOPPEDを返す() {
        assertThat(テナントを作る(1000L).crossedLevel(750L, 1000L)).isEqualTo(IngestLimitLevel.STOPPED);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 件数が閾値を跨がない場合に、区分 NONE を返すことを確かめる。 閾値を跨いだ1回だけ通知し、同じ通知を繰り返し送らないためである。
       *
       * @given 上限が 1000、加算の前後の件数が CsvSource の各行の値、800 から 801 と 1000 から 1001
       * @when crossedLevel を加算の前後の件数で実行する
       * @then NONEを返す
       */
      @ParameterizedTest
      @CsvSource({"800, 801", "1000, 1001"})
      void 件数が閾値を跨がない場合_NONEを返す(final long before, final long after) {
        assertThat(テナントを作る(1000L).crossedLevel(before, after)).isEqualTo(IngestLimitLevel.NONE);
      }

      /**
       * 上限が未設定の場合に、件数が閾値を跨いでも区分 NONE を返すことを確かめる。 上限が NULL のテナントは通知しない仕様を守るためである。
       *
       * @given テナントIDが "T001"、月次取込上限が null、加算の前が 999、加算の後が 1000
       * @when crossedLevel を加算の前後の件数で実行する
       * @then NONEを返す
       */
      @Test
      void 上限がnullの場合_跨いでもNONEを返す() {
        assertThat(テナントを作る(null).crossedLevel(999L, 1000L)).isEqualTo(IngestLimitLevel.NONE);
      }

      /**
       * 上限が 0 の場合に、件数が閾値を跨いでも区分 NONE を返すことを確かめる。 DB の想定外の値で、通知を誤って送らないためである。
       *
       * @given テナントIDが "T001"、月次取込上限が 0、加算の前が 999、加算の後が 1000
       * @when crossedLevel を加算の前後の件数で実行する
       * @then NONEを返す
       */
      @Test
      void 上限が0の場合_跨いでもNONEを返す() {
        assertThat(テナントを作る(0L).crossedLevel(999L, 1000L)).isEqualTo(IngestLimitLevel.NONE);
      }
    }
  }

  @Nested
  class notifyIngestLimit {

    @Nested
    class 正常系 {

      /**
       * 区分が 80 パーセントの場合に、管理者へ 80 パーセントの通知を1件送信することを確かめる。 取込の残りが少ないことを早めに伝えるためである。
       *
       * @given テナントIDが "T001"、上限が 1000、利用者 "U001" が運用のロール 30
       * @when notifyIngestLimit を区分 WARN80 と件数 800 で実行する
       * @then ユーザー "U001" に、タイトル、800件と1000件の本文、タグ ingest-limit-80、遷移先 "/" の通知を1件送信する
       */
      @MockDbConnection
      @Test
      void 区分が80パーセントの場合_ユーザーに通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の行("U001", "30", TENANT_ID));

        テナントを作る(1000L).notifyIngestLimit(IngestLimitLevel.WARN80, 800L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getUserId()).isEqualTo("U001");
        assertThat(sent.get(0).getTitle()).isEqualTo(NOTIFY_TITLE);
        assertThat(sent.get(0).getBody()).isEqualTo("今月の取込数が上限の80%に達しました（800件/1000件）。");
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-80");
        assertThat(sent.get(0).getUrl()).isEqualTo("/");
      }

      /**
       * 区分が 90 パーセントの場合に、90 パーセントの本文と件数を含む通知を1件送信することを確かめる。 停止の前の警告を利用者に伝えるためである。
       *
       * @given テナントIDが "T001"、上限が 1000、利用者 "U001" が運用のロール 30
       * @when notifyIngestLimit を区分 WARN90 と件数 900 で実行する
       * @then ユーザー "U001" に、900件と1000件の90パーセントの本文とタグ ingest-limit-90 の通知を1件送信する
       */
      @MockDbConnection
      @Test
      void 区分が90パーセントの場合_90パーセントの本文の通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の行("U001", "30", TENANT_ID));

        テナントを作る(1000L).notifyIngestLimit(IngestLimitLevel.WARN90, 900L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getBody()).isEqualTo("今月の取込数が上限の90%に達しました（900件/1000件）。");
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-90");
      }

      /**
       * 区分が停止の場合に、件数を含まない停止の本文の通知を1件送信することを確かめる。 取込が止まったことを利用者に伝えるためである。
       *
       * @given テナントIDが "T001"、上限が 1000、利用者 "U001" が運用のロール 30
       * @when notifyIngestLimit を区分 STOPPED と件数 1000 で実行する
       * @then ユーザー "U001" に、停止の本文とタグ ingest-limit-100 の通知を1件送信する
       */
      @MockDbConnection
      @Test
      void 区分が停止の場合_停止の本文の通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の行("U001", "30", TENANT_ID));

        テナントを作る(1000L).notifyIngestLimit(IngestLimitLevel.STOPPED, 1000L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getBody()).isEqualTo("今月の取込数が上限に達したため、取込を停止しました。");
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-100");
      }

      /**
       * 上限が 7 の場合に、80 パーセントの本文に 6件と 7件を埋めた通知を送ることを確かめる。 80 パーセントは 5.6
       * 件にあたるため、上限が小さい場合も件数と上限を伝えるためである。
       *
       * @given テナントIDが "T001"、上限が 7、利用者 "U001" が運用のロール 30
       * @when notifyIngestLimit を区分 WARN80 と件数 6 で実行する
       * @then ユーザー "U001" に、6件と7件の80パーセントの本文とタグ ingest-limit-80 の通知を1件送信する
       */
      @MockDbConnection
      @Test
      void 上限が7の場合_6件と7件の80パーセントの本文の通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の行("U001", "30", TENANT_ID));

        テナントを作る(7L).notifyIngestLimit(IngestLimitLevel.WARN80, 6L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getBody()).isEqualTo("今月の取込数が上限の80%に達しました（6件/7件）。");
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-80");
      }

      /**
       * 運用とシステム管理者の2人がいる場合に、ユーザーごとに1件ずつ通知を送信することを確かめる。 テナントの管理者の全員が取込の上限を知れるようにするためである。
       *
       * @given テナントIDが "T001"、利用者 "U001" が運用のロール 30、"U002" がシステム管理者のロール 99
       * @when notifyIngestLimit を区分 WARN80 と件数 800 で実行する
       * @then ユーザー "U001" と "U002" へ、それぞれ1件ずつ通知を送信する
       */
      @MockDbConnection
      @Test
      void 運用とシステム管理者の2人がいる場合_ユーザーごとに1件ずつ通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の行("U001", "30", TENANT_ID), 利用者の行("U002", "99", TENANT_ID));

        テナントを作る(1000L).notifyIngestLimit(IngestLimitLevel.WARN80, 800L);

        assertThat(送信された通知())
            .extracting(SesAiAssistantWebAppNotifierRequestEntity::getUserId)
            .containsExactly("U001", "U002");
      }

      /**
       * 同じ区分の通知を2回呼んだ場合に、同じ通知を2回送信することを確かめる。 通知済みのフラグを持たない割り切りであり、並行実行による二重通知は仕様として許容するためである。
       *
       * @given テナントIDが "T001"、上限が 1000、利用者 "U001" が運用のロール 30
       * @when notifyIngestLimit を区分 WARN80 と件数 800 で2回実行する
       * @then ユーザー "U001" へ同じタグの通知を2回送信する
       */
      @MockDbConnection
      @Test
      void 同じ区分の通知を2回呼ぶ場合_同じ通知を送信する(final Connection connection) throws Exception {
        // 仕様: 並行して実行された2つの処理が同じ件数の前後を読むと、同じ閾値を跨いだと判定して二重に通知されうる。
        // 2回目の呼び出しも宛先を読むため、読み取りの結果を設定し直す（1回目の結果は読み切られている）。
        利用者を返すように設定する(connection, 利用者の行("U001", "30", TENANT_ID));
        SES_AI_M_TENANT tenant = テナントを作る(1000L);
        tenant.notifyIngestLimit(IngestLimitLevel.WARN80, 800L);
        利用者を返すように設定する(connection, 利用者の行("U001", "30", TENANT_ID));
        tenant.notifyIngestLimit(IngestLimitLevel.WARN80, 800L);

        assertThat(送信された通知())
            .extracting(SesAiAssistantWebAppNotifierRequestEntity::getTag)
            .containsExactly("ingest-limit-80", "ingest-limit-80");
      }
    }

    @Nested
    class 異常系 {

      /**
       * 1人への送信が失敗した場合に、警告のログを残して残りのユーザーへ送信することを確かめる。 送信の失敗で他の管理者への通知を止めず、失敗した通知は再送しないためである。
       *
       * @given 利用者 "U001" と "U002" が運用のロール 30、"U001" への送信が SdkClientException を投げ、"U002" への送信は成功する
       * @when notifyIngestLimit を区分 WARN80 と件数 800 で実行する
       * @then 例外を投げず、警告のログを残し、"U001" と "U002" へ1回ずつ送信する
       */
      @MockDbConnection
      @Test
      void 利用者一人への送信が失敗する場合_警告を残し残りのユーザーに通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の行("U001", "30", TENANT_ID), 利用者の行("U002", "30", TENANT_ID));
        when(sqsClient.sendMessage(any(SendMessageRequest.class)))
            .thenThrow(SdkClientException.create("接続失敗"))
            .thenReturn(new SendMessageResult());
        ListAppender<ILoggingEvent> appender = ログを集める();
        SES_AI_M_TENANT tenant = テナントを作る(1000L);

        try {
          assertThatCode(() -> tenant.notifyIngestLimit(IngestLimitLevel.WARN80, 800L))
              .doesNotThrowAnyException();
        } finally {
          ログの収集を止める(appender);
        }

        verify(sqsClient, times(2)).sendMessage(any(SendMessageRequest.class));
        assertThat(appender.list)
            .anyMatch(
                event ->
                    event.getLevel() == Level.WARN && event.getFormattedMessage().contains("U001"));
      }

      /**
       * 宛先の取得が SQLException で失敗した場合に、警告のログを残して送信を呼ばないことを確かめる。 通知の失敗で、取込を止めないためである。
       *
       * @given 接続の取得が SQLException を投げる、上限が 1000
       * @when notifyIngestLimit を区分 WARN80 と件数 800 で実行する
       * @then 例外を投げず、警告のログを残し、送信を呼ばない
       */
      @MockDbConnection
      @Test
      void 宛先の取得がSQLExceptionの場合_警告を残し送信を呼ばない() throws Exception {
        DBConnection.setConnectionFactoryForTest(
            () -> {
              throw new SQLException("接続失敗");
            });
        ListAppender<ILoggingEvent> appender = ログを集める();
        SES_AI_M_TENANT tenant = テナントを作る(1000L);

        try {
          assertThatCode(() -> tenant.notifyIngestLimit(IngestLimitLevel.WARN80, 800L))
              .doesNotThrowAnyException();
        } finally {
          ログの収集を止める(appender);
        }

        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
        assertThat(appender.list).anyMatch(event -> event.getLevel() == Level.WARN);
      }

      /**
       * 接続の取得で実行時例外が起きた場合に、警告のログを残して送信を呼ばないことを確かめる。
       * 接続情報の初期化の失敗は実行時例外として起こりうるため、取込を止めないように捕まえるためである。
       *
       * @given 接続の取得が IllegalStateException を投げる、上限が 1000
       * @when notifyIngestLimit を区分 WARN80 と件数 800 で実行する
       * @then 例外を投げず、警告のログを残し、送信を呼ばない
       */
      @MockDbConnection
      @Test
      void 接続の取得で実行時例外が起きた場合_警告を残し送信を呼ばない() throws Exception {
        DBConnection.setConnectionFactoryForTest(
            () -> {
              throw new IllegalStateException("接続情報の初期化に失敗");
            });
        ListAppender<ILoggingEvent> appender = ログを集める();
        SES_AI_M_TENANT tenant = テナントを作る(1000L);

        try {
          assertThatCode(() -> tenant.notifyIngestLimit(IngestLimitLevel.WARN80, 800L))
              .doesNotThrowAnyException();
        } finally {
          ログの収集を止める(appender);
        }

        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
        assertThat(appender.list).anyMatch(event -> event.getLevel() == Level.WARN);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 宛先のユーザーが0人の場合に、送信せず例外を投げないことを確かめる。 テナントに管理者がいない状態でも、取込を止めないためである。
       *
       * @given テナントIDが "T001"、上限が 1000、利用者が 0 人
       * @when notifyIngestLimit を区分 WARN80 と件数 800 で実行する
       * @then 例外を投げず、通知を送信しない
       */
      @MockDbConnection
      @Test
      void 宛先のユーザーが0人の場合_何もしない(final Connection connection) throws Exception {
        利用者を返すように設定する(connection);
        SES_AI_M_TENANT tenant = テナントを作る(1000L);

        assertThatCode(() -> tenant.notifyIngestLimit(IngestLimitLevel.WARN80, 800L))
            .doesNotThrowAnyException();

        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
      }
    }

    @Nested
    class 認可 {

      /**
       * 運用またはシステム管理者のロールを持たないユーザーには、通知を送らないことを確かめる。 テナント設定を管理できない利用者に上限の通知を送らないためである。
       *
       * @given 利用者 "U001" が運用のロール 30、"U002" がシステム利用不可のロール 00、"U003" がロール未設定
       * @when notifyIngestLimit を区分 WARN80 と件数 800 で実行する
       * @then ユーザー "U001" だけに通知を1件送信する
       */
      @MockDbConnection
      @Test
      void 権限を持たないロールや未設定のユーザーがいる場合_運用のユーザーだけに通知を送信する(final Connection connection)
          throws Exception {
        利用者を返すように設定する(
            connection,
            利用者の行("U001", "30", TENANT_ID),
            利用者の行("U002", "00", TENANT_ID),
            利用者の行("U003", null, TENANT_ID));

        テナントを作る(1000L).notifyIngestLimit(IngestLimitLevel.WARN80, 800L);

        assertThat(送信された通知())
            .extracting(SesAiAssistantWebAppNotifierRequestEntity::getUserId)
            .containsExactly("U001");
      }
    }

    @Nested
    class テナント隔離 {

      /**
       * テナントAの閾値を跨いだ場合に、テナントAのユーザーだけに通知を送ることを確かめる。 他テナントのユーザーに上限の通知を届けないためである。
       *
       * @given テナントAの利用者 "U001" が運用のロール 30、テナントBの利用者 "U002" が運用のロール 30
       * @when テナントAの notifyIngestLimit を区分 WARN80 と件数 800 で実行する
       * @then テナントAのユーザー "U001" に通知を1件送信し、テナントBのユーザー "U002" への送信を呼ばない
       */
      @MockDbConnection
      @Test
      void テナントAの閾値を跨いだ場合_テナントAのユーザーだけに通知を送信する(final Connection connection) throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        AtomicReference<String> boundTenantId = new AtomicReference<>();
        doAnswer(
                invocation -> {
                  boundTenantId.set(invocation.getArgument(1));
                  return null;
                })
            .when(statement)
            .setString(eq(1), anyString());
        when(statement.executeQuery())
            .thenAnswer(
                invocation ->
                    TENANT_ID.equals(boundTenantId.get())
                        ? MockResultSetBuilder.builder()
                            .columns(USER_COLUMNS)
                            .row(利用者の行("U001", "30", TENANT_ID))
                            .build()
                        : MockResultSetBuilder.builder()
                            .columns(USER_COLUMNS)
                            .row(利用者の行("U002", "30", "T002"))
                            .build());

        テナントを作る(1000L).notifyIngestLimit(IngestLimitLevel.WARN80, 800L);

        verify(statement).setString(1, TENANT_ID);
        assertThat(送信された通知())
            .extracting(SesAiAssistantWebAppNotifierRequestEntity::getUserId)
            .containsExactly("U001");
      }
    }
  }
}
