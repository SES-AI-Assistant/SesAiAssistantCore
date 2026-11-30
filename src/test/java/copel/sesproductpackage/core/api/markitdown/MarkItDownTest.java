package copel.sesproductpackage.core.api.markitdown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.stefanbirkner.systemlambda.SystemLambda;
import copel.sesproductpackage.core.util.Properties;
import copel.sesproductpackage.core.util.SsmParameterKey;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.LambdaClientBuilder;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import software.amazon.awssdk.services.lambda.model.LambdaException;

/** {@link MarkItDown} の単体テスト。 */
class MarkItDownTest {

  /** invoke が出力するログを集めるアペンダー。ログの重大度を確かめるテストだけが使う。 */
  private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();

  @BeforeEach
  void ログを集める() {
    logAppender.start();
    ((Logger) LoggerFactory.getLogger(MarkItDown.class)).addAppender(logAppender);
  }

  @AfterEach
  void ログの収集を止める() {
    ((Logger) LoggerFactory.getLogger(MarkItDown.class)).detachAppender(logAppender);
    logAppender.stop();
  }

  @BeforeEach
  void setFunctionName() {
    Properties.putForTest(SsmParameterKey.MARKITDOWN_NAME.getKey(), "markitdown-fn");
  }

  @AfterEach
  void removeFunctionName() {
    Properties.removeForTest(SsmParameterKey.MARKITDOWN_NAME.getKey());
  }

  private static final String SUCCESS_JSON =
      "{\"success\":true,\"markdown\":\"# T\",\"title\":\"T\"}";

  @Nested
  class コンストラクタ {

    @Nested
    class 異常系 {

      /**
       * 直接インスタンス化した場合に、UnsupportedOperationException を投げることを確かめる。
       * 静的メソッドだけの部品として使わせ、インスタンスを作らせないことを守る。
       *
       * @given 非公開のコンストラクタがある
       * @when リフレクションでコンストラクタを呼び出す
       * @then UnsupportedOperationException を原因とする例外を投げる
       */
      @Test
      void インスタンス化する場合_UnsupportedOperationExceptionを投げる() throws Exception {
        Constructor<MarkItDown> constructor = MarkItDown.class.getDeclaredConstructor();
        constructor.setAccessible(true);

        assertThatThrownBy(constructor::newInstance)
            .isInstanceOf(InvocationTargetException.class)
            .hasCauseInstanceOf(UnsupportedOperationException.class);
      }
    }
  }

  @Nested
  class invoke {

    @Nested
    class 正常系 {

