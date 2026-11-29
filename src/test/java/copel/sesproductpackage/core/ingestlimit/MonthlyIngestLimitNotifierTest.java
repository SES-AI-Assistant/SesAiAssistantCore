package copel.sesproductpackage.core.ingestlimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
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
import copel.sesproductpackage.core.internal.SesAiAssistantWebAppNotifierRequestEntity;
import copel.sesproductpackage.core.util.DBConnection;
import copel.sesproductpackage.core.util.ObjectMapperFactory;
import copel.sesproductpackage.tools.testsupport.config.TestProperty;
import copel.sesproductpackage.tools.testsupport.db.JdbcMocks;
import copel.sesproductpackage.tools.testsupport.db.MockDbConnection;
import copel.sesproductpackage.tools.testsupport.jdbc.MockResultSetBuilder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkClientException;

// 宛先のユーザーは DB のモックで与え、SQS の送信は AWS の SQS クライアントのビルダーをモックに差し替えて確かめる。
/** {@link MonthlyIngestLimitNotifier} の単体テスト。 */
@TestProperty(
    key = "infrastructure/messaging/notifier-queue/url",
    value = "https://sqs.ap-northeast-1.amazonaws.com/123/notifier-queue")
class MonthlyIngestLimitNotifierTest {

  /** テナントID。 */
  private static final String TENANT_ID = "T001";

  /** 上限が 1000 のテナントで使う上限。 */
  private static final long LIMIT = 1000L;

  /** 利用者の取得結果の列。 */
  private static final String[] USER_COLUMNS = {
    "user_id", "user_name", "role_cd", "plan_cd", "register_date", "register_user", "tenant_id"
  };

  /** 通知のタイトル。 仕様の文言と同じにする。 */
  private static final String TITLE = "取込上限のお知らせ";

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
   * 利用者の1行を作る。 ロールの番号は null を含めて指定する。
   *
   * @param userId ユーザーID
   * @param roleCode ロールのコード値。null は未設定
   * @return 利用者の1行
   */
  private static Object[] 利用者の行(final String userId, final String roleCode) {
    return new Object[] {userId, "利用者", roleCode, "10", "2026-01-15 10:00:00", "U000", TENANT_ID};
  }

  /**
   * 利用者の行を並べた一覧を作る。 1人だけの場合も、行の配列の一覧として扱えるようにするために使う。
   *
   * @param rows 利用者の行
   * @return 利用者の行の一覧
   */
  private static List<Object[]> 利用者の一覧(final Object[]... rows) {
    return List.of(rows);
  }

