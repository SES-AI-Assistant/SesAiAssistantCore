package copel.sesproductpackage.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import copel.sesproductpackage.core.database.SES_AI_M_INGEST_ROUTE.ChannelType;
import copel.sesproductpackage.core.database.base.DynamoDbClientFactory;
import copel.sesproductpackage.core.util.Properties;
import copel.sesproductpackage.core.util.SsmParameterKey;
import copel.sesproductpackage.tools.testsupport.clock.FixedClock;
import copel.sesproductpackage.tools.testsupport.config.TestProperty;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.enhanced.dynamodb.model.GetItemEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

/** {@link SES_AI_TENANT_MONTHLY_INGEST_COUNT} の単体テスト。 */
@FixedClock("2026-01-15T12:00:00+09:00")
@TestProperty(
    key = "infrastructure/dynamodb/tenant-monthly-ingest-count-table/name",
    value = "ingest-count-table")
class SES_AI_TENANT_MONTHLY_INGEST_COUNTTest {

  /** テナントID。 */
  private static final String TENANT_ID = "T001";

  /** 年月。 */
  private static final String YEAR_MONTH = "202601";

  /** 拡張クライアントのモック。テーブルの作成名を確かめるために使う。 */
  private DynamoDbEnhancedClient enhancedClient;

  /** テーブルのモック。 */
  private DynamoDbTable<SES_AI_TENANT_MONTHLY_INGEST_COUNT> table;

  /** 拡張クライアントの静的メソッドのモック。テスト後に解除する。 */
  private MockedStatic<DynamoDbEnhancedClient> enhanced;

  /** 加算用の低レベル DynamoDbClient のモック。 */
  private DynamoDbClient dynamoDbClient;

  /** 件数の読み取り用の低レベル DynamoDbClient のモック。 */
  private DynamoDbClient countReadClient;

  /** DynamoDB の拡張クライアントと低レベルクライアントをモックに差し替える。 加算の戻り値は、テストごとに設定がない場合は件数 1 を返す。 */
  @BeforeEach
  void DynamoDBのクライアントをモックに差し替える() {
    enhanced = mockStatic(DynamoDbEnhancedClient.class);
    DynamoDbEnhancedClient.Builder builder =
        mock(DynamoDbEnhancedClient.Builder.class, RETURNS_SELF);
    enhancedClient = mock(DynamoDbEnhancedClient.class);
    enhanced.when(DynamoDbEnhancedClient::builder).thenReturn(builder);
    when(builder.build()).thenReturn(enhancedClient);
    table = mock(DynamoDbTable.class);
    doReturn(table).when(enhancedClient).table(anyString(), any(TableSchema.class));
    dynamoDbClient = mock(DynamoDbClient.class);
    when(dynamoDbClient.updateItem(any(UpdateItemRequest.class))).thenReturn(加算後の件数の応答("1"));
    countReadClient = mock(DynamoDbClient.class);
    SES_AI_TENANT_MONTHLY_INGEST_COUNT.setDynamoDbClient(dynamoDbClient);
    SES_AI_TENANT_MONTHLY_INGEST_COUNT.setCountReadDynamoDbClient(countReadClient);
  }

  /** 拡張クライアントの静的メソッドと低レベルクライアントの差し替えを解除する。 */
  @AfterEach
  void 差し替えを解除する() {
    enhanced.close();
    SES_AI_TENANT_MONTHLY_INGEST_COUNT.setDynamoDbClient(null);
    SES_AI_TENANT_MONTHLY_INGEST_COUNT.setCountReadDynamoDbClient(null);
  }

  /**
   * 項目が揃った集計情報を生成する。テナントID、年月、区分は EMAIL とする。
   *
   * @return 生成した集計情報
   */
  private static SES_AI_TENANT_MONTHLY_INGEST_COUNT count() {
    SES_AI_TENANT_MONTHLY_INGEST_COUNT count = new SES_AI_TENANT_MONTHLY_INGEST_COUNT();
    count.setTenantId(TENANT_ID);
    count.setYearMonth(YEAR_MONTH);
    count.setChannelType(ChannelType.EMAIL);
    return count;
  }

  /**
   * 加算後の件数を含む更新の応答を作る。
   *
   * @param count 加算後の件数を表す数値の文字列
   * @return 更新の応答
   */
  private static UpdateItemResponse 加算後の件数の応答(final String count) {
    return UpdateItemResponse.builder()
        .attributes(Map.of("count", AttributeValue.builder().n(count).build()))
        .build();
  }

  /**
   * 区分ごとの件数の項目を作る。パーティションキーはテナントIDと年月、ソートキーは区分の列挙子名とする。
   *
   * @param channel 区分の列挙子名
   * @param count 件数を表す数値の文字列
   * @return BatchGetItem の項目
   */
  private static Map<String, AttributeValue> 件数の項目(final String channel, final String count) {
    return Map.of(
        "partitionKey",
        AttributeValue.builder().s(TENANT_ID + "#" + YEAR_MONTH).build(),
        "sortKey",
        AttributeValue.builder().s(channel).build(),
        "count",
        AttributeValue.builder().n(count).build());
  }

