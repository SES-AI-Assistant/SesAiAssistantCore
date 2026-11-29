package copel.sesproductpackage.core.database;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import copel.sesproductpackage.core.database.SES_AI_M_INGEST_ROUTE.ChannelType;
import copel.sesproductpackage.core.database.base.DynamoDb;
import copel.sesproductpackage.core.database.base.DynamoDbClientFactory;
import copel.sesproductpackage.core.unit.OriginalDateTime;
import copel.sesproductpackage.core.util.ApplicationClock;
import copel.sesproductpackage.core.util.Properties;
import copel.sesproductpackage.core.util.SsmParameterKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbAttribute;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSortKey;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

/**
 * テナント別月次受信集計情報テーブル（SES_AI_TENANT_MONTHLY_INGEST_COUNT）のエンティティクラス.
 *
 * <p>テナントごと・年月別・区分（EMAIL / LINE / WEB）別のメッセージ受信件数を集計・管理します。 月次の取込上限の判定（{@link #sumOfMonth(String,
 * String)}）と通知に使います。
 *
 * <p>区分には {@link ChannelType} を使います。WEB は月次の集計専用で、取込ルートには登録できません（{@link ChannelType#isRoutable()}）。
 *
 * @author Copel Co., Ltd.
 */
@Slf4j
@Data
@DynamoDbBean
@EqualsAndHashCode(callSuper = false)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public class SES_AI_TENANT_MONTHLY_INGEST_COUNT
    extends DynamoDb<SES_AI_TENANT_MONTHLY_INGEST_COUNT> {

  /** デフォルトテーブル名. */
  public static final String DEFAULT_TABLE_NAME = "SES_AI_TENANT_MONTHLY_INGEST_COUNT";

  /** 件数の属性名。 予約語のため、式では名前の置換（#cnt）を使う。 */
  private static final String COUNT_ATTRIBUTE = "count";

  /** 【PK】 テナントID. */
  private String tenantId;

  /** 【PK】 年月（YYYYMM形式）. */
  private String yearMonth;

  /** 【SK】 区分（EMAIL / LINE / WEB）. 区分の保存文字列をソートキーに使う。既存データの EMAIL と LINE は同じ文字列のまま。 */
  private ChannelType channelType;

  /** 受信カウント. */
  private Long count = 0L;

  // ※ 最終更新日時（timestamp）は親クラス DynamoDB の仕様（ISO-8601形式文字列）に準拠して継承・管理

  /** 低レベル DynamoDbClient の静的キャッシュ. */
  private static DynamoDbClient dynamoDbClient;

  /** 件数の読み取り用の低レベル DynamoDbClient の静的キャッシュ（時間制限あり）. */
  private static DynamoDbClient countReadDynamoDbClient;

  /** コンストラクタ. */
  public SES_AI_TENANT_MONTHLY_INGEST_COUNT() {
    super(resolveTableName(), SES_AI_TENANT_MONTHLY_INGEST_COUNT.class);
  }

  /**
   * SSM パラメータまたはフォールバックからテーブル名を解決します.
   *
   * @return テーブル名
   */
  public static String resolveTableName() {
    String tableName =
        Properties.get(SsmParameterKey.TENANT_MONTHLY_INGEST_COUNT_TABLE_NAME.getKey());
    // Properties.get は未設定のとき空文字を返すが、null でも既定名に倒すため requireNonNullElse で正規化する
    if (Objects.requireNonNullElse(tableName, "").isBlank()) {
      return DEFAULT_TABLE_NAME;
    }
    return tableName;
  }

  /**
   * DynamoDbClient を取得します（遅延初期化・静的キャッシュ）.
   *
   * @return DynamoDbClient
   */
  public static synchronized DynamoDbClient getDynamoDbClient() {
    if (dynamoDbClient == null) {
      dynamoDbClient = DynamoDbClientFactory.create();
    }
    return dynamoDbClient;
  }

  /**
   * DynamoDbClient を設定します（テスト・DI用）.
   *
   * @param client DynamoDbClient
   */
  public static synchronized void setDynamoDbClient(DynamoDbClient client) {
    dynamoDbClient = client;
  }

  /**
   * 件数の読み取り用の DynamoDbClient を取得します（遅延初期化・静的キャッシュ）.
   *
   * <p>時間制限を付けたクライアントを使う。加算用の {@link #getDynamoDbClient()} とは別に持つ。取込の入口で件数を読むときに、DynamoDB
   * の遅延で取込を長く待たせないためである。
   *
   * @return 件数の読み取り用の DynamoDbClient
   */
  public static synchronized DynamoDbClient getCountReadDynamoDbClient() {
    if (countReadDynamoDbClient == null) {
      countReadDynamoDbClient = DynamoDbClientFactory.createForCountRead();
    }
    return countReadDynamoDbClient;
  }

  /**
   * 件数の読み取り用の DynamoDbClient を設定します（テスト・DI用）.
   *
   * @param client DynamoDbClient
   */
  public static synchronized void setCountReadDynamoDbClient(DynamoDbClient client) {
    countReadDynamoDbClient = client;
  }

  /**
   * パーティションキー（テナントIDと年月を # で連結した値）を返します.
   *
   * @return パーティションキー
   */
  @DynamoDbPartitionKey
  @DynamoDbAttribute("partitionKey")
  public String getPartitionKey() {
    return this.tenantId + "#" + this.yearMonth;
  }

  /**
   * ソートキー（区分の保存文字列）を返します.
   *
   * @return ソートキー。区分が未設定の場合は null
   */
  @DynamoDbSortKey
  @DynamoDbAttribute("sortKey")
  public String getSortKey() {
    return this.channelType != null ? this.channelType.getValue() : null;
  }

  /** このインスタンスの内容を DynamoDB に保存します。必須の項目が揃っていない場合は何もしません。 */
  @Override
  public void save() {
    if (this.tenantId == null
        || this.tenantId.isEmpty()
        || this.yearMonth == null
        || this.yearMonth.isEmpty()
        || this.channelType == null) {
      return;
    }
    // 親クラス DynamoDB の仕様に準拠し、最終更新日時（ISO-8601形式）を記録
    this.timestamp = Instant.now(ApplicationClock.INSTANCE.clock()).toString();
    this.table.putItem(this);
  }

  /** このインスタンスのキーに対応するレコードを DynamoDB から削除します。必須の項目が揃っていない場合は何もしません。 */
  @Override
  public void delete() {
    if (this.tenantId == null
        || this.tenantId.isEmpty()
        || this.yearMonth == null
        || this.yearMonth.isEmpty()
        || this.channelType == null) {
      return;
    }
    this.table.deleteItem(
        Key.builder().partitionValue(this.getPartitionKey()).sortValue(this.getSortKey()).build());
  }

  /** このインスタンスのキーに対応する最新のレコードを DynamoDB から取得し、フィールドを上書きします。必須の項目が揃っていない場合は何もしません。 */
  @Override
  public void fetch() {
    if (this.tenantId == null
        || this.tenantId.isEmpty()
        || this.yearMonth == null
        || this.yearMonth.isEmpty()
        || this.channelType == null) {
      return;
    }
    SES_AI_TENANT_MONTHLY_INGEST_COUNT latest =
        this.table.getItem(
            r ->
                r.key(
                        Key.builder()
                            .partitionValue(this.getPartitionKey())
                            .sortValue(this.getSortKey())
                            .build())
                    .consistentRead(true));
    if (latest != null) {
      this.tenantId = latest.getTenantId();
      this.yearMonth = latest.getYearMonth();
      this.channelType = latest.getChannelType();
      this.count = latest.getCount();
      // 親クラス DynamoDB の仕様に準拠した最終更新日時を取得
      this.timestamp = latest.getTimestamp();
    }
  }

  /**
   * 現在年月（JST基準）のメッセージ受信カウントをアトミックに 1 加算します.
   *
   * @param tenantId テナントID
   * @param channel 月次集計の区分
   * @return 加算後の件数。加算できなかった（引数が無効）場合は null
   */
  public static Long increment(String tenantId, ChannelType channel) {
    return increment(tenantId, channel, 1L);
  }

  /**
   * 現在年月（JST基準）のメッセージ受信カウントを指定量アトミックに加算します.
   *
   * @param tenantId テナントID
   * @param channel 月次集計の区分
   * @param amount 加算量
   * @return 加算後の件数。加算できなかった（引数が無効）場合は null
   */
  public static Long increment(String tenantId, ChannelType channel, long amount) {
    OriginalDateTime nowDt = new OriginalDateTime();
    return increment(tenantId, nowDt.getYYYYMM(), channel, amount);
  }

  /**
   * 指定年月のメッセージ受信カウントをアトミックに加算し、加算後の件数を返します.
   *
   * <p>加算後の件数は DynamoDB の更新結果（UPDATED_NEW）から取り出す。呼び出し側は、この件数の前後で閾値を跨いだかを判定して通知する。 無効な引数の場合は加算せず
   * null を返す。加算に失敗した場合は例外をそのまま投げる（呼び出し側で WARN ログを出して取込を続ける）。
   *
   * @param tenantId テナントID
   * @param yearMonth 年月（YYYYMM）
   * @param channel 月次集計の区分
   * @param amount 加算量
   * @return 加算後の件数。加算できなかった（引数が無効、または更新結果に件数が無い）場合は null
   */
  public static Long increment(
      String tenantId, String yearMonth, ChannelType channel, long amount) {
    // 引数バリデーション
    // 0以下の不正な加算値をガードし、意図しない減算や無駄な更新をスキップ
    if (tenantId == null
        || tenantId.isBlank()
        || yearMonth == null
        || yearMonth.isBlank()
        || channel == null
        || amount <= 0) {
      log.warn(
          "increment skipped due to invalid arguments: tenantId={}, yearMonth={}, channel={}, "
              + "amount={}",
          tenantId,
          yearMonth,
          channel,
          amount);
      return null;
    }

    Map<String, AttributeValue> key = new HashMap<>();
    key.put("partitionKey", AttributeValue.builder().s(tenantId + "#" + yearMonth).build());
    key.put("sortKey", AttributeValue.builder().s(channel.getValue()).build());

    Map<String, String> expressionAttributeNames = new HashMap<>();
    // 親クラス仕様に準拠した最終更新日時属性
    expressionAttributeNames.put("#upd", "timestamp");
    expressionAttributeNames.put("#tid", "tenantId");
    expressionAttributeNames.put("#ym", "yearMonth");
    expressionAttributeNames.put("#ct", "channelType");
    expressionAttributeNames.put("#cnt", COUNT_ATTRIBUTE);

    Map<String, AttributeValue> expressionAttributeValues = new HashMap<>();
    expressionAttributeValues.put(
        ":now",
        AttributeValue.builder()
            .s(Instant.now(ApplicationClock.INSTANCE.clock()).toString())
            .build());
    expressionAttributeValues.put(":tid", AttributeValue.builder().s(tenantId).build());
    expressionAttributeValues.put(":ym", AttributeValue.builder().s(yearMonth).build());
    expressionAttributeValues.put(":ct", AttributeValue.builder().s(channel.getValue()).build());
    expressionAttributeValues.put(
        ":inc", AttributeValue.builder().n(String.valueOf(amount)).build());

    // 受信件数を高速かつアトミックに加算するため、DynamoDbClientのUpdateItemを使用
    // 加算後の件数を返すため、更新後の値（UPDATED_NEW）を受け取る
    UpdateItemRequest updateItemRequest =
        UpdateItemRequest.builder()
            .tableName(resolveTableName())
            .key(key)
            .updateExpression(
                "SET #upd = :now, #tid = if_not_exists(#tid, :tid), #ym = if_not_exists(#ym, :ym), "
                    + "#ct = if_not_exists(#ct, :ct) ADD #cnt :inc")
            .expressionAttributeNames(expressionAttributeNames)
            .expressionAttributeValues(expressionAttributeValues)
            .returnValues(ReturnValue.UPDATED_NEW)
            .build();

    try {
      UpdateItemResponse response = getDynamoDbClient().updateItem(updateItemRequest);
      AttributeValue updatedCount = response.attributes().get(COUNT_ATTRIBUTE);
      return updatedCount == null ? null : Long.parseLong(updatedCount.n());
    } catch (Exception e) {
      log.error(
          "Failed to increment monthly ingest count: tenantId={}, yearMonth={}, channel={}, "
              + "amount={}",
          tenantId,
          yearMonth,
          channel,
          amount,
          e);
      throw e;
    }
  }

  /**
   * 現在の月（JST）のテナントの件数を、区分の合計で返します.
   *
   * <p>取込の入口と Web API の判定に使う。件数を読めなかった場合（DynamoDB の障害、未処理のキーがある場合、引数が無効な場合）は、取込を止めないように WARN ログを出して
   * null を返す（fail-open）。呼び出し側は null のとき、停止も通知もしない。
   *
   * @param tenantId テナントID
   * @return EMAIL・LINE・WEB の当月の件数の合計。読めなかった場合は null
   */
  public static Long sumOfCurrentMonthOrNull(final String tenantId) {
    String yearMonth = new OriginalDateTime().getYYYYMM();
    try {
      return sumOfMonth(tenantId, yearMonth);
    } catch (RuntimeException e) {
      log.warn(
          "月次取込数の読み取りに失敗したため、件数を不明として取込を通します（fail-open）: tenantId={}, yearMonth={}",
          tenantId,
          yearMonth,
          e);
      return null;
    }
  }

  /**
   * 指定年月のテナントの件数を、区分の合計で返します.
   *
   * <p>EMAIL・LINE・WEB の 3 キーを、1 回の BatchGetItem で結果整合性の読み取りにより取得して合計する。 件数の項目が無い区分は 0 件として数える。
   * 取得しきれなかったキー（未処理のキー）がある場合は、少なく数えないように例外を投げる。
   *
   * @param tenantId テナントID
   * @param yearMonth 年月（YYYYMM）
   * @return EMAIL・LINE・WEB の件数の合計
   * @throws IllegalArgumentException テナントIDまたは年月が未設定の場合
   * @throws IllegalStateException 未処理のキーがある場合
   */
  public static long sumOfMonth(final String tenantId, final String yearMonth) {
    if (tenantId == null || tenantId.isBlank() || yearMonth == null || yearMonth.isBlank()) {
      throw new IllegalArgumentException(
          "テナントIDと年月を指定してください: tenantId=" + tenantId + ", yearMonth=" + yearMonth);
    }
    String tableName = resolveTableName();
    List<Map<String, AttributeValue>> keys = new ArrayList<>();
    for (ChannelType channel : ChannelType.values()) {
      keys.add(
          Map.of(
              "partitionKey",
              AttributeValue.builder().s(tenantId + "#" + yearMonth).build(),
              "sortKey",
              AttributeValue.builder().s(channel.getValue()).build()));
    }
    BatchGetItemRequest request =
        BatchGetItemRequest.builder()
            .requestItems(
                Map.of(
                    tableName,
                    KeysAndAttributes.builder()
                        .keys(keys)
                        .projectionExpression("#cnt")
                        .expressionAttributeNames(Map.of("#cnt", COUNT_ATTRIBUTE))
                        .build()))
            .build();

    BatchGetItemResponse response = getCountReadDynamoDbClient().batchGetItem(request);
    if (!response.unprocessedKeys().isEmpty()) {
      throw new IllegalStateException(
          "月次取込数の読み取りで未処理のキーがあるため、件数を確定できません: tenantId=" + tenantId + ", yearMonth=" + yearMonth);
    }
    long total = 0L;
    for (Map<String, AttributeValue> item :
        response.responses().getOrDefault(tableName, List.of())) {
      AttributeValue count = item.get(COUNT_ATTRIBUTE);
      if (count != null) {
        total += Long.parseLong(count.n());
      }
    }
    return total;
  }
}