      /**
       * 応答が成功の場合に、変換結果を返すことを確かめる。 変換した Markdown を後続の処理で使うため、応答の内容を読み取り、設定された関数名で呼び出すことを守る。
       *
       * @given 関数の応答が成功の JSON で、エラーは無く、関数名の設定が markitdown-fn である
       * @when invoke をリクエストで呼び出す
       * @then 成功の結果と Markdown の "# T" を返し、関数名 markitdown-fn で呼び出す
       */
      @Test
      void 応答が成功の場合_変換結果を返す() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class))).thenReturn(payload(SUCCESS_JSON, null));

          MarkItDown.MarkitdownLambdaResponseEntity result = MarkItDown.invoke(request());

          assertThat(result.isSuccess()).isTrue();
          assertThat(result.getMarkdown()).isEqualTo("# T");
          ArgumentCaptor<InvokeRequest> captor = ArgumentCaptor.forClass(InvokeRequest.class);
          verify(client).invoke(captor.capture());
          assertThat(captor.getValue().functionName()).isEqualTo("markitdown-fn");
        }
      }

      /**
       * S3 参照の bucket と key を指定したリクエストが、JSON に s3 オブジェクトとしてシリアライズされて invoke されることを確かめる。 S3
       * 上の大容量スキルシートを Base64 展開なしで変換するためである。
       *
       * @given bucket が "bkt" と key が "F001_skill.xlsx" の S3 参照および filename が "skill.xlsx" のリクエスト
       * @when invoke を呼び出す
       * @then ペイロード JSON に s3 の bucket と key および filename を含み file_base64 を含まない電文を送信する
       */
      @Test
      void S3参照リクエストの場合_s3オブジェクトを含むJSONを送信する() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class))).thenReturn(payload(SUCCESS_JSON, null));
          MarkItDown.MarkitdownLambdaRequestEntity s3Req =
              MarkItDown.MarkitdownLambdaRequestEntity.builder()
                  .s3(
                      MarkItDown.MarkitdownLambdaRequestEntity.S3ObjectRef.builder()
                          .bucket("bkt")
                          .key("F001_skill.xlsx")
                          .build())
                  .filename("skill.xlsx")
                  .build();

          MarkItDown.MarkitdownLambdaResponseEntity result = MarkItDown.invoke(s3Req);

          assertThat(result.hasUsableMarkdown()).isTrue();
          ArgumentCaptor<InvokeRequest> captor = ArgumentCaptor.forClass(InvokeRequest.class);
          verify(client).invoke(captor.capture());
          String sentJson = captor.getValue().payload().asUtf8String();
          assertThat(sentJson)
              .contains("\"s3\":{\"bucket\":\"bkt\",\"key\":\"F001_skill.xlsx\"}")
              .contains("\"filename\":\"skill.xlsx\"")
              .doesNotContain("file_base64");
        }
      }

      /**
       * 成功かつ非空の Markdown が返された場合に、使用可能フラグと失敗理由の判定ができることを確かめる。 応答結果の成否判定と空文字時の理由メッセージを統一するためである。
       *
       * @given 正常で本文ありの JSON、正常で空文字の JSON、エラー詳細付きの失敗 JSON、エラー詳細なしの失敗 JSON
       * @when invoke をそれぞれの応答で呼び出す
       * @then 使用可能判定は本文ありのみ true、失敗理由は状態に応じた文言を返す
       */
      @Test
      void 成功本文ありや各種失敗応答の場合_使用可能判定と失敗理由を返す() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class)))
              .thenReturn(
                  payload("{\"success\":true,\"markdown\":\"# 本文\"}", null),
                  payload("{\"success\":true,\"markdown\":\"\"}", null),
                  payload(
                      "{\"success\":false,\"error\":{\"type\":\"ValueError\",\"message\":\"サイズ超過\"}}",
                      null),
                  payload("{\"success\":false}", null));

          MarkItDown.MarkitdownLambdaResponseEntity usable = MarkItDown.invoke(request());
          MarkItDown.MarkitdownLambdaResponseEntity emptySuccess = MarkItDown.invoke(request());
          MarkItDown.MarkitdownLambdaResponseEntity withError = MarkItDown.invoke(request());
          MarkItDown.MarkitdownLambdaResponseEntity withoutError = MarkItDown.invoke(request());

          assertThat(usable.hasUsableMarkdown()).isTrue();
          assertThat(emptySuccess.failureReason()).isEqualTo("抽出されたテキストが空でした");
          assertThat(withError.failureReason()).isEqualTo("サイズ超過");
          assertThat(withoutError.failureReason()).isEqualTo("不明なエラー");
        }
      }

      /**
       * AWS_REGION が指定されている場合に、そのリージョンでクライアントを作ることを確かめる。 関数を置いたリージョンへ呼び出すため、環境変数の値を使うことを守る。
       *
       * @given 環境変数 AWS_REGION が us-east-1 である
       * @when invoke をリクエストで呼び出す
       * @then us-east-1 のリージョンでクライアントを作る
       */
      @Test
      void AWS_REGIONが指定されている場合_そのリージョンを使うクライアントを返す() throws Exception {
        SystemLambda.withEnvironmentVariable("AWS_REGION", "us-east-1")
            .execute(
                () -> {
                  try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
                    LambdaClientBuilder builder = mock(LambdaClientBuilder.class, RETURNS_SELF);
                    LambdaClient client = mock(LambdaClient.class);
                    when(builder.build()).thenReturn(client);
                    lc.when(LambdaClient::builder).thenReturn(builder);
                    when(client.invoke(any(InvokeRequest.class)))
                        .thenReturn(payload(SUCCESS_JSON, null));

                    MarkItDown.invoke(request());

                    verify(builder).region(Region.US_EAST_1);
                  }
                });
      }
    }

    @Nested
    class 異常系 {

      /**
       * リクエストを JSON にできない場合に、IllegalStateException を投げることを確かめる。 変換に失敗したまま呼び出しを続けないことを守る。
       *
       * @given url の取得で例外を投げるリクエストがある
       * @when invoke をそのリクエストで呼び出す
       * @then IllegalStateException を投げる
       */
      @Test
      void リクエストをJSONにできない場合_IllegalStateExceptionを投げる() {
        MarkItDown.MarkitdownLambdaRequestEntity broken =
            new MarkItDown.MarkitdownLambdaRequestEntity() {
              @Override
              public String getUrl() {
                throw new IllegalStateException("取得失敗");
              }
            };

        assertThatThrownBy(() -> MarkItDown.invoke(broken))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("JSON 化");
      }

      /**
       * 関数がエラーを返す場合に、IllegalStateException を投げることを確かめる。 関数のエラーを成功として扱わないことを守る。
       *
       * @given 関数の応答に functionError と本文がある
       * @when invoke をリクエストで呼び出す
       * @then 実行エラーを示す IllegalStateException を投げ、WARN を出力する
       */
      @Test
      void 関数がエラーを返す場合_IllegalStateExceptionを投げる() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class)))
              .thenReturn(payload("{\"err\":1}", "Unhandled"));

          assertThatThrownBy(() -> MarkItDown.invoke(request()))
              .isInstanceOf(IllegalStateException.class)
              .hasMessageContaining("Lambda 実行エラー");
          assertThat(logAppender.list).extracting(ILoggingEvent::getLevel).containsOnly(Level.WARN);
        }
      }

      /**
       * 関数がエラーを返し本文が無い場合に、IllegalStateException を投げることを確かめる。 本文が無くても、エラーを成功として扱わないことを守る。
       *
       * @given 関数の応答に functionError があり、本文が無い
       * @when invoke をリクエストで呼び出す
       * @then 実行エラーを示す IllegalStateException を投げ、WARN を出力する
       */
      @Test
      void 関数がエラーで本文が無い場合_IllegalStateExceptionを投げる() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class)))
              .thenReturn(InvokeResponse.builder().functionError("Unhandled").build());

          assertThatThrownBy(() -> MarkItDown.invoke(request()))
              .isInstanceOf(IllegalStateException.class)
              .hasMessageContaining("Lambda 実行エラー");
          assertThat(logAppender.list).extracting(ILoggingEvent::getLevel).containsOnly(Level.WARN);
        }
      }

      /**
       * 応答の本文が無い場合に、IllegalStateException を投げることを確かめる。 本文の無い応答を変換結果として扱わないことを守る。
       *
       * @given 関数の応答に本文が無く、functionError も無い
       * @when invoke をリクエストで呼び出す
       * @then 応答が空であることを示す IllegalStateException を投げる
       */
      @Test
      void 応答の本文が無い場合_IllegalStateExceptionを投げる() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class)))
              .thenReturn(InvokeResponse.builder().build());

          assertThatThrownBy(() -> MarkItDown.invoke(request()))
              .isInstanceOf(IllegalStateException.class)
              .hasMessageContaining("空です");
        }
      }

      /**
       * 応答の本文が JSON として解析できない場合に、IllegalStateException を投げることを確かめる。 解析できない応答で誤った結果を返さないことを守る。
       *
       * @given 関数の応答の本文が JSON ではない文字列である
       * @when invoke をリクエストで呼び出す
       * @then 解析に失敗したことを示す IllegalStateException を投げる
       */
      @Test
      void 応答の本文がJSONとして解析できない場合_IllegalStateExceptionを投げる() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class))).thenReturn(payload("not json", null));

          assertThatThrownBy(() -> MarkItDown.invoke(request()))
              .isInstanceOf(IllegalStateException.class)
              .hasMessageContaining("解析に失敗");
        }
      }

      /**
       * 関数の呼び出し自体が失敗する場合に、IllegalStateException を投げることを確かめる。 呼び出しの失敗を原因付きで呼び出し元に伝えることを守る。
       *
       * @given invoke が LambdaException を投げる
       * @when invoke をリクエストで呼び出す
       * @then 呼び出しに失敗したことを示す IllegalStateException を投げ、原因を LambdaException とし、WARN を出力する
       */
      @Test
      void 呼び出しが失敗する場合_IllegalStateExceptionを投げる() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class)))
              .thenThrow(LambdaException.builder().message("boom").build());

          assertThatThrownBy(() -> MarkItDown.invoke(request()))
              .isInstanceOf(IllegalStateException.class)
              .hasCauseInstanceOf(LambdaException.class);
          assertThat(logAppender.list).extracting(ILoggingEvent::getLevel).containsOnly(Level.WARN);
        }
      }

      /**
       * 関数名が未設定の場合に、IllegalStateException を投げることを確かめる。 関数名が無いまま呼び出して AWS
       * 側の不明な例外にしないよう、呼び出し前に失敗させることを守る。
       *
       * @given 設定 MARKITDOWN_NAME を削除している
       * @when invoke をリクエストで呼び出す
       * @then 関数名が未設定であることを示す IllegalStateException を投げる
       */
      @Test
      void 関数名が未設定の場合_IllegalStateExceptionを投げる() {
        Properties.removeForTest(SsmParameterKey.MARKITDOWN_NAME.getKey());

        assertThatThrownBy(() -> MarkItDown.invoke(request()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("関数名が未設定");
      }
    }

    @Nested
    class 境界値 {

      /**
       * AWS_REGION が空白だけの場合に、既定のリージョンでクライアントを作ることを確かめる。 空白の設定でリージョンを解決できないことを避けることを守る。
       *
       * @given 環境変数 AWS_REGION が空白だけである
       * @when invoke をリクエストで呼び出す
       * @then 既定の ap-northeast-1 のリージョンでクライアントを作る
       */
      @Test
      void AWS_REGIONが空白だけの場合_既定のリージョンを使うクライアントを返す() throws Exception {
        SystemLambda.withEnvironmentVariable("AWS_REGION", "  ")
            .execute(
                () -> {
                  try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
                    LambdaClientBuilder builder = mock(LambdaClientBuilder.class, RETURNS_SELF);
                    LambdaClient client = mock(LambdaClient.class);
                    when(builder.build()).thenReturn(client);
                    lc.when(LambdaClient::builder).thenReturn(builder);
                    when(client.invoke(any(InvokeRequest.class)))
                        .thenReturn(payload(SUCCESS_JSON, null));

                    MarkItDown.invoke(request());

                    verify(builder).region(Region.AP_NORTHEAST_1);
                  }
                });
      }

      /**
       * AWS_REGION が未設定の場合に、既定のリージョンでクライアントを作ることを確かめる。 未設定でも呼び出しを続けられるようにすることを守る。
       *
       * @given 環境変数 AWS_REGION が未設定である
       * @when invoke をリクエストで呼び出す
       * @then 既定の ap-northeast-1 のリージョンでクライアントを作る
       */
      @Test
      void AWS_REGIONが未設定の場合_既定のリージョンを使うクライアントを返す() throws Exception {
        SystemLambda.withEnvironmentVariable("AWS_REGION", null)
            .execute(
                () -> {
                  try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
                    LambdaClientBuilder builder = mock(LambdaClientBuilder.class, RETURNS_SELF);
                    LambdaClient client = mock(LambdaClient.class);
                    when(builder.build()).thenReturn(client);
                    lc.when(LambdaClient::builder).thenReturn(builder);
                    when(client.invoke(any(InvokeRequest.class)))
                        .thenReturn(payload(SUCCESS_JSON, null));

                    MarkItDown.invoke(request());

                    verify(builder).region(Region.AP_NORTHEAST_1);
                  }
                });
      }

      /**
       * 本文が null や空白のみ、または success が false の場合は使用可能判定が false であることを確かめる。
       * 空応答や失敗応答を本文として採用しないようにするためである。
       *
       * @given 本文 null、空白のみ、および success が false の各応答 JSON
       * @when invoke をそれぞれの応答で呼び出す
       * @then すべての応答で使用可能判定 false を返す
       */
      @Test
      void 本文が空や空白または失敗応答の場合_使用可能フラグfalseを返す() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class)))
              .thenReturn(
                  payload("{\"success\":true,\"markdown\":null}", null),
                  payload("{\"success\":true,\"markdown\":\"  \"}", null),
                  payload("{\"success\":false,\"markdown\":\"# 本文\"}", null));

          assertThat(MarkItDown.invoke(request()).hasUsableMarkdown()).isFalse();
          assertThat(MarkItDown.invoke(request()).hasUsableMarkdown()).isFalse();
          assertThat(MarkItDown.invoke(request()).hasUsableMarkdown()).isFalse();
        }
      }

      /**
       * error の message が null や空白の場合は不明なエラーへフォールバックすることを確かめる。 異常詳細が欠けていても WARN ログ理由を空にしないためである。
       *
       * @given error の message が null の JSON と空白のみの JSON
       * @when invoke をそれぞれの応答で呼び出す
       * @then どちらも失敗理由に "不明なエラー" を返す
       */
      @Test
      void errorのmessageがnullまたは空白の場合_不明なエラーの理由を返す() throws Exception {
        try (MockedStatic<LambdaClient> lc = mockStatic(LambdaClient.class)) {
          LambdaClient client = prepareClient(lc);
          when(client.invoke(any(InvokeRequest.class)))
              .thenReturn(
                  payload("{\"success\":false,\"error\":{\"message\":null}}", null),
                  payload("{\"success\":false,\"error\":{\"message\":\"  \"}}", null));

          assertThat(MarkItDown.invoke(request()).failureReason()).isEqualTo("不明なエラー");
          assertThat(MarkItDown.invoke(request()).failureReason()).isEqualTo("不明なエラー");
        }
      }
    }
  }

  /**
   * LambdaClient の生成を差し替え、テスト用のクライアントを返す.
   *
   * @param lc LambdaClient の静的モック
   * @return LambdaClient のモック
   */
  private static LambdaClient prepareClient(final MockedStatic<LambdaClient> lc) {
    LambdaClientBuilder builder = mock(LambdaClientBuilder.class, RETURNS_SELF);
    LambdaClient client = mock(LambdaClient.class);
    when(builder.build()).thenReturn(client);
    lc.when(LambdaClient::builder).thenReturn(builder);
    return client;
  }

  /**
   * 本文とエラー種別を持つ関数の応答を作る.
   *
   * @param body 本文
   * @param functionError 関数のエラー種別（無い場合は null）
   * @return 関数の応答
   */
  private static InvokeResponse payload(final String body, final String functionError) {
    InvokeResponse.Builder builder =
        InvokeResponse.builder().payload(SdkBytes.fromUtf8String(body));
    if (functionError != null) {
      builder.functionError(functionError);
    }
    return builder.build();
  }

  /**
   * テスト用のリクエストを作る.
   *
   * @return リクエスト
   */
  private static MarkItDown.MarkitdownLambdaRequestEntity request() {
    return MarkItDown.MarkitdownLambdaRequestEntity.builder()
        .url("https://a.example/b.pdf")
        .build();
  }
}