  /**
   * 件数の読み取りの応答を作る。読み取った項目は、テーブル名の下に入れる。
   *
   * @param items 読み取った項目
   * @return BatchGetItem の応答
   */
  private static BatchGetItemResponse 件数の読み取りの応答(final List<Map<String, AttributeValue>> items) {
    return BatchGetItemResponse.builder()
        .responses(Map.of(SES_AI_TENANT_MONTHLY_INGEST_COUNT.resolveTableName(), items))
        .build();
  }

  /**
   * 加算の更新要求を捕まえ、その要求を返す。
   *
   * @return 送信された更新要求
   */
  private UpdateItemRequest capturedUpdate() {
    ArgumentCaptor<UpdateItemRequest> captor = ArgumentCaptor.forClass(UpdateItemRequest.class);
    verify(dynamoDbClient).updateItem(captor.capture());
    return captor.getValue();
  }

  @Nested
  class コンストラクタ {

    @Nested
    class 正常系 {

      /**
       * テーブル名の設定がある場合に、その名前でテーブルを作成することを確かめる。 集計の保存先を設定値で切り替える。
       *
       * @given 設定値のテーブル名が "ingest-count-table"
       * @when SES_AI_TENANT_MONTHLY_INGEST_COUNT を生成する
       * @then テーブル名 "ingest-count-table" で作成したテーブルを返す
       */
      @TestProperty(
          key = "infrastructure/dynamodb/tenant-monthly-ingest-count-table/name",
          value = "ingest-count-table")
      @Test
      void テーブル名の設定がある場合_設定値のテーブルを返す() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = new SES_AI_TENANT_MONTHLY_INGEST_COUNT();

        verify(enhancedClient).table(eq("ingest-count-table"), any(TableSchema.class));
        assertThat(count.getTable()).isSameAs(table);
      }
    }

    @Nested
    class 境界値 {

      /**
       * テーブル名の設定が空白の場合に、既定のテーブル名でテーブルを作成することを確かめる。 空白の名前では DynamoDB に接続できない。
       *
       * @given 設定値のテーブル名が空白
       * @when SES_AI_TENANT_MONTHLY_INGEST_COUNT を生成する
       * @then 既定のテーブル名で作成したテーブルを返す
       */
      @TestProperty(
          key = "infrastructure/dynamodb/tenant-monthly-ingest-count-table/name",
          value = " ")
      @Test
      void テーブル名の設定が空白の場合_既定のテーブルを返す() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = new SES_AI_TENANT_MONTHLY_INGEST_COUNT();

        verify(enhancedClient)
            .table(eq("SES_AI_TENANT_MONTHLY_INGEST_COUNT"), any(TableSchema.class));
        assertThat(count.getTable()).isSameAs(table);
      }

