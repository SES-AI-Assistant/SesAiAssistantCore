package copel.sesproductpackage.core.ingestlimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import copel.sesproductpackage.core.database.SES_AI_TENANT_MONTHLY_INGEST_COUNT;
import copel.sesproductpackage.core.unit.IngestLimitLevel;
import copel.sesproductpackage.tools.testsupport.clock.FixedClock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemResponse;

/** {@link MonthlyIngestLimitPolicy} の単体テスト。 */
class MonthlyIngestLimitPolicyTest {

  /** テナントID。 */
  private static final String TENANT_ID = "T001";

  /** 上限が 1000 のテナントで使う上限。 */
  private static final long LIMIT = 1000L;

  /** 件数を読む DynamoDbClient のモック。 DynamoDB への接続を置き換える。 */
  private DynamoDbClient countReadClient;

  /** 件数の読み取り用の DynamoDbClient をモックに差し替える。 */
  @BeforeEach
  void 件数の読み取り用のクライアントをモックに差し替える() {
    countReadClient = mock(DynamoDbClient.class);
    SES_AI_TENANT_MONTHLY_INGEST_COUNT.setCountReadDynamoDbClient(countReadClient);
  }

  /** 件数の読み取り用の DynamoDbClient の差し替えを解除する。 */
  @AfterEach
  void 件数の読み取り用のクライアントの差し替えを解除する() {
    SES_AI_TENANT_MONTHLY_INGEST_COUNT.setCountReadDynamoDbClient(null);
  }

  /**
   * 当月の EMAIL の件数を1件だけ持つ読み取りの応答を作る。
   *
   * @param yearMonth 年月
   * @param count EMAIL の件数
   * @return BatchGetItem の応答
   */
  private static BatchGetItemResponse 件数の応答(final String yearMonth, final long count) {
    Map<String, AttributeValue> item =
        Map.of(
            "partitionKey",
            AttributeValue.builder().s(TENANT_ID + "#" + yearMonth).build(),
            "sortKey",
            AttributeValue.builder().s("EMAIL").build(),
            "count",
            AttributeValue.builder().n(String.valueOf(count)).build());
    return BatchGetItemResponse.builder()
        .responses(Map.of(SES_AI_TENANT_MONTHLY_INGEST_COUNT.resolveTableName(), List.of(item)))
        .build();
  }

  /**
   * 判定クラスのログを集めるアペンダーを付ける。 テストの後に外す必要があるため、呼び出し側で detach する。
   *
   * @return 付けたアペンダー
   */
  private static ListAppender<ILoggingEvent> ログを集める() {
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    ((Logger) LoggerFactory.getLogger(MonthlyIngestLimitPolicy.class)).addAppender(appender);
    return appender;
  }

  /**
   * 判定クラスのログを集めるアペンダーを外す。
   *
   * @param appender 外すアペンダー
   */
  private static void ログの収集を止める(final ListAppender<ILoggingEvent> appender) {
    ((Logger) LoggerFactory.getLogger(MonthlyIngestLimitPolicy.class)).detachAppender(appender);
  }

  @Nested
  class コンストラクタ {

    @Nested
    class 境界値 {

      /**
       * 上限が 0 以下の場合に、無制限として扱うことと WARN のログを残すことを確かめる。 DB の値が想定外のときに、取込を誤って止めず運用で気付けるようにするためである。
       *
       * @given テナントIDが "T001"、上限が 0 または -1
       * @when MonthlyIngestLimitPolicy を生成する
       * @then WARN のログを残し、無制限を返す
       */
      @ParameterizedTest
      @ValueSource(longs = {0L, -1L})
      void 上限が0以下の場合_WARNのログを残し無制限を返す(final long limit) {
        ListAppender<ILoggingEvent> appender = ログを集める();
        MonthlyIngestLimitPolicy policy;
        try {
          policy = new MonthlyIngestLimitPolicy(TENANT_ID, limit);
        } finally {
          ログの収集を止める(appender);
        }

        assertThat(policy.isUnlimited()).isTrue();
        assertThat(appender.list)
            .anyMatch(
                event ->
                    event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains(TENANT_ID));
      }
    }
  }

