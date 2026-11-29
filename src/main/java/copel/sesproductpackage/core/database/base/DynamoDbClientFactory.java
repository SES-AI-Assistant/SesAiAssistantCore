package copel.sesproductpackage.core.database.base;

import copel.sesproductpackage.core.util.AwsEndpointUtil;
import copel.sesproductpackage.core.util.EnvUtils;
import java.net.URI;
import java.time.Duration;
import java.util.function.Function;
import software.amazon.awssdk.auth.credentials.EnvironmentVariableCredentialsProvider;
import software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;

/** DynamoDbClientを生成するファクトリクラス. */
public final class DynamoDbClientFactory {

  /**
   * 件数の読み取りで、1回の試行に許す時間。
   *
   * <p>取込の入口で件数を読むため、DynamoDB が遅いときに取込を長く待たせないようにする。超えたら例外にし、呼び出し側で取込を通す（fail-open）。
   */
  static final Duration COUNT_READ_API_CALL_ATTEMPT_TIMEOUT = Duration.ofSeconds(1);

  /** 件数の読み取りで、再試行を含む1回の呼び出し全体に許す時間。Lambda の実行時間に収めるため、SDK の再試行もこの時間で打ち切る。 */
  static final Duration COUNT_READ_API_CALL_TIMEOUT = Duration.ofSeconds(2);

  private DynamoDbClientFactory() {
    throw new UnsupportedOperationException("This is a utility class and cannot be instantiated");
  }

  /**
   * DynamoDbClientを生成します.
   *
   * @return DynamoDbClient
   */
  public static DynamoDbClient create() {
    return create(
        AwsEndpointUtil.resolveEndpointUrl(),
        EnvUtils::get,
        ClientOverrideConfiguration.builder().build());
  }

  /**
   * エンドポイントと環境変数の読み取りを指定して、DynamoDbClientを生成します.
   *
   * <p>実行環境（Lambda・GitHub Actions・ローカル）による分岐を、環境変数に依存せず確かめられるように、エンドポイントと環境変数の読み取りを引数で受け取ります。本番では
   * {@link #create()} から実行環境の値を渡します。
   *
   * @param endpointUrl エンドポイントのURL（null または空白の場合は未指定として扱う）
   * @param environment 環境変数を名前から読む関数
   * @return DynamoDbClient
   */
  static DynamoDbClient create(
      final String endpointUrl, final Function<String, String> environment) {
    return create(endpointUrl, environment, ClientOverrideConfiguration.builder().build());
  }

  /**
   * エンドポイント、環境変数の読み取り、クライアントの時間制限を指定して、DynamoDbClientを生成します.
   *
   * @param endpointUrl エンドポイントのURL（null または空白の場合は未指定として扱う）
   * @param environment 環境変数を名前から読む関数
   * @param overrideConfiguration クライアントの時間制限などの設定
   * @return DynamoDbClient
   */
  static DynamoDbClient create(
      final String endpointUrl,
      final Function<String, String> environment,
      final ClientOverrideConfiguration overrideConfiguration) {
    DynamoDbClientBuilder builder =
        DynamoDbClient.builder()
            .region(Region.AP_NORTHEAST_1)
            .overrideConfiguration(overrideConfiguration);
    if (endpointUrl != null && !endpointUrl.isBlank()) {
      return builder
          .endpointOverride(URI.create(endpointUrl))
          .credentialsProvider(EnvironmentVariableCredentialsProvider.create())
          .build();
    }
    // Lambda上で実行された場合、クレデンシャル指定をしない
    if (environment.apply("AWS_LAMBDA_FUNCTION_NAME") != null) {
      return builder.build();
    }
    // GitHub Actions上で実行された場合、環境変数からCredentialを提供する
    if (environment.apply("CI") != null) {
      return builder.credentialsProvider(EnvironmentVariableCredentialsProvider.create()).build();
    }
    // ローカルで実行された場合、ProfileCredentialsProviderを使用する
    return builder.credentialsProvider(ProfileCredentialsProvider.create()).build();
  }

  /**
   * 月次取込数の件数を読む用の DynamoDbClient を生成します.
   *
   * <p>取込の入口で件数を読むため、1 試行 {@link #COUNT_READ_API_CALL_ATTEMPT_TIMEOUT}、呼び出し全体 {@link
   * #COUNT_READ_API_CALL_TIMEOUT} の時間制限を付ける。 加算（{@link
   * #create()}）のクライアントには付けない。加算は取込の送信後に行うため、時間制限で失敗させると件数が欠けるからである。
   *
   * @return 時間制限を付けた DynamoDbClient
   */
  public static DynamoDbClient createForCountRead() {
    ClientOverrideConfiguration overrideConfiguration =
        ClientOverrideConfiguration.builder()
            .apiCallAttemptTimeout(COUNT_READ_API_CALL_ATTEMPT_TIMEOUT)
            .apiCallTimeout(COUNT_READ_API_CALL_TIMEOUT)
            .build();
    return create(AwsEndpointUtil.resolveEndpointUrl(), EnvUtils::get, overrideConfiguration);
  }
}