      /**
       * テーブル名の設定が無い場合に、既定のテーブル名でテーブルを作成することを確かめる。 設定の無い環境でも集計を保存できるようにする。
       *
       * @given 設定値のテーブル名が無い
       * @when SES_AI_TENANT_MONTHLY_INGEST_COUNT を生成する
       * @then 既定のテーブル名で作成したテーブルを返す
       */
      @Test
      void テーブル名の設定が無い場合_既定のテーブルを返す() {
        Properties.removeForTest(SsmParameterKey.TENANT_MONTHLY_INGEST_COUNT_TABLE_NAME.getKey());
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = new SES_AI_TENANT_MONTHLY_INGEST_COUNT();

        verify(enhancedClient)
            .table(eq("SES_AI_TENANT_MONTHLY_INGEST_COUNT"), any(TableSchema.class));
        assertThat(count.getTable()).isSameAs(table);
      }
    }
  }

  @Nested
  class setDynamoDbClient {

    @Nested
    class 正常系 {

      /**
       * 低レベルクライアントを設定すると、加算の更新要求をそのクライアントへ送信することを確かめる。 テストと差し替えのために、送信先を外から指定できるようにする。
       *
       * @given 低レベルクライアントのモックを設定済み、加算量が 1
       * @when increment を テナントID "T001"、区分 EMAIL で実行する
       * @then そのクライアントへ更新要求を送信する
       */
      @Test
      void クライアントを設定した場合_そのクライアントへ更新要求を送信する() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.EMAIL);

        verify(dynamoDbClient).updateItem(any(UpdateItemRequest.class));
      }
    }
  }

  @Nested
  class getCountReadDynamoDbClient {

    @Nested
    class 正常系 {

      /**
       * 件数の読み取り用のクライアントが未設定の場合に、時間制限付きのクライアントを生成して返すことを確かめる。
       * 件数の読み取りを加算用のクライアントと分け、時間制限を読み取りだけに付けるためである。
       *
       * @given 件数の読み取り用のクライアントが未設定、生成されるクライアントがモック
       * @when getCountReadDynamoDbClient を実行する
       * @then 件数の読み取り用に生成したクライアントを返す
       */
      @Test
      void 未設定の場合_件数の読み取り用に生成したクライアントを返す() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT.setCountReadDynamoDbClient(null);
        try (MockedStatic<DynamoDbClientFactory> factory =
            mockStatic(DynamoDbClientFactory.class)) {
          factory.when(DynamoDbClientFactory::createForCountRead).thenReturn(countReadClient);

          DynamoDbClient client = SES_AI_TENANT_MONTHLY_INGEST_COUNT.getCountReadDynamoDbClient();

          assertThat(client).isSameAs(countReadClient);
          factory.verify(DynamoDbClientFactory::createForCountRead);
        }
      }
    }
  }

  @Nested
  class getPartitionKey {

    @Nested
    class 正常系 {

      /**
       * テナントIDと年月を # で連結したパーティションキーを返すことを確かめる。 テナントごと・月ごとに集計を分ける。
       *
       * @given テナントIDが "T001"、年月が "202601"
       * @when getPartitionKey を実行する
       * @then "T001#202601" を返す
       */
      @Test
      void テナントIDと年月が揃っている場合_パーティションキーを返す() {
        assertThat(count().getPartitionKey()).isEqualTo("T001#202601");
      }
    }
  }

  @Nested
  class getSortKey {

    @Nested
    class 正常系 {

      /**
       * 区分ごとにソートキーの文字列を返すことを確かめる。 既存データの EMAIL と LINE を読み直せるように、WEB を加えても文字列の形式を変えないためである。
       *
       * @given 区分が ValueSource の各値、EMAIL と LINE と WEB
       * @when getSortKey を実行する
       * @then 区分の名称と同じ文字列を返す
       */
      @ParameterizedTest
      @ValueSource(strings = {"EMAIL", "LINE", "WEB"})
      void 区分がある場合_区分の名称と同じ文字列を返す(final String channelName) {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = count();
        count.setChannelType(ChannelType.valueOf(channelName));

        assertThat(count.getSortKey()).isEqualTo(channelName);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 区分が null の場合に、ソートキーを null とすることを確かめる。 区分の無い集計は保存先を決められない。
       *
       * @given 区分が null
       * @when getSortKey を実行する
       * @then nullを返す
       */
      @Test
      void 区分がnullの場合_nullを返す() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = count();
        count.setChannelType(null);

        assertThat(count.getSortKey()).isNull();
      }
    }
  }

  @Nested
  class save {

    @Nested
    class 正常系 {

      /**
       * 必須の項目が揃っている場合に、現在時刻を更新日時として登録することを確かめる。 集計の最終更新を追えるようにする。
       *
       * @given テナントIDが "T001"、年月が "202601"、区分が EMAIL、現在時刻が 2026-01-15 12:00 の日本時間
       * @when save を実行する
       * @then 更新日時に "2026-01-15T03:00:00Z" を設定し、1件を登録する
       */
      @Test
      void 必須の項目が揃っている場合_更新日時を現在時刻にして1件を登録する() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = count();

        count.save();

        assertThat(count.getTimestamp()).isEqualTo("2026-01-15T03:00:00Z");
        verify(table).putItem(count);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 必須の項目のいずれかが未設定や空の場合に、登録しないことを確かめる。 キーの欠けた集計を保存すると、別の集計と区別できない。
       *
       * @given テナントID、年月、区分のいずれかが未設定または空
       * @when save を実行する
       * @then DynamoDB への登録を呼ばない
       */
      @ParameterizedTest
      @CsvSource({
        ", 202601, EMAIL",
        "'', 202601, EMAIL",
        "T001, , EMAIL",
        "T001, '', EMAIL",
        "T001, 202601, "
      })
      void 必須の項目のいずれかが未設定の場合_DynamoDBへの登録を呼ばない(
          final String tenantId, final String yearMonth, final ChannelType channel) {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = count();
        count.setTenantId(tenantId);
        count.setYearMonth(yearMonth);
        count.setChannelType(channel);

        count.save();

        verify(table, never()).putItem(any(SES_AI_TENANT_MONTHLY_INGEST_COUNT.class));
      }
    }
  }

  @Nested
  class delete {

    @Nested
    class 正常系 {

      /**
       * パーティションキーとソートキーを指定して、集計のレコードを削除することを確かめる。 キーが一致しないと、別の集計を消してしまう。
       *
       * @given テナントIDが "T001"、年月が "202601"、区分が EMAIL
       * @when delete を実行する
       * @then パーティションキーに "T001#202601"、ソートキーに "EMAIL" を指定してレコードを削除する
       */
      @Test
      void キーが揃っている場合_キーを指定してレコードを削除する() {
        ArgumentCaptor<Key> captor = ArgumentCaptor.forClass(Key.class);

        count().delete();

        verify(table).deleteItem(captor.capture());
        assertThat(captor.getValue().partitionKeyValue().s()).isEqualTo("T001#202601");
        assertThat(captor.getValue().sortKeyValue().orElseThrow().s()).isEqualTo("EMAIL");
      }
    }

    @Nested
    class 境界値 {

      /**
       * 必須の項目のいずれかが未設定や空の場合に、削除しないことを確かめる。 キーの欠けた削除は別の集計を消すおそれがある。
       *
       * @given テナントID、年月、区分のいずれかが未設定または空
       * @when delete を実行する
       * @then DynamoDB の削除を呼ばない
       */
      @ParameterizedTest
      @CsvSource({
        ", 202601, EMAIL",
        "'', 202601, EMAIL",
        "T001, , EMAIL",
        "T001, '', EMAIL",
        "T001, 202601, "
      })
      void 必須の項目のいずれかが未設定の場合_DynamoDBの削除を呼ばない(
          final String tenantId, final String yearMonth, final ChannelType channel) {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = count();
        count.setTenantId(tenantId);
        count.setYearMonth(yearMonth);
        count.setChannelType(channel);

        count.delete();

        verify(table, never()).deleteItem(any(Key.class));
      }
    }
  }

  @Nested
  class fetch {

    @Nested
    class 正常系 {

      /**
       * 最新のレコードがある場合に、取得した件数と更新日時で自身を更新することを確かめる。 画面に表示する件数を保存済みの値に合わせる。
       *
       * @given 最新のレコードの件数が 7、更新日時が "2026-01-16T00:00:00Z"
       * @when fetch を実行する
       * @then 件数を 7 に、更新日時を "2026-01-16T00:00:00Z" に更新する
       */
      @Test
      void 最新のレコードがある場合_件数と更新日時を更新する() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT latest = count();
        latest.setCount(7L);
        latest.setTimestamp("2026-01-16T00:00:00Z");
        doReturn(latest).when(table).getItem(any(Consumer.class));
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = count();
        count.setCount(0L);

        count.fetch();

        assertThat(count.getCount()).isEqualTo(7L);
        assertThat(count.getTimestamp()).isEqualTo("2026-01-16T00:00:00Z");
      }

      /**
       * 取得要求のキーをテナントと年月と区分から組み立て、整合性のある読み込みを指定することを確かめる。 最新の値を取り違えないためである。
       *
       * @given テナントID "T001"、年月 "202601"、区分 EMAIL のレコード
       * @when fetch を実行する
       * @then 取得要求のキーに "T001#202601" と "EMAIL" を設定し、整合性のある読み込みにする
       */
      @Test
      void 取得要求の場合_テナントと年月と区分のキーで取得要求を送信する() {
        GetItemEnhancedRequest[] requested = new GetItemEnhancedRequest[1];
        doAnswer(
                invocation -> {
                  Consumer<GetItemEnhancedRequest.Builder> consumer = invocation.getArgument(0);
                  GetItemEnhancedRequest.Builder builder = GetItemEnhancedRequest.builder();
                  consumer.accept(builder);
                  requested[0] = builder.build();
                  return null;
                })
            .when(table)
            .getItem(any(Consumer.class));

        count().fetch();

        assertThat(requested[0].key().partitionKeyValue().s()).isEqualTo("T001#202601");
        assertThat(requested[0].key().sortKeyValue().orElseThrow().s()).isEqualTo("EMAIL");
        assertThat(requested[0].consistentRead()).isTrue();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 最新のレコードが無い場合に項目を変えないことを確かめる。 対象の集計が無いときに、入力中の件数を消さない。
       *
       * @given 最新のレコードが null、件数が 3
       * @when fetch を実行する
       * @then 件数を 3 のまま何もしない
       */
      @Test
      void 最新のレコードが無い場合_何もしない() {
        doReturn(null).when(table).getItem(any(Consumer.class));
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = count();
        count.setCount(3L);

        count.fetch();

        assertThat(count.getCount()).isEqualTo(3L);
      }

      /**
       * 必須の項目のいずれかが未設定や空の場合に、取得しないことを確かめる。 キーの欠けた取得は別の集計を返すおそれがある。
       *
       * @given テナントID、年月、区分のいずれかが未設定または空
       * @when fetch を実行する
       * @then DynamoDB からの取得を呼ばない
       */
      @ParameterizedTest
      @CsvSource({
        ", 202601, EMAIL",
        "'', 202601, EMAIL",
        "T001, , EMAIL",
        "T001, '', EMAIL",
        "T001, 202601, "
      })
      void 必須の項目のいずれかが未設定の場合_DynamoDBからの取得を呼ばない(
          final String tenantId, final String yearMonth, final ChannelType channel) {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT count = count();
        count.setTenantId(tenantId);
        count.setYearMonth(yearMonth);
        count.setChannelType(channel);

        count.fetch();

        verify(table, never()).getItem(any(Consumer.class));
      }
    }
  }

  @Nested
  class increment_String_ChannelType {

    @Nested
    class 正常系 {

      /**
       * 現在年月のカウントを1件分加算する更新要求を送信することを確かめる。 受信1件ごとに件数を増やす。
       *
       * @given テナントIDが "T001"、区分が EMAIL、現在時刻が 2026-01-15 12:00 の日本時間
       * @when increment を テナントID と 区分 で実行する
       * @then 年月 "202601" の EMAIL のカウントに 1 を加算する更新要求を送信する
       */
      @Test
      void テナントIDと区分を指定した場合_1件分の加算要求を送信する() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.EMAIL);

        UpdateItemRequest request = capturedUpdate();
        assertThat(request.key().get("partitionKey").s()).isEqualTo("T001#202601");
        assertThat(request.key().get("sortKey").s()).isEqualTo("EMAIL");
        assertThat(request.expressionAttributeValues().get(":inc").n()).isEqualTo("1");
      }

      /**
       * 区分の列挙子名をソートキーにして加算することを確かめる。 WEB を含む3区分の件数を、既存の EMAIL と LINE と同じ形式で保存するためである。
       *
       * @given テナントIDが "T001"、区分の列挙子名が ValueSource の各値
       * @when increment を テナントID と 区分 で実行する
       * @then ソートキーに区分の列挙子名を設定した更新要求を送信する
       */
      @ParameterizedTest
      @ValueSource(strings = {"EMAIL", "LINE", "WEB"})
      void 区分の列挙子名を指定した場合_列挙子名をソートキーにした要求を送信する(final String channelName) {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.valueOf(channelName));

        assertThat(capturedUpdate().key().get("sortKey").s()).isEqualTo(channelName);
      }

      /**
       * 加算後の件数を、更新結果から Long で返すことを確かめる。 呼び出し側は、この件数の前後で閾値を跨いだかを判定する。
       *
       * @given 更新結果の件数が 5
       * @when increment を テナントID "T001"、区分 EMAIL で実行する
       * @then 加算後の件数 5 を返す
       */
      @Test
      void 更新結果に件数がある場合_加算後の件数を返す() {
        when(dynamoDbClient.updateItem(any(UpdateItemRequest.class))).thenReturn(加算後の件数の応答("5"));

        assertThat(SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.EMAIL))
            .isEqualTo(5L);
      }

      /**
       * クライアントが未設定の場合に、生成したクライアントへ加算要求を送信することを確かめる。 設定の無い環境でも加算を行えるようにする。
       *
       * @given クライアントが未設定、生成されるクライアントがモック
       * @when increment をテナントID "T001"、区分 EMAIL で実行する
       * @then クライアントを生成し、更新要求を1件送信する
       */
      @Test
      void クライアントが未設定の場合_生成したクライアントへ加算要求を送信する() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT.setDynamoDbClient(null);
        try (MockedStatic<DynamoDbClientFactory> factory =
            mockStatic(DynamoDbClientFactory.class)) {
          factory.when(DynamoDbClientFactory::create).thenReturn(dynamoDbClient);

          SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.EMAIL);

          factory.verify(DynamoDbClientFactory::create);
        }
        verify(dynamoDbClient).updateItem(any(UpdateItemRequest.class));
      }
    }
  }

  @Nested
  class increment_String_ChannelType_long {

    @Nested
    class 正常系 {

      /**
       * 現在年月のカウントを指定量だけ加算する更新要求を送信することを確かめる。 一括で受信した件数を一度に加算する。
       *
       * @given テナントIDが "T001"、区分が EMAIL、加算量が 5
       * @when increment を テナントID、区分、加算量で実行する
       * @then 加算量 5 を指定した更新要求を送信する
       */
      @Test
      void テナントIDと区分と加算量を指定した場合_加算量を指定した要求を送信する() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.EMAIL, 5L);

        assertThat(capturedUpdate().expressionAttributeValues().get(":inc").n()).isEqualTo("5");
      }
    }

    @Nested
    class 異常系 {

      /**
       * 低レベルクライアントの更新が失敗した場合に、その例外を呼び出し元へ伝えることを確かめる。 受信件数の加算に失敗したことを見逃さない。
       *
       * @given 更新要求の送信が IllegalStateException を投げる
       * @when increment を テナントID "T001"、区分 EMAIL、加算量 1 で実行する
       * @then IllegalStateExceptionを投げる
       */
      @Test
      void 更新が失敗した場合_IllegalStateExceptionを投げる() {
        doThrow(new IllegalStateException("接続失敗"))
            .when(dynamoDbClient)
            .updateItem(any(UpdateItemRequest.class));

        assertThatThrownBy(
                () ->
                    SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.EMAIL, 1L))
            .isInstanceOf(IllegalStateException.class);
      }

      /**
       * 更新結果に件数が含まれない場合に null を返すことを確かめる。 加算後の件数が分からないときは通知の判定に使えないため、null で返す。
       *
       * @given 更新結果に件数の項目が無い
       * @when increment を テナントID "T001"、区分 EMAIL、加算量 1 で実行する
       * @then nullを返す
       */
      @Test
      void 更新結果に件数が無い場合_nullを返す() {
        when(dynamoDbClient.updateItem(any(UpdateItemRequest.class)))
            .thenReturn(UpdateItemResponse.builder().build());

        assertThat(SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.EMAIL, 1L))
            .isNull();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 月末の23時59分に加算すると、その月のキーに計上することを確かめる。 月末と月初で件数を別の月に分けるための境界である。
       *
       * @given テナントIDが "T001"、区分が EMAIL、現在時刻が 2026-01-31 23:59 の日本時間
       * @when increment を テナントID、区分、加算量 1 で実行する
       * @then 年月 "202601" のキーに加算する更新要求を送信する
       */
      @FixedClock("2026-01-31T23:59:00+09:00")
      @Test
      void 月末23時59分の場合_1月のキーに加算する要求を送信する() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.EMAIL, 1L);

        assertThat(capturedUpdate().key().get("partitionKey").s()).isEqualTo("T001#202601");
      }

      /**
       * 月初の0時0分に加算すると、新しい月のキーに計上することを確かめる。 月末の件数を翌月へ持ち越さないための境界である。
       *
       * @given テナントIDが "T001"、区分が EMAIL、現在時刻が 2026-02-01 00:00 の日本時間
       * @when increment を テナントID、区分、加算量 1 で実行する
       * @then 年月 "202602" のキーに加算する更新要求を送信する
       */
      @FixedClock("2026-02-01T00:00:00+09:00")
      @Test
      void 月初0時0分の場合_2月のキーに加算する要求を送信する() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, ChannelType.EMAIL, 1L);

        assertThat(capturedUpdate().key().get("partitionKey").s()).isEqualTo("T001#202602");
      }
    }
  }

  @Nested
  class increment_String_String_ChannelType_long {

    @Nested
    class 正常系 {

      /**
       * 指定の年月と加算量で、カウントの更新要求を送信することを確かめる。 月をまたぐ集計を指定の年月へ入れる。
       *
       * @given テナントIDが "T001"、年月が "202512"、区分が LINE、加算量が 3
       * @when increment を年月、区分、加算量を指定して実行する
       * @then 年月 "202512" の LINE のカウントに 3 を加算する更新要求を送信する
       */
      @Test
      void 年月と区分と加算量を指定した場合_指定した年月の加算要求を送信する() {
        SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(TENANT_ID, "202512", ChannelType.LINE, 3L);

        UpdateItemRequest request = capturedUpdate();
        assertThat(request.key().get("partitionKey").s()).isEqualTo("T001#202512");
        assertThat(request.key().get("sortKey").s()).isEqualTo("LINE");
        assertThat(request.expressionAttributeValues().get(":inc").n()).isEqualTo("3");
      }

      /**
       * 加算した年月の件数を、更新結果から Long で返すことを確かめる。 通知の判定に、加算後の件数をそのまま使えるようにする。
       *
       * @given 更新結果の件数が 12、年月が "202512"、区分が LINE、加算量が 3
       * @when increment を年月、区分、加算量を指定して実行する
       * @then 加算後の件数 12 を返す
       */
      @Test
      void 更新結果に件数がある場合_加算後の件数を返す() {
        when(dynamoDbClient.updateItem(any(UpdateItemRequest.class))).thenReturn(加算後の件数の応答("12"));

        assertThat(
                SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(
                    TENANT_ID, "202512", ChannelType.LINE, 3L))
            .isEqualTo(12L);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 引数のいずれかが無効な場合に、加算せず null を返すことを確かめる。 無効な引数で更新すると、別の集計の件数を書き換えるおそれがある。
       *
       * @given テナントID、年月、区分、加算量のいずれかが無効未設定、空白、加算量が 0 以下
       * @when increment を無効な引数で実行する
       * @then 更新要求を送信せず、nullを返す
       */
      @ParameterizedTest
      @CsvSource({
        ", 202601, EMAIL, 1",
        "'  ', 202601, EMAIL, 1",
        "T001, , EMAIL, 1",
        "T001, '  ', EMAIL, 1",
        "T001, 202601, , 1",
        "T001, 202601, EMAIL, 0",
        "T001, 202601, EMAIL, -1"
      })
      void 引数のいずれかが無効な場合_更新を呼ばずにnullを返す(
          final String tenantId,
          final String yearMonth,
          final ChannelType channel,
          final long amount) {
        assertThat(
                SES_AI_TENANT_MONTHLY_INGEST_COUNT.increment(tenantId, yearMonth, channel, amount))
            .isNull();

        verify(dynamoDbClient, never()).updateItem(any(UpdateItemRequest.class));
      }
    }
  }

  @Nested
  class sumOfMonth {

    @Nested
    class 正常系 {

      /**
       * 3区分の件数を合計し、3区分のキーを1回の読み取りで取得することを確かめる。 月次の上限は EMAIL と LINE と WEB の合計で判定するためである。
       *
       * @given 年月 "202601" の EMAIL が 300、LINE が 200、WEB が 100
       * @when sumOfMonth を テナントID "T001"、年月 "202601" で実行する
       * @then 3キーを1回の BatchGetItem で読み、合計 600 を返す
       */
      @Test
      void 全区分の件数がある場合_合計を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(
                件数の読み取りの応答(
                    List.of(件数の項目("EMAIL", "300"), 件数の項目("LINE", "200"), 件数の項目("WEB", "100"))));

        assertThat(SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfMonth(TENANT_ID, YEAR_MONTH))
            .isEqualTo(600L);

        ArgumentCaptor<BatchGetItemRequest> captor =
            ArgumentCaptor.forClass(BatchGetItemRequest.class);
        verify(countReadClient).batchGetItem(captor.capture());
        KeysAndAttributes keys =
            captor
                .getValue()
                .requestItems()
                .get(SES_AI_TENANT_MONTHLY_INGEST_COUNT.resolveTableName());
        assertThat(keys.keys())
            .extracting(key -> key.get("sortKey").s())
            .containsExactlyInAnyOrder("EMAIL", "LINE", "WEB");
        assertThat(keys.keys())
            .extracting(key -> key.get("partitionKey").s())
            .containsOnly("T001#202601");
      }

      /**
       * 一部の区分だけ件数の項目があるとき、無い区分を0件として合計することを確かめる。 その月にまだ受信の無い区分があるのは普通のことである。
       *
       * @given 年月 "202601" の EMAIL だけが 300
       * @when sumOfMonth を テナントID "T001"、年月 "202601" で実行する
       * @then 合計 300 を返す
       */
      @Test
      void 一部の区分だけ件数がある場合_無い区分を0件として合計を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(件数の読み取りの応答(List.of(件数の項目("EMAIL", "300"))));

        assertThat(SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfMonth(TENANT_ID, YEAR_MONTH))
            .isEqualTo(300L);
      }

      /**
       * 読み取りのテナントIDを指定して、そのテナントのキーだけで読み取ることを確かめる。 他テナントの件数を合計に混ぜないことを守る。
       *
       * @given テナントIDが "T001"、年月が "202601"
       * @when sumOfMonth を テナントID "T001"、年月 "202601" で実行する
       * @then 読み取るキーのパーティションキーを全て "T001#202601" にする
       */
      @Test
      void テナントIDが指定された場合_そのテナントのキーだけの読み取りを送信する() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(件数の読み取りの応答(List.of()));

        SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfMonth(TENANT_ID, YEAR_MONTH);

        ArgumentCaptor<BatchGetItemRequest> captor =
            ArgumentCaptor.forClass(BatchGetItemRequest.class);
        verify(countReadClient).batchGetItem(captor.capture());
        assertThat(
                captor
                    .getValue()
                    .requestItems()
                    .get(SES_AI_TENANT_MONTHLY_INGEST_COUNT.resolveTableName())
                    .keys())
            .extracting(key -> key.get("partitionKey").s())
            .containsOnly("T001#202601");
      }
    }

    @Nested
    class 異常系 {

      /**
       * 未処理のキーがある場合に、件数を確定できないとして例外を投げることを確かめる。 一部の区分を数えずに少ない件数で判定すると、上限を超えても取込を止められないためである。
       *
       * @given 読み取りの応答に未処理のキーが1件ある
       * @when sumOfMonth を テナントID "T001"、年月 "202601" で実行する
       * @then IllegalStateExceptionを投げる
       */
      @Test
      void 未処理のキーがある場合_IllegalStateExceptionを投げる() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(
                BatchGetItemResponse.builder()
                    .unprocessedKeys(
                        Map.of(
                            SES_AI_TENANT_MONTHLY_INGEST_COUNT.resolveTableName(),
                            KeysAndAttributes.builder()
                                .keys(
                                    List.of(
                                        Map.of(
                                            "partitionKey",
                                            AttributeValue.builder()
                                                .s(TENANT_ID + "#" + YEAR_MONTH)
                                                .build(),
                                            "sortKey",
                                            AttributeValue.builder().s("WEB").build())))
                                .build()))
                    .build());

        assertThatThrownBy(
                () -> SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfMonth(TENANT_ID, YEAR_MONTH))
            .isInstanceOf(IllegalStateException.class);
      }

      /**
       * 読み取りが失敗した場合に、その例外をそのまま呼び出し元へ伝えることを確かめる。 失敗を握りつぶすと、件数が0と誤認されて上限を超えて取り込んでしまう。
       *
       * @given 件数の読み取り用のクライアントの BatchGetItem が SdkClientException を投げる
       * @when sumOfMonth を テナントID "T001"、年月 "202601" で実行する
       * @then SdkClientExceptionを投げる
       */
      @Test
      void 読み取りが失敗した場合_SdkClientExceptionを投げる() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenThrow(SdkClientException.create("接続失敗"));

        assertThatThrownBy(
                () -> SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfMonth(TENANT_ID, YEAR_MONTH))
            .isInstanceOf(SdkClientException.class);
      }

      /**
       * テナントIDまたは年月が無効な場合に、読み取りをせず例外を投げることを確かめる。 キーの欠けた読み取りは別の集計を返すおそれがある。
       *
       * @given テナントIDまたは年月が null または空白
       * @when sumOfMonth を無効な引数で実行する
       * @then IllegalArgumentExceptionを投げ、読み取りを送信しない
       */
      @ParameterizedTest
      @CsvSource({", 202601", "'', 202601", "'  ', 202601", "T001, ", "T001, ''", "T001, '  '"})
      void テナントIDまたは年月が無効な場合_IllegalArgumentExceptionを投げる(
          final String tenantId, final String yearMonth) {
        assertThatThrownBy(() -> SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfMonth(tenantId, yearMonth))
            .isInstanceOf(IllegalArgumentException.class);

        verify(countReadClient, never()).batchGetItem(any(BatchGetItemRequest.class));
      }
    }

    @Nested
    class 境界値 {

      /**
       * 件数の項目が1件も無い場合に、合計を0として返すことを確かめる。 新しい月は受信が無いため、件数の項目が無いのが普通である。
       *
       * @given 3区分とも件数の項目が無い
       * @when sumOfMonth を テナントID "T001"、年月 "202601" で実行する
       * @then 合計 0 を返す
       */
      @Test
      void 件数の項目が無い場合_0を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(件数の読み取りの応答(List.of()));

        assertThat(SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfMonth(TENANT_ID, YEAR_MONTH)).isZero();
      }

      /**
       * 件数の属性が無い項目がある場合に、その項目を0件として合計することを確かめる。 件数の属性を欠いた項目で読み取りを失敗させないためである。
       *
       * @given EMAIL の項目が件数 300、LINE の項目は件数の属性が無い
       * @when sumOfMonth を テナントID "T001"、年月 "202601" で実行する
       * @then 合計 300 を返す
       */
      @Test
      void 件数の属性が無い項目がある場合_その項目を0件として合計を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(
                件数の読み取りの応答(
                    List.of(
                        件数の項目("EMAIL", "300"),
                        Map.of(
                            "partitionKey",
                            AttributeValue.builder().s(TENANT_ID + "#" + YEAR_MONTH).build(),
                            "sortKey",
                            AttributeValue.builder().s("LINE").build()))));

        assertThat(SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfMonth(TENANT_ID, YEAR_MONTH))
            .isEqualTo(300L);
      }
    }
  }

  @Nested
  class sumOfCurrentMonthOrNull {

    @Nested
    class 正常系 {

      /**
       * 現在の月の区分の件数を合計して返すことを確かめる。 取込の上限の判定は、当月の EMAIL と LINE と WEB の合計で行うためである。
       *
       * @given 現在時刻が 2026-01-15 12:00 の日本時間、年月 "202601" の EMAIL が 300、LINE が 200、WEB が 100
       * @when sumOfCurrentMonthOrNull を テナントID "T001" で実行する
       * @then 合計 600 を返す
       */
      @Test
      void 当月の件数がある場合_合計を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(
                件数の読み取りの応答(
                    List.of(件数の項目("EMAIL", "300"), 件数の項目("LINE", "200"), 件数の項目("WEB", "100"))));

        assertThat(SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfCurrentMonthOrNull(TENANT_ID))
            .isEqualTo(600L);
      }

      /**
       * 翌月になると当月のキーを読み、件数が0として返ることを確かめる。 停止は翌月の件数で自動的に解除されるためである。
       *
       * @given 現在時刻が 2026-02-01 00:00 の日本時間、年月 "202602" の件数の項目が無い
       * @when sumOfCurrentMonthOrNull を テナントID "T001" で実行する
       * @then 0 を返し、読み取るキーのパーティションキーを "T001#202602" にする
       */
      @FixedClock("2026-02-01T00:00:00+09:00")
      @Test
      void 翌月の場合_0を返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenReturn(件数の読み取りの応答(List.of()));

        assertThat(SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfCurrentMonthOrNull(TENANT_ID)).isZero();

        ArgumentCaptor<BatchGetItemRequest> captor =
            ArgumentCaptor.forClass(BatchGetItemRequest.class);
        verify(countReadClient).batchGetItem(captor.capture());
        assertThat(
                captor
                    .getValue()
                    .requestItems()
                    .get(SES_AI_TENANT_MONTHLY_INGEST_COUNT.resolveTableName())
                    .keys())
            .extracting(key -> key.get("partitionKey").s())
            .containsOnly("T001#202602");
      }
    }

    @Nested
    class 異常系 {

      /**
       * 件数の読み取りが DynamoDB の例外で失敗した場合に、件数を不明として null を返すことを確かめる。 件数が読めない間も取込を通すため、取込を止めない fail-open
       * の動きにする。
       *
       * @given 件数の読み取りが SdkClientException を投げる
       * @when sumOfCurrentMonthOrNull を テナントID "T001" で実行する
       * @then null を返し、WARN のログを1件以上残す
       */
      @Test
      void 読み取りが失敗する場合_nullを返す() {
        when(countReadClient.batchGetItem(any(BatchGetItemRequest.class)))
            .thenThrow(SdkClientException.create("接続失敗"));
        ListAppender<ILoggingEvent> appender = ログを集める();

        Long sum;
        try {
          sum = SES_AI_TENANT_MONTHLY_INGEST_COUNT.sumOfCurrentMonthOrNull(TENANT_ID);
        } finally {
          ログの収集を止める(appender);
        }

        assertThat(sum).isNull();
        assertThat(appender.list).anyMatch(event -> event.getLevel() == Level.WARN);
      }
    }
  }

  /**
   * 集計のクラスのログを集めるアペンダーを付ける。 テストの後に外す必要があるため、呼び出し側で detach する。
   *
   * @return 付けたアペンダー
   */
  private static ListAppender<ILoggingEvent> ログを集める() {
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    ((Logger) LoggerFactory.getLogger(SES_AI_TENANT_MONTHLY_INGEST_COUNT.class))
        .addAppender(appender);
    return appender;
  }

  /**
   * 集計のクラスのログを集めるアペンダーを外す。
   *
   * @param appender 外すアペンダー
   */
  private static void ログの収集を止める(final ListAppender<ILoggingEvent> appender) {
    ((Logger) LoggerFactory.getLogger(SES_AI_TENANT_MONTHLY_INGEST_COUNT.class))
        .detachAppender(appender);
  }
}