  @Nested
  class isUnlimited {

    @Nested
    class 正常系 {

      /**
       * 上限が正の値の場合に、無制限ではないと判定することを確かめる。 上限が有効なテナントだけ件数を読んで停止と通知を判定する。
       *
       * @given テナントIDが "T001"、上限が 1000
       * @when isUnlimited を実行する
       * @then falseを返す
       */
      @Test
      void 上限が1000の場合_falseを返す() {
        assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT).isUnlimited()).isFalse();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 上限が未設定の場合に、無制限と判定することを確かめる。 上限が NULL のテナントは停止も通知もしない仕様のためである。
       *
       * @given テナントIDが "T001"、上限が null
       * @when isUnlimited を実行する
       * @then trueを返す
       */
      @Test
      void 上限が未設定の場合_trueを返す() {
        assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, null).isUnlimited()).isTrue();
      }

      /**
       * 上限が 0 以下の場合に、無制限と判定することを確かめる。 DB に 0 以下が入っていても、取込を誤って止めないためである。
       *
       * @given テナントIDが "T001"、上限が 0 または -1
       * @when isUnlimited を実行する
       * @then trueを返す
       */
      @ParameterizedTest
      @ValueSource(longs = {0L, -1L})
      void 上限が0以下の場合_trueを返す(final long limit) {
        ListAppender<ILoggingEvent> appender = ログを集める();
        try {
          assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, limit).isUnlimited()).isTrue();
        } finally {
          ログの収集を止める(appender);
        }
      }
    }
  }

  @Nested
  class getMonthlyIngestLimit {

    @Nested
    class 正常系 {

      /**
       * 生成時に渡した上限を返すことを確かめる。 通知の本文に、判定に使った上限を埋めるためである。
       *
       * @given テナントIDが "T001"、上限が 1000
       * @when getMonthlyIngestLimit を実行する
       * @then 1000を返す
       */
      @Test
      void 上限が1000の場合_1000を返す() {
        assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT).getMonthlyIngestLimit())
            .isEqualTo(LIMIT);
      }
    }
  }

  @Nested
  class judge {

    @Nested
    class 正常系 {

      /**
       * 上限と件数の組み合わせごとに、取込状況の区分を返すことを確かめる。 80 90 100 パーセントの閾値と、上限を超えた場合の停止を区分で示すためである。
       *
       * @given 上限と件数が CsvSource の各行の値
       * @when judge を件数で実行する
       * @then 件数に対応する取込状況の区分を返す
       */
      @ParameterizedTest
      @CsvSource({
        "1000, 799, NONE",
        "1000, 800, WARN80",
        "1000, 900, WARN90",
        "1000, 1000, STOPPED",
        "1000, 1001, STOPPED",
        "7, 5, NONE",
        "7, 6, WARN80",
        "2000, 1000, NONE",
        "1000, 0, NONE"
      })
      void 上限と件数の組み合わせの場合_取込状況の区分を返す(
          final long limit, final long count, final IngestLimitLevel expected) {
        assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, limit).judge(count)).isEqualTo(expected);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 上限が未設定の場合に、件数が多くても停止や警告にならないことを確かめる。 上限が NULL のテナントは件数に関係なく取込を止めないためである。
       *
       * @given テナントIDが "T001"、上限が null、件数が 100000
       * @when judge を件数で実行する
       * @then NONEを返す
       */
      @Test
      void 上限が未設定の場合_件数が100000でもNONEを返す() {
        assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, null).judge(100000L))
            .isEqualTo(IngestLimitLevel.NONE);
      }

      /**
       * 上限が 0 以下の場合に、件数が多くても停止や警告にならないことを確かめる。 DB の想定外の値で、受信したテナントを誤って止めないためである。
       *
       * @given テナントIDが "T001"、上限が 0 または -1、件数が 100000
       * @when judge を件数で実行する
       * @then NONEを返す
       */
      @ParameterizedTest
      @ValueSource(longs = {0L, -1L})
      void 上限が0以下の場合_件数が100000でもNONEを返す(final long limit) {
        ListAppender<ILoggingEvent> appender = ログを集める();
        try {
          assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, limit).judge(100000L))
              .isEqualTo(IngestLimitLevel.NONE);
        } finally {
          ログの収集を止める(appender);
        }
      }
    }
  }

  @Nested
  class crossedLevel {

    @Nested
    class 正常系 {

      /**
       * 加算の前後で跨いだ閾値の区分を返すことを確かめる。 通知は閾値を跨いだときだけ送るため、跨いだ区分を判定の結果にする。
       *
       * @given 上限と加算の前の件数と加算の後の件数が CsvSource の各行の値
       * @when crossedLevel を加算の前後の件数で実行する
       * @then 跨いだ最大の閾値の区分を返し、跨いでいなければ NONE を返す
       */
      @ParameterizedTest
      @CsvSource({
        "1000, 799, 800, WARN80",
        "1000, 800, 801, NONE",
        "1000, 899, 900, WARN90",
        "1000, 999, 1000, STOPPED",
        "1000, 750, 950, WARN90",
        "1000, 750, 1000, STOPPED",
        "1000, 500, 1000, STOPPED",
        "7, 5, 6, WARN80",
        "1000, 1000, 1001, NONE"
      })
      void 上限と加算の前後の件数の組み合わせの場合_跨いだ閾値の区分を返す(
          final long limit, final long before, final long after, final IngestLimitLevel expected) {
        assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, limit).crossedLevel(before, after))
            .isEqualTo(expected);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 上限が未設定の場合に、件数が閾値を跨いでも通知の区分を返さないことを確かめる。 上限が NULL のテナントは通知しない仕様のためである。
       *
       * @given テナントIDが "T001"、上限が null、加算の前が 999、加算の後が 1000
       * @when crossedLevel を加算の前後の件数で実行する
       * @then NONEを返す
       */
      @Test
      void 上限が未設定の場合_跨いでもNONEを返す() {
        assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, null).crossedLevel(999L, 1000L))
            .isEqualTo(IngestLimitLevel.NONE);
      }

      /**
       * 上限が 0 の場合に、件数が閾値を跨いでも通知の区分を返さないことを確かめる。 DB の想定外の値で、通知を誤って送らないためである。
       *
       * @given テナントIDが "T001"、上限が 0、加算の前が 999、加算の後が 1000
       * @when crossedLevel を加算の前後の件数で実行する
       * @then NONEを返す
       */
      @Test
      void 上限が0の場合_跨いでもNONEを返す() {
        ListAppender<ILoggingEvent> appender = ログを集める();
        try {
          assertThat(new MonthlyIngestLimitPolicy(TENANT_ID, 0L).crossedLevel(999L, 1000L))
              .isEqualTo(IngestLimitLevel.NONE);
        } finally {
          ログの収集を止める(appender);
        }
      }
    }
  }

  @Nested
  class evaluate {

    @Nested
    class 正常系 {

      /**
       * 当月の件数を読み、件数と上限と区分を持つ取込状況を返すことを確かめる。 画面の表示と停止の判定に、読んだ件数をそのまま使うためである。
       *
       * @given テナントIDが "T001"、上限が 1000、現在時刻が 2026-01-15 12:00 の日本時間、当月の EMAIL の件数が 600
       * @when evaluate を実行する
       * @then 区分 NONE、件数 600、上限 1000 の取込状況を返す
       */
      @FixedClock("2026-01-15T12:00:00+09:00")
      @Test
      void 当月の件数が600の場合_件数と上限を持つ取込状況を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(件数の応答("202601", 600L));

        IngestLimitStatus status = new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT).evaluate();

        assertThat(status.getLevel()).isEqualTo(IngestLimitLevel.NONE);
        assertThat(status.getCount()).isEqualTo(600L);
        assertThat(status.getMonthlyIngestLimit()).isEqualTo(LIMIT);
        assertThat(status.isStopped()).isFalse();
      }

      /**
       * 当月の件数が上限に達した場合に、停止の取込状況を返すことを確かめる。 停止中のテナントは取込を止めるため、停止の区分を返す必要がある。
       *
       * @given テナントIDが "T001"、上限が 1000、現在時刻が 2026-01-15 12:00 の日本時間、当月の件数が 1000
       * @when evaluate を実行する
       * @then 区分 STOPPED、件数 1000、上限 1000 の取込状況を返す
       */
      @FixedClock("2026-01-15T12:00:00+09:00")
      @Test
      void 当月の件数が1000の場合_停止の取込状況を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(件数の応答("202601", 1000L));

        IngestLimitStatus status = new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT).evaluate();

        assertThat(status.getLevel()).isEqualTo(IngestLimitLevel.STOPPED);
        assertThat(status.getCount()).isEqualTo(1000L);
        assertThat(status.isStopped()).isTrue();
      }

      /**
       * 翌月になり当月の件数が0になった場合に、件数0の取込状況を返して取込を再開できることを確かめる。 停止中のテナントは翌月1日0時に自動で再開するためである。
       *
       * @given テナントIDが "T001"、上限が 1000、現在時刻が 2026-02-01 00:00 の日本時間、2026年2月の件数の項目が無い
       * @when evaluate を実行する
       * @then 区分 NONE、件数 0 の取込状況を返し、2月のキーで件数を読む
       */
      @FixedClock("2026-02-01T00:00:00+09:00")
      @Test
      void 翌月になり件数が0の場合_区分NONEで件数0の取込状況を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(
                BatchGetItemResponse.builder()
                    .responses(
                        Map.of(SES_AI_TENANT_MONTHLY_INGEST_COUNT.resolveTableName(), List.of()))
                    .build());

        IngestLimitStatus status = new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT).evaluate();

        assertThat(status.getLevel()).isEqualTo(IngestLimitLevel.NONE);
        assertThat(status.getCount()).isZero();
        ArgumentCaptor<BatchGetItemRequest> captor =
            ArgumentCaptor.forClass(BatchGetItemRequest.class);
        verify(countReadClient).batchGetItem(captor.capture());
        assertThat(captor.getValue().requestItems())
            .extractingByKey(SES_AI_TENANT_MONTHLY_INGEST_COUNT.resolveTableName())
            .satisfies(keys -> assertThat(keys.keys()).hasSize(3));
      }

      /**
       * 上限を引き上げた当月で、件数が新しい上限より少なければ取込を再開できることを確かめる。 上限を増やしたときに、当月中でも停止を解除するためである。
       *
       * @given テナントIDが "T001"、上限が 2000、現在時刻が 2026-01-15 12:00 の日本時間、当月の件数が 1000
       * @when evaluate を実行する
       * @then 区分 NONE、件数 1000 の取込状況を返す
       */
      @FixedClock("2026-01-15T12:00:00+09:00")
      @Test
      void 上限を2000に引き上げた当月の件数が1000の場合_区分NONEの取込状況を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(件数の応答("202601", 1000L));

        IngestLimitStatus status = new MonthlyIngestLimitPolicy(TENANT_ID, 2000L).evaluate();

        assertThat(status.getLevel()).isEqualTo(IngestLimitLevel.NONE);
        assertThat(status.getCount()).isEqualTo(1000L);
        assertThat(status.getMonthlyIngestLimit()).isEqualTo(2000L);
      }
    }

    @Nested
    class 異常系 {

      /**
       * 件数の読み取りが失敗した場合に、WARN のログを残して取込を通すことを確かめる。 件数が分からないときに取込を止めると、DB の一時的な障害で全テナントが止まるためである。
       *
       * @given テナントIDが "T001"、上限が 1000、件数の読み取りが SdkClientException を投げる
       * @when evaluate を実行する
       * @then WARN のログを残し、区分 NONE、件数 null、上限 1000 の取込状況を返す
       */
      @FixedClock("2026-01-15T12:00:00+09:00")
      @Test
      void 件数の読み取りが失敗した場合_WARNのログを残し件数がnullの取込状況を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenThrow(SdkClientException.create("接続失敗"));
        ListAppender<ILoggingEvent> appender = ログを集める();

        IngestLimitStatus status;
        try {
          status = new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT).evaluate();
        } finally {
          ログの収集を止める(appender);
        }

        assertThat(status.getLevel()).isEqualTo(IngestLimitLevel.NONE);
        assertThat(status.getCount()).isNull();
        assertThat(status.getMonthlyIngestLimit()).isEqualTo(LIMIT);
        assertThat(appender.list)
            .anyMatch(
                event ->
                    event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains(TENANT_ID));
      }
    }

    @Nested
    class 境界値 {

      /**
       * 上限が未設定の場合に、件数を読まずに件数が null の取込状況を返すことを確かめる。 上限が無制限のテナントに DynamoDB の読み取りを増やさないためである。
       *
       * @given テナントIDが "T001"、上限が null
       * @when evaluate を実行する
       * @then 区分 NONE、件数 null、上限 null の取込状況を返し、件数の読み取りを呼ばない
       */
      @Test
      void 上限が未設定の場合_件数を読まずに件数がnullの取込状況を返す() {
        IngestLimitStatus status = new MonthlyIngestLimitPolicy(TENANT_ID, null).evaluate();

        assertThat(status.getLevel()).isEqualTo(IngestLimitLevel.NONE);
        assertThat(status.getCount()).isNull();
        assertThat(status.getMonthlyIngestLimit()).isNull();
        verify(countReadClient, never()).batchGetItem(any(BatchGetItemRequest.class));
      }

      /**
       * 上限が 0 以下の場合に、件数を読まずに件数が null の取込状況を返すことを確かめる。 DB の想定外の値でも、無制限として件数の読み取りを増やさないためである。
       *
       * @given テナントIDが "T001"、上限が 0 または -1
       * @when evaluate を実行する
       * @then 区分 NONE、件数 null の取込状況を返し、件数の読み取りを呼ばない
       */
      @ParameterizedTest
      @ValueSource(longs = {0L, -1L})
      void 上限が0以下の場合_件数を読まずに件数がnullの取込状況を返す(final long limit) {
        ListAppender<ILoggingEvent> appender = ログを集める();
        IngestLimitStatus status;
        try {
          status = new MonthlyIngestLimitPolicy(TENANT_ID, limit).evaluate();
        } finally {
          ログの収集を止める(appender);
        }

        assertThat(status.getLevel()).isEqualTo(IngestLimitLevel.NONE);
        assertThat(status.getCount()).isNull();
        verify(countReadClient, never()).batchGetItem(any(BatchGetItemRequest.class));
      }
    }

    @Nested
    class テナント隔離 {

      /**
       * 判定に使うテナントIDで件数を読むことを確かめる。 他テナントの件数で停止を判定すると、別のテナントを止めてしまうためである。
       *
       * @given テナントIDが "T001"、上限が 1000、現在時刻が 2026-01-15 12:00 の日本時間
       * @when evaluate を実行する
       * @then 読み取るキーのパーティションキーを "T001#202601" にする
       */
      @FixedClock("2026-01-15T12:00:00+09:00")
      @Test
      void テナントIDがT001の場合_T001と当月のキーの読み取りを送信する() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(件数の応答("202601", 0L));

        new MonthlyIngestLimitPolicy(TENANT_ID, LIMIT).evaluate();

        ArgumentCaptor<BatchGetItemRequest> captor =
            ArgumentCaptor.forClass(BatchGetItemRequest.class);
        verify(countReadClient).batchGetItem(captor.capture());
        assertThat(captor.getValue().requestItems())
            .extractingByKey(SES_AI_TENANT_MONTHLY_INGEST_COUNT.resolveTableName())
            .satisfies(
                keys ->
                    assertThat(keys.keys())
                        .extracting(key -> key.get("partitionKey").s())
                        .containsOnly("T001#202601"));
      }
    }
  }
}