  /**
   * 利用者の取得結果を返す準備文を設定する。 準備文はテナントIDの条件を確かめるために返す。
   *
   * @param connection DB 接続のモック
   * @param rows 利用者の行
   * @return 準備文のモック
   * @throws SQLException 設定中に例外が起きた場合
   */
  private static PreparedStatement 利用者を返すように設定する(
      final Connection connection, final List<Object[]> rows) throws SQLException {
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
   * 通知クラスのログを集めるアペンダーを付ける。 テストの後に外す必要があるため、呼び出し側で detach する。
   *
   * @return 付けたアペンダー
   */
  private static ListAppender<ILoggingEvent> ログを集める() {
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    ((Logger) LoggerFactory.getLogger(MonthlyIngestLimitNotifier.class)).addAppender(appender);
    return appender;
  }

  /**
   * 通知クラスのログを集めるアペンダーを外す。
   *
   * @param appender 外すアペンダー
   */
  private static void ログの収集を止める(final ListAppender<ILoggingEvent> appender) {
    ((Logger) LoggerFactory.getLogger(MonthlyIngestLimitNotifier.class)).detachAppender(appender);
  }

  @Nested
  class notifyIfCrossed {

    @Nested
    class 正常系 {

      /**
       * 件数が799から800に増えて80パーセントを跨いだ場合に、管理者へ80パーセントの通知を1件送信することを確かめる。 取込の残りが少ないことを早めに伝えるためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 799、加算の後が 800、管理者の利用者 "U001" が運用のロール 30
       * @when notifyIfCrossed を実行する
       * @then ユーザー "U001" に、タイトル、80パーセントの本文、タグ ingest-limit-80、遷移先 "/" の通知を1件送信する
       */
      @MockDbConnection
      @Test
      void 件数が799から800に増えた場合_80パーセントの通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30")));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 799L, 800L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getUserId()).isEqualTo("U001");
        assertThat(sent.get(0).getTitle()).isEqualTo(TITLE);
        assertThat(sent.get(0).getBody()).isEqualTo("今月の取込数が上限の80%に達しました（800件/1000件）。");
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-80");
        assertThat(sent.get(0).getUrl()).isEqualTo("/");
      }

      /**
       * 件数が899から900に増えて90パーセントを跨いだ場合に、90パーセントの通知を1件送信することを確かめる。 停止の前の警告を利用者に伝えるためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 899、加算の後が 900、管理者の利用者 "U001" が運用のロール 30
       * @when notifyIfCrossed を実行する
       * @then ユーザー "U001" に、90パーセントの本文と 900件と 1000件、タグ ingest-limit-90 の通知を1件送信する
       */
      @MockDbConnection
      @Test
      void 件数が899から900に増えた場合_90パーセントの通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30")));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 899L, 900L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getBody()).isEqualTo("今月の取込数が上限の90%に達しました（900件/1000件）。");
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-90");
      }

      /**
       * 件数が999から1000に増えて上限に達した場合に、停止の通知を1件送信することを確かめる。 取込が止まったことを利用者に伝えるためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 999、加算の後が 1000、管理者の利用者 "U001" が運用のロール 30
       * @when notifyIfCrossed を実行する
       * @then ユーザー "U001" に、停止の本文、タグ ingest-limit-100 の通知を1件送信する
       */
      @MockDbConnection
      @Test
      void 件数が999から1000に増えた場合_停止の通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30")));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(
                TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 999L, 1000L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getBody()).isEqualTo("今月の取込数が上限に達したため、取込を停止しました。");
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-100");
      }

      /**
       * 一度に750から950に増えて80と90を跨いだ場合に、最大の閾値の90パーセントの通知だけを送ることを確かめる。 同じ加算で複数の通知が届くと利用者が混乱するためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 750、加算の後が 950、管理者の利用者 "U001" が運用のロール 30
       * @when notifyIfCrossed を実行する
       * @then ユーザー "U001" に、タグ ingest-limit-90 の通知を1件だけ送信する
       */
      @MockDbConnection
      @Test
      void 件数が750から950に増えた場合_90パーセントの通知だけを送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30")));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 750L, 950L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-90");
      }

      /**
       * 一度に750から1000に増えて上限に達した場合に、停止の通知だけを送ることを確かめる。 80と90と100を同時に跨いでも、停止の通知の1件だけにするためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 750、加算の後が 1000、管理者の利用者 "U001" が運用のロール 30
       * @when notifyIfCrossed を実行する
       * @then ユーザー "U001" に、タグ ingest-limit-100 の通知を1件だけ送信する
       */
      @MockDbConnection
      @Test
      void 件数が750から1000に増えた場合_停止の通知だけを送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30")));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(
                TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 750L, 1000L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-100");
      }

      /**
       * 上限が7のときに件数が5から6に増えると、80パーセントの通知を送ることを確かめる。 80パーセントは 5.6 件にあたるため、整数の比較で跨いだと判定するためである。
       *
       * @given テナントIDが "T001"、上限が 7、加算の前が 5、加算の後が 6、管理者の利用者 "U001" が運用のロール 30
       * @when notifyIfCrossed を実行する
       * @then ユーザー "U001" に、80パーセントの本文と 6件と 7件、タグ ingest-limit-80 の通知を1件送信する
       */
      @MockDbConnection
      @Test
      void 上限が7で件数が5から6に増えた場合_80パーセントの通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30")));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, 7L), 5L, 6L);

        List<SesAiAssistantWebAppNotifierRequestEntity> sent = 送信された通知();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getBody()).isEqualTo("今月の取込数が上限の80%に達しました（6件/7件）。");
        assertThat(sent.get(0).getTag()).isEqualTo("ingest-limit-80");
      }

      /**
       * 運用とシステム管理者の全員に、ユーザーごとに1件ずつ送ることを確かめる。 管理者の全員が取込の上限を知れるようにするためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 799、加算の後が 800、利用者 "U001" が運用のロール 30、"U002"
       *     がシステム管理者のロール 99
       * @when notifyIfCrossed を実行する
       * @then ユーザー "U001" と "U002" へ、それぞれ1件ずつ通知を送信する
       */
      @MockDbConnection
      @Test
      void 権限を持つユーザーが2人の場合_ユーザーごとに通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30"), 利用者の行("U002", "99")));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 799L, 800L);

        assertThat(送信された通知())
            .extracting(SesAiAssistantWebAppNotifierRequestEntity::getUserId)
            .containsExactly("U001", "U002");
      }

      /**
       * 同じ閾値を跨ぐ加算が2回重なった場合に、同じ通知を2回送ることを確かめる。 通知済みのフラグを持たない割り切りであり、二重通知は仕様として許容するためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 799、加算の後が 800、利用者 "U001" が運用のロール 30
       * @when notifyIfCrossed を同じ件数の前後で2回実行する
       * @then ユーザー "U001" へ同じ通知を2回送信する
       */
      @MockDbConnection
      @Test
      void 同じ閾値を跨ぐ加算が2回重なった場合_同じ通知を送信する(final Connection connection) throws Exception {
        // 仕様: 並行して実行された2つの処理が同じ件数の前後を読むと、同じ閾値を跨いだと判定して二重に通知されうる。
        // 通知済みのフラグを DB に持つと、通知の失敗時に記録と送信が食い違うため、この二重通知は許容する。
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30")));
        MonthlyIngestLimitNotifier notifier = new MonthlyIngestLimitNotifier();
        MonthlyIngestLimitPolicy policy = new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT);

        notifier.notifyIfCrossed(TENANT_ID, policy, 799L, 800L);
        // 2回目の呼び出しも宛先を読むため、読み取りの結果を設定し直す（1回目の結果は読み切られている）
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30")));
        notifier.notifyIfCrossed(TENANT_ID, policy, 799L, 800L);

        assertThat(送信された通知())
            .extracting(SesAiAssistantWebAppNotifierRequestEntity::getTag)
            .containsExactly("ingest-limit-80", "ingest-limit-80");
      }
    }

    @Nested
    class 異常系 {

      /**
       * 1人への送信が失敗した場合に、警告のログを残して残りの利用者へ送ることを確かめる。 送信の失敗で他の管理者への通知を止めないためであり、失敗した通知は再送しない。
       *
       * @given 利用者 "U001" と "U002" が運用のロール 30、"U001" への送信が SdkClientException を投げ、"U002" への送信は成功する
       * @when notifyIfCrossed を実行する
       * @then 例外を投げず、警告のログを残し、"U001" と "U002" へ1回ずつ送信する
       */
      @MockDbConnection
      @Test
      void 利用者一人への送信が失敗した場合_警告を残し残りの利用者に通知を送信する(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30"), 利用者の行("U002", "30")));
        when(sqsClient.sendMessage(any(SendMessageRequest.class)))
            .thenThrow(SdkClientException.create("接続失敗"))
            .thenReturn(new SendMessageResult());
        ListAppender<ILoggingEvent> appender = ログを集める();

        try {
          assertThatCode(
                  () ->
                      new MonthlyIngestLimitNotifier()
                          .notifyIfCrossed(
                              TENANT_ID,
                              new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT),
                              799L,
                              800L))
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
       * 宛先の取得が失敗した場合に、例外を投げず警告のログを残して送信を呼ばないことを確かめる。 通知の失敗で、取込を止めないためである。
       *
       * @given 接続の取得が SQLException を投げる、上限が 1000、加算の前が 799、加算の後が 800
       * @when notifyIfCrossed を実行する
       * @then 例外を投げず、警告のログを残し、送信を呼ばない
       */
      @MockDbConnection
      @Test
      void 宛先の取得に失敗した場合_送信を呼ばない() throws Exception {
        DBConnection.setConnectionFactoryForTest(
            () -> {
              throw new SQLException("接続失敗");
            });
        ListAppender<ILoggingEvent> appender = ログを集める();

        try {
          assertThatCode(
                  () ->
                      new MonthlyIngestLimitNotifier()
                          .notifyIfCrossed(
                              TENANT_ID,
                              new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT),
                              799L,
                              800L))
              .doesNotThrowAnyException();
        } finally {
          ログの収集を止める(appender);
        }

        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
        assertThat(appender.list).anyMatch(event -> event.getLevel() == Level.WARN);
      }

      /**
       * 接続の取得で実行時例外が起きた場合に、例外を投げず警告のログを残して送信を呼ばないことを確かめる。
       * 接続情報の初期化の失敗は実行時例外として起こりうるため、取込を止めないように捕まえる。
       *
       * @given 接続の取得が IllegalStateException を投げる、上限が 1000、加算の前が 799、加算の後が 800
       * @when notifyIfCrossed を実行する
       * @then 例外を投げず、警告のログを残し、送信を呼ばない
       */
      @MockDbConnection
      @Test
      void 接続の取得で実行時例外が起きた場合_送信を呼ばない() throws Exception {
        DBConnection.setConnectionFactoryForTest(
            () -> {
              throw new IllegalStateException("接続情報の初期化に失敗");
            });
        ListAppender<ILoggingEvent> appender = ログを集める();

        try {
          assertThatCode(
                  () ->
                      new MonthlyIngestLimitNotifier()
                          .notifyIfCrossed(
                              TENANT_ID,
                              new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT),
                              799L,
                              800L))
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
       * 件数が800から801に増えた場合に、閾値を跨いでいないため宛先を読まず送信もしないことを確かめる。 通知は閾値を跨いだ1回だけにして、同じ通知を繰り返し送らないためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 800、加算の後が 801
       * @when notifyIfCrossed を実行する
       * @then 利用者を読まず、通知を送信しない
       */
      @MockDbConnection
      @Test
      void 件数が800から801に増えた場合_何もしない(final Connection connection) throws Exception {
        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 800L, 801L);

        verify(connection, never()).prepareStatement(anyString());
        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
      }

      /**
       * 件数が1000から1001に増えた場合に、閾値を跨いでいないため通知しないことを確かめる。 停止の後の加算で通知を繰り返さないためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 1000、加算の後が 1001
       * @when notifyIfCrossed を実行する
       * @then 利用者を読まず、通知を送信しない
       */
      @MockDbConnection
      @Test
      void 件数が1000から1001に増えた場合_何もしない(final Connection connection) throws Exception {
        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(
                TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 1000L, 1001L);

        verify(connection, never()).prepareStatement(anyString());
        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
      }

      /**
       * 上限が未設定の場合に、件数が閾値を跨いでも通知しないことを確かめる。 上限が NULL のテナントは無制限として、通知も停止もしないためである。
       *
       * @given テナントIDが "T001"、上限が null、加算の前が 99999、加算の後が 100000
       * @when notifyIfCrossed を実行する
       * @then 利用者を読まず、通知を送信しない
       */
      @MockDbConnection
      @Test
      void 上限が未設定の場合_何もしない(final Connection connection) throws Exception {
        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(
                TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, null), 99999L, 100000L);

        verify(connection, never()).prepareStatement(anyString());
        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
      }

      /**
       * 上限が 0 以下の場合に、件数が閾値を跨いでも通知しないことを確かめる。 DB の想定外の値で、通知を誤って送らないためである。
       *
       * @given テナントIDが "T001"、上限が 0 または -1、加算の前が 999、加算の後が 1000
       * @when notifyIfCrossed を実行する
       * @then 利用者を読まず、通知を送信しない
       */
      @MockDbConnection
      @ParameterizedTest
      @ValueSource(longs = {0L, -1L})
      void 上限が0以下の場合_何もしない(final long limit, final Connection connection) throws Exception {
        ListAppender<ILoggingEvent> appender = ログを集める();
        try {
          new MonthlyIngestLimitNotifier()
              .notifyIfCrossed(
                  TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, limit), 999L, 1000L);
        } finally {
          ログの収集を止める(appender);
        }

        verify(connection, never()).prepareStatement(anyString());
        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
      }

      /**
       * 加算の前の件数が取得できない場合に、通知しないことを確かめる。 どの閾値を跨いだか判定できないため、通知の誤りを防ぐためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が null、加算の後が 800
       * @when notifyIfCrossed を実行する
       * @then 利用者を読まず、通知を送信しない
       */
      @MockDbConnection
      @Test
      void 加算の前の件数がnullの場合_何もしない(final Connection connection) throws Exception {
        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), null, 800L);

        verify(connection, never()).prepareStatement(anyString());
        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
      }

      /**
       * 加算後の件数が取得できない場合に、通知しないことを確かめる。 加算後の値が分からないと閾値を跨いだか判定できないため、通知を送らない。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 799、加算の後が null
       * @when notifyIfCrossed を実行する
       * @then 利用者を読まず、通知を送信しない
       */
      @MockDbConnection
      @Test
      void 加算の後の件数がnullの場合_何もしない(final Connection connection) throws Exception {
        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 799L, null);

        verify(connection, never()).prepareStatement(anyString());
        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
      }

      /**
       * 宛先のユーザーが0人の場合に、送信せず例外を投げないことを確かめる。 テナントに管理者がいない状態でも、取込を止めないためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 799、加算の後が 800、利用者が 0 人
       * @when notifyIfCrossed を実行する
       * @then 例外を投げず、通知を送信しない
       */
      @MockDbConnection
      @Test
      void 宛先が0人の場合_何もしない(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧());

        assertThatCode(
                () ->
                    new MonthlyIngestLimitNotifier()
                        .notifyIfCrossed(
                            TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 799L, 800L))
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
       * @when notifyIfCrossed を実行する
       * @then ユーザー "U001" だけに通知を1件送信する
       */
      @MockDbConnection
      @Test
      void ロールが権限を持たないユーザーや未設定のユーザーがいる場合_権限を持つユーザーだけに通知を送信する(final Connection connection)
          throws Exception {
        利用者を返すように設定する(
            connection, 利用者の一覧(利用者の行("U001", "30"), 利用者の行("U002", "00"), 利用者の行("U003", null)));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 799L, 800L);

        assertThat(送信された通知())
            .extracting(SesAiAssistantWebAppNotifierRequestEntity::getUserId)
            .containsExactly("U001");
      }
    }

    @Nested
    class テナント隔離 {

      /**
       * 通知の宛先を、渡されたテナントのユーザーだけに絞り込むことを確かめる。 他テナントのユーザーに上限の通知を届けないためである。
       *
       * @given テナントIDが "T001"、上限が 1000、加算の前が 799、加算の後が 800、利用者 "U001" が運用のロール 30
       * @when notifyIfCrossed を実行する
       * @then 利用者の絞り込みの条件にテナントID "T001" を設定し、そのユーザーだけに通知を送信する
       */
      @MockDbConnection
      @Test
      void テナントAで閾値を跨いだ場合_テナントAの利用者だけに通知を送信する(final Connection connection) throws Exception {
        PreparedStatement statement = 利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U001", "30")));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed(TENANT_ID, new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT), 799L, 800L);

        verify(statement).setString(1, TENANT_ID);
        assertThat(送信された通知())
            .extracting(SesAiAssistantWebAppNotifierRequestEntity::getUserId)
            .containsExactly("U001");
      }

      /**
       * 別のテナントの件数が閾値に届いていない場合に、宛先を読まず送信もしないことを確かめる。 テナントごとに件数を判定し、片方の上限で他方を止めたり通知したりしないためである。
       *
       * @given テナントBの上限が 1000、加算の前が 499、加算の後が 500、利用者の読み取りの準備がある
       * @when テナントBの判定クラスで notifyIfCrossed を実行する
       * @then 利用者を読まず、通知を送信しない
       */
      @MockDbConnection
      @Test
      void テナントBが50パーセントの場合_何もしない(final Connection connection) throws Exception {
        利用者を返すように設定する(connection, 利用者の一覧(利用者の行("U002", "30")));

        new MonthlyIngestLimitNotifier()
            .notifyIfCrossed("T002", new MonthlyIngestLimitPolicy("T002", LIMIT), 499L, 500L);

        verify(connection, never()).prepareStatement(anyString());
        verify(sqsClient, never()).sendMessage(any(SendMessageRequest.class));
      }
    }
  }
}
