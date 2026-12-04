package copel.sesproductpackage.core.api.gpt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import copel.sesproductpackage.core.database.base.DynamoDbClientFactory;
import copel.sesproductpackage.core.util.Properties;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

/** {@link OpenAI} の単体テスト。 */
class OpenAITest {

  private static final String EMBEDDING_OK = "{\"data\":[{\"embedding\":[0.5,0.25],\"index\":0}]}";
  private static final String EMBEDDING_EMPTY = "{\"data\":[]}";
  private static final String CHAT_OK =
      "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"はい\"}}]}";
  private static final String CHAT_NO_CHOICE = "{\"choices\":[]}";

  private MockedStatic<DynamoDbClientFactory> dynamo;

  /** 使用履歴の DynamoDB 呼び出しを、AWS へ接続しないモックに差し替える. */
  @BeforeEach
  void mockDynamoDb() {
    DynamoDbClient client = mock(DynamoDbClient.class);
    when(client.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().build());
    when(client.putItem(any(PutItemRequest.class))).thenReturn(PutItemResponse.builder().build());
    when(client.updateItem(any(UpdateItemRequest.class)))
        .thenReturn(UpdateItemResponse.builder().build());
    dynamo = mockStatic(DynamoDbClientFactory.class);
    dynamo.when(DynamoDbClientFactory::create).thenReturn(client);
  }

  /** DynamoDB のモックを閉じる. */
  @AfterEach
  void closeDynamoDb() {
    dynamo.close();
  }

  @Nested
  class コンストラクタ_String {

    @Nested
    class 正常系 {

      /**
       * APIキーだけを指定した場合に、既定のモデルで質問応答を要求することを確かめる。 呼び出し側でモデルを省けるように既定値を使うことを守る。
       *
       * @given APIキーだけがあり、応答は回答 "はい" を返す
       * @when generate を prompt で呼び出す
       * @then 既定のモデル gpt-4o-mini を含む要求を送る
       */
      @Test
      void APIキーのみの場合_既定のモデルを含む要求を送信する() throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (AutoCloseable opened = open(okChat(body))) {
          new OpenAI("key").generate("質問");

          assertThat(body.toString(StandardCharsets.UTF_8)).contains("\"model\":\"gpt-4o-mini\"");
        }
      }
    }
  }

  @Nested
  class コンストラクタ_String_String {

    @Nested
    class 正常系 {

      /**
       * モデルを指定した場合に、そのモデルで質問応答を要求することを確かめる。 用途に応じたモデルを選べるようにするため、指定の値を使うことを守る。
       *
       * @given APIキーと モデル名 gpt-4 がある
       * @when generate を prompt で呼び出す
       * @then モデル gpt-4 を含む要求を送る
       */
      @Test
      void モデルを指定した場合_そのモデルを含む要求を送信する() throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (AutoCloseable opened = open(okChat(body))) {
          new OpenAI("key", "gpt-4").generate("質問");

          assertThat(body.toString(StandardCharsets.UTF_8)).contains("\"model\":\"gpt-4\"");
        }
      }
    }
  }

  @Nested
  class embedding {

    @Nested
    class 正常系 {

      /**
       * 文字列を指定した場合に、埋め込みベクトルを返すことを確かめる。 類似検索に使うベクトルを応答から取り出すことを守る。
       *
       * @given 応答の data の埋め込みが 0.5 と 0.25 である
       * @when embedding を "文字列" で呼び出す
       * @then 0.5 と 0.25 を要素に持つベクトルを返す
       */
      @Test
      void 文字列の場合_埋め込みベクトルを返す() throws Exception {
        try (AutoCloseable opened = open(okEmbedding())) {
          assertThat(new OpenAI("key").embedding("文字列")).containsExactly(0.5f, 0.25f);
        }
      }

      /**
       * 応答が503の後に成功する場合に、2回目の結果を返すことを確かめる。 一時的な過負荷は状態コードで判定して再試行し、処理を続けることを守る。
       *
       * @given 1回目の応答が503で、2回目の応答が埋め込み 0.5 と 0.25 である
       * @when embedding を "文字列" で呼び出す
       * @then 0.5 と 0.25 を要素に持つベクトルを返す
       */
      @Test
      void ステータス503が1回発生した後に成功する場合_2回目の結果を返す() throws Exception {
        HttpURLConnection failing = status(503, null, null);
        HttpURLConnection ok = status(200, null, EMBEDDING_OK);
        try (AutoCloseable opened = openSequence(failing, ok)) {
          assertThat(new OpenAI("key").embedding("文字列")).containsExactly(0.5f, 0.25f);
        }
      }

      /**
       * 応答が429の後に成功する場合に、接続ごとに1回ずつ閉じて2回目の結果を返すことを確かめる。 再試行で接続を取り直しても、前の接続を残さない仕様である。
       *
       * @given 1回目の応答が429で、2回目の応答が埋め込み 0.5 と 0.25 である
       * @when embedding を "文字列" で呼び出す
       * @then 1回目と2回目の接続をそれぞれ1回閉じ、0.5 と 0.25 を要素に持つベクトルを返す
       */
      @Test
      void ステータス429が1回発生した後に成功する場合_接続ごとに1回閉じて2回目の結果を返す() throws Exception {
        HttpURLConnection failing = status(429, null, null);
        HttpURLConnection ok = status(200, null, EMBEDDING_OK);
        try (AutoCloseable opened = openSequence(failing, ok)) {
          assertThat(new OpenAI("key").embedding("文字列")).containsExactly(0.5f, 0.25f);
        }
        verify(failing, times(1)).disconnect();
        verify(ok, times(1)).disconnect();
      }

      /**
       * 埋め込みを要求する場合に、入力文字列と float 形式を要求の本文に含めることを確かめる。 埋め込みの要求が指定どおりに組み立てられることを守る。
       *
       * @given 入力が "文字列" である
       * @when embedding を "文字列" で呼び出す
       * @then 要求の本文に入力文字列と float の形式を含む
       */
      @Test
      void 埋め込みを要求する場合_入力文字列とfloat形式を含む要求を送信する() throws Exception {
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        try (AutoCloseable opened = open(status(200, null, EMBEDDING_OK, sent))) {
          new OpenAI("key").embedding("文字列");
        }
        assertThat(sent.toString(StandardCharsets.UTF_8))
            .contains("\"input\":\"文字列\"", "\"encoding_format\":\"float\"");
      }

      /**
       * 埋め込みを要求する接続に、接続と読み取りのタイムアウトを設定することを確かめる。 応答が止まった呼び出しを、無期限に待たずに打ち切る仕様である。
       *
       * @given 応答の埋め込みが 0.5 と 0.25 である HTTP 接続のモックがある、時計が進まない
       * @when embedding を "文字列" で呼び出す
       * @then 接続のタイムアウトに 5000、読み取りのタイムアウトに残り時間の 25000 を設定し、0.5 と 0.25 を要素に持つベクトルを返す
       */
      @Test
      void 埋め込みを要求する場合_接続と読み取りのタイムアウトを設定してベクトルを返す() throws Exception {
        HttpURLConnection conn = okEmbedding();
        try (AutoCloseable frozen = clockAt(() -> 0L);
            AutoCloseable opened = open(conn)) {
          assertThat(new OpenAI("key").embedding("文字列")).containsExactly(0.5f, 0.25f);
        }
        verify(conn).setConnectTimeout(5000);
        verify(conn).setReadTimeout(25000);
      }
    }

    @Nested
    class 異常系 {

      /**
       * 応答の data が空の場合に、IOException を投げることを確かめる。 埋め込みの無い応答を分かりやすい例外として伝え、呼び出し元の既存の例外処理に合わせることを守る。
       *
       * @given 応答の data が空の配列である
       * @when embedding を "文字列" で呼び出す
       * @then メッセージに data を含む IOException を投げる
       */
      @Test
      void 応答のdataが空の場合_IOExceptionを投げる() throws Exception {
        try (AutoCloseable opened = open(okEmbeddingBody("{\"data\":[]}"))) {
          assertThatThrownBy(() -> new OpenAI("key").embedding("文字列"))
              .isInstanceOf(IOException.class)
              .hasMessageContaining("data");
        }
      }

      /**
       * 応答が400の場合に、ステータスの説明を含む RuntimeException を投げることを確かめる。 誤ったリクエストを再試行せず、原因を呼び出し元へ伝えることを守る。
       *
       * @given 応答のステータスが400で、エラー本文が無い
       * @when embedding を "文字列" で呼び出す
       * @then 400 の説明を含む RuntimeException を投げる
       */
      @Test
      void 応答が400の場合_RuntimeExceptionを投げる() throws Exception {
        try (AutoCloseable opened = open(status(400, null, null))) {
          assertThatThrownBy(() -> new OpenAI("key").embedding("文字列"))
              .isInstanceOf(RuntimeException.class)
              .hasMessageContaining("400 Bad Request");
        }
      }

      /**
       * 送信の入出力が失敗する場合に、IOException を投げ、接続を閉じることを確かめる。 通信の失敗を実行時の例外に変えずに伝え、失敗した接続を残さないことを守る。
       *
       * @given 接続の出力ストリームの取得が IOException を投げる
       * @when embedding を "文字列" で呼び出す
       * @then IOException を投げ、接続を1回閉じる
       */
      @Test
      void 送信の入出力が失敗する場合_IOExceptionを投げる() throws Exception {
        HttpURLConnection conn = mock(HttpURLConnection.class);
        when(conn.getOutputStream()).thenThrow(new IOException("送信失敗"));
        try (AutoCloseable opened = open(conn)) {
          assertThatThrownBy(() -> new OpenAI("key").embedding("文字列"))
              .isInstanceOf(IOException.class);
        }
        verify(conn, times(1)).disconnect();
      }

      /**
       * 応答に data の項目が無い場合に、IOException を投げることを確かめる。 項目の無い応答で例外にせず、呼び出し元が扱う IOException として伝えることを守る。
       *
       * @given 応答に data の項目が無い
       * @when embedding を "文字列" で呼び出す
       * @then IOException を投げる
       */
      @Test
      void 応答のdataが無い場合_IOExceptionを投げる() throws Exception {
        try (AutoCloseable opened = open(okEmbeddingBody("{}"))) {
          assertThatThrownBy(() -> new OpenAI("key").embedding("文字列"))
              .isInstanceOf(IOException.class);
        }
      }

      /**
       * 読み取りがタイムアウトした場合に、SocketTimeoutException をそのまま投げ、再試行せず、接続を閉じることを確かめる。 タイムアウトの再試行は Lambda
       * の時間を使い切り、閉じない接続は残り続けるためである。
       *
       * @given 応答コードの取得が SocketTimeoutException を投げる
       * @when embedding を "文字列" で呼び出す
       * @then SocketTimeoutException を投げ、応答コードを1回だけ取得し、接続を1回閉じる
       */
      @Test
      void 読み取りがタイムアウトする場合_SocketTimeoutExceptionを投げる() throws Exception {
        HttpURLConnection conn = readTimingOut();
        try (AutoCloseable opened = open(conn)) {
          assertThatThrownBy(() -> new OpenAI("key").embedding("文字列"))
              .isInstanceOf(SocketTimeoutException.class);
        }
        verify(conn, times(1)).getResponseCode();
        verify(conn, times(1)).disconnect();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 入力が null の場合に、null を返すことを確かめる。 入力が無い時に通信を行わないことを守る。
       *
       * @given 入力が null である
       * @when embedding を null で呼び出す
       * @then null を返す
       */
      @Test
      void 入力がnullの場合_nullを返す() throws Exception {
        assertThat(new OpenAI("key").embedding(null)).isNull();
      }
    }
  }

  @Nested
  class generate_String {

    @Nested
    class 正常系 {

      /**
       * 質問を送った場合に、応答の回答を返すことを確かめる。 判定に使う回答を応答の本文から取り出すことを守る。
       *
       * @given 応答の回答が "はい" である
       * @when generate を "質問" で呼び出す
       * @then 回答 "はい" を含む GptAnswer を返す
       */
      @Test
      void 質問がある場合_回答を返す() throws Exception {
        try (AutoCloseable opened = open(okChat(new ByteArrayOutputStream()))) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isEqualTo("はい");
        }
      }

      /**
       * 応答が200の場合に、回答を返し、接続を1回だけ閉じることを確かめる。 本文を読み終えた接続を、二重に閉じず残さない仕様である。
       *
       * @given 応答のステータスが200で、回答が "はい" である
       * @when generate を "質問" で呼び出す
       * @then 回答 "はい" を返し、接続を1回だけ閉じる
       */
      @Test
      void 応答が200の場合_接続を1回だけ閉じて回答を返す() throws Exception {
        HttpURLConnection conn = okChat(new ByteArrayOutputStream());
        try (AutoCloseable opened = open(conn)) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isEqualTo("はい");
        }
        verify(conn, times(1)).disconnect();
      }

      /**
       * 質問を送る接続に、接続と読み取りのタイムアウトを設定することを確かめる。 応答が止まった呼び出しを、無期限に待たずに打ち切る仕様である。
       *
       * @given 応答の回答が "はい" である HTTP 接続のモックがある、時計が進まない
       * @when generate を "質問" で呼び出す
       * @then 接続のタイムアウトに 5000、読み取りのタイムアウトに残り時間の 25000 を設定し、回答 "はい" を返す
       */
      @Test
      void 質問を送る場合_接続と読み取りのタイムアウトを設定して回答を返す() throws Exception {
        HttpURLConnection conn = okChat(new ByteArrayOutputStream());
        try (AutoCloseable frozen = clockAt(() -> 0L);
            AutoCloseable opened = open(conn)) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isEqualTo("はい");
        }
        verify(conn).setConnectTimeout(5000);
        verify(conn).setReadTimeout(25000);
      }

      /**
       * ステータスが200以外でも例外にならない場合に、応答の回答を返すことを確かめる。 想定外のステータスは例外にせず、本文の解析に任せる仕様を守る。
       *
       * @given 応答のステータスが302で、回答 "はい" の本文を返す
       * @when generate を "質問" で呼び出す
       * @then 例外を投げずに回答 "はい" を返す
       */
      @Test
      void ステータスが302の場合_例外を投げずに回答を返す() throws Exception {
        try (AutoCloseable opened = open(status(302, null, CHAT_OK))) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isEqualTo("はい");
        }
      }

      /**
       * 温度の設定がある場合に、設定値を質問の要求に含めることを確かめる。 温度は設定値で変えられるようにし、要求に確実に反映することを守る。
       *
       * @given 設定 OPEN_AI_COMPLETION_TEMPERATURE が 0.2 である
       * @when generate を "質問" で呼び出す
       * @then 要求の本文に temperature の 0.2 を含む
       */
      @Test
      void 温度の設定がある場合_設定値を含む要求を送信する() throws Exception {
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        Properties.putForTest("OPEN_AI_COMPLETION_TEMPERATURE", "0.2");
        try (AutoCloseable opened = open(status(200, null, CHAT_OK, sent))) {
          new OpenAI("key").generate("質問");
        } finally {
          Properties.removeForTest("OPEN_AI_COMPLETION_TEMPERATURE");
        }
        assertThat(sent.toString(StandardCharsets.UTF_8)).contains("\"temperature\":0.2");
      }

      /**
       * 温度の設定が無い場合に、既定の 0.7 を質問の要求に含めることを確かめる。 設定が無くても既定の温度で要求を送ることを守る。
       *
       * @given 設定 OPEN_AI_COMPLETION_TEMPERATURE が無い
       * @when generate を "質問" で呼び出す
       * @then 要求の本文に temperature の 0.7 を含む
       */
      @Test
      void 温度の設定が無い場合_既定の温度を含む要求を送信する() throws Exception {
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        Properties.removeForTest("OPEN_AI_COMPLETION_TEMPERATURE");
        try (AutoCloseable opened = open(status(200, null, CHAT_OK, sent))) {
          new OpenAI("key").generate("質問");
        }
        assertThat(sent.toString(StandardCharsets.UTF_8)).contains("\"temperature\":0.7");
      }

      /**
       * APIキーを指定した場合に、Bearer 形式の認証ヘッダーを付けることを確かめる。 認証に使う APIキーが要求に載ることを守る。
       *
       * @given APIキーが "key" である
       * @when generate を "質問" で呼び出す
       * @then 認証ヘッダーに Bearer key を設定する
       */
      @Test
      void APIキーを指定した場合_Bearer形式の認証ヘッダーを送信する() throws Exception {
        HttpURLConnection conn = status(200, null, CHAT_OK);
        try (AutoCloseable opened = open(conn)) {
          new OpenAI("key").generate("質問");
        }
        verify(conn).setRequestProperty("Authorization", "Bearer key");
      }

      /**
       * 質問を送る場合に、要求の本文に質問文とモデル名を含めることを確かめる。 要求の内容が指定どおりに組み立てられることを守る。
       *
       * @given モデル名が gpt-4 で、質問が "質問" である
       * @when generate を "質問" で呼び出す
       * @then 要求の本文に user の役割、質問文、モデル名を含む
       */
      @Test
      void 質問を送る場合_質問文とモデル名を含む要求を送信する() throws Exception {
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        try (AutoCloseable opened = open(status(200, null, CHAT_OK, sent))) {
          new OpenAI("key", "gpt-4").generate("質問");
        }
        assertThat(sent.toString(StandardCharsets.UTF_8))
            .contains("\"role\":\"user\"", "\"content\":\"質問\"", "\"model\":\"gpt-4\"");
      }

      /**
       * 応答が503の後に成功する場合に、接続ごとに1回ずつ閉じて2回目の回答を返すことを確かめる。 一時的な過負荷は状態コードで判定して再試行し、処理を続けることを守る。
       *
       * @given 1回目の応答が503で、2回目の応答が回答 "はい" である
       * @when generate を "質問" で呼び出す
       * @then 1回目と2回目の接続をそれぞれ1回閉じ、回答 "はい" を返す
       */
      @Test
      void ステータス503が1回発生した後に成功する場合_接続ごとに1回閉じて2回目の回答を返す() throws Exception {
        HttpURLConnection failing = status(503, null, null);
        HttpURLConnection ok = status(200, null, CHAT_OK);
        try (AutoCloseable opened = openSequence(failing, ok)) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isEqualTo("はい");
        }
        verify(failing, times(1)).disconnect();
        verify(ok, times(1)).disconnect();
      }

      /**
       * 応答が429の後に成功する場合に、2回目の回答を返すことを確かめる。 利用上限に一時的に達した場合も、待ってから再試行して処理を続ける。
       *
       * @given 1回目の応答が429で、2回目の応答が回答 "はい" である
       * @when generate を "質問" で呼び出す
       * @then 回答 "はい" を返す
       */
      @Test
      void ステータス429が1回発生した後に成功する場合_2回目の回答を返す() throws Exception {
        HttpURLConnection failing = status(429, null, null);
        HttpURLConnection ok = status(200, null, CHAT_OK);
        try (AutoCloseable opened = openSequence(failing, ok)) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isEqualTo("はい");
        }
      }

      /**
       * 応答が503、429、成功の順の場合に、3回目の回答を返すことを確かめる。 状態コードが混在しても、総試行3回の範囲で再試行する仕様である。
       *
       * @given 1回目の応答が503、2回目が429、3回目が回答 "はい" である
       * @when generate を "質問" で呼び出す
       * @then 回答 "はい" を返す
       */
      @Test
      void ステータス503と429が続いた後に成功する場合_3回目の回答を返す() throws Exception {
        try (AutoCloseable opened =
            openSequence(
                status(503, null, null), status(429, null, null), status(200, null, CHAT_OK))) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isEqualTo("はい");
        }
      }
    }

    @Nested
    class 異常系 {

      /**
       * 応答が503のまま3回続く場合に、3回目で諦めて HttpStatusException を投げることを確かめる。 再試行を無限に続けると、呼び出し元の Lambda
       * が時間切れになる。
       *
       * @given 3回とも応答のステータスが503である
       * @when generate を "質問" で呼び出す
       * @then 状態コード503の HttpStatusException を投げ、3つの接続をそれぞれ1回閉じる
       */
      @Test
      void ステータス503が3回続く場合_HttpStatusExceptionを投げる() throws Exception {
        HttpURLConnection first = status(503, null, null);
        HttpURLConnection second = status(503, null, null);
        HttpURLConnection third = status(503, null, null);
        try (AutoCloseable opened = openSequence(first, second, third)) {
          assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
              .isInstanceOfSatisfying(
                  ApiRetryHelper.HttpStatusException.class,
                  e -> assertThat(e.getStatusCode()).isEqualTo(503));
        }
        verify(first, times(1)).disconnect();
        verify(second, times(1)).disconnect();
        verify(third, times(1)).disconnect();
      }

      /**
       * 応答が429のまま3回続く場合に、3回目で諦めて HttpStatusException を投げることを確かめる。 利用上限の超過が続く間は、再試行しても成功しない。
       *
       * @given 3回とも応答のステータスが429である
       * @when generate を "質問" で呼び出す
       * @then 状態コード429の HttpStatusException を投げる
       */
      @Test
      void ステータス429が3回続く場合_HttpStatusExceptionを投げる() throws Exception {
        try (AutoCloseable opened =
            openSequence(
                status(429, null, null), status(429, null, null), status(429, null, null))) {
          assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
              .isInstanceOfSatisfying(
                  ApiRetryHelper.HttpStatusException.class,
                  e -> assertThat(e.getStatusCode()).isEqualTo(429));
        }
      }

      /**
       * 読み取りがタイムアウトした場合に、SocketTimeoutException をそのまま投げ、再試行せず、接続を閉じることを確かめる。 429 と 503
       * 以外は再試行しない仕様であり、タイムアウトも同じ扱いにして、閉じない接続を残さない。
       *
       * @given 応答コードの取得が SocketTimeoutException を投げる
       * @when generate を "質問" で呼び出す
       * @then SocketTimeoutException を投げ、応答コードを1回だけ取得し、接続を1回閉じる
       */
      @Test
      void 読み取りがタイムアウトする場合_SocketTimeoutExceptionを投げる() throws Exception {
        HttpURLConnection conn = readTimingOut();
        try (AutoCloseable opened = open(conn)) {
          assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
              .isInstanceOf(SocketTimeoutException.class);
        }
        verify(conn, times(1)).getResponseCode();
        verify(conn, times(1)).disconnect();
      }

      /**
       * 本文が少しずつ届き続けて応答全体の期限を超える場合に、期限超過の例外を投げて再試行しないことを確かめる。
       * 読み取りのタイムアウトは届き続ける応答を止めないため、行ごとに期限を確かめる必要があるからである。
       *
       * @given 応答のステータスが200で本文が3行であり、期限の時計が1回ごとに10000ミリ秒進む
       * @when generate を "質問" で呼び出す
       * @then SocketTimeoutException を投げ、応答コードを1回だけ取得し、接続を1回閉じる
       */
      @Test
      void 本文が少しずつ届いて期限を超える場合_SocketTimeoutExceptionを投げる() throws Exception {
        HttpURLConnection conn = status(200, null, "a\nb\nc");
        AtomicInteger calls = new AtomicInteger();
        LongSupplier clock = () -> calls.getAndIncrement() * 10_000L * 1_000_000L;
        try (AutoCloseable replaced = clockAt(clock);
            AutoCloseable opened = open(conn)) {
          assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
              .isInstanceOf(SocketTimeoutException.class);
        }
        verify(conn, times(1)).getResponseCode();
        verify(conn, times(1)).disconnect();
      }

      /**
       * 応答が500でエラー本文がある場合に、接続を1回だけ閉じて HttpStatusException を投げることを確かめる。
       * エラー応答の途中と最後で二重に閉じず、例外の種類と状態コードも変えない仕様である。
       *
       * @given 応答のステータスが500で、エラー本文が JSON の文字列である
       * @when generate を "質問" で呼び出す
       * @then 状態コード500の HttpStatusException を投げ、接続を1回だけ閉じる
       */
      @Test
      void 応答が500でエラー本文がある場合_HttpStatusExceptionを投げる() throws Exception {
        HttpURLConnection conn = status(500, "{\"error\":\"x\"}", null);
        try (AutoCloseable opened = open(conn)) {
          assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
              .isInstanceOfSatisfying(
                  ApiRetryHelper.HttpStatusException.class,
                  e -> assertThat(e.getStatusCode()).isEqualTo(500));
        }
        verify(conn, times(1)).disconnect();
      }

      /**
       * 応答が401の場合に、APIキーの説明を含む RuntimeException を投げることを確かめる。 認証の失敗を原因付きで伝え、再試行しないことを守る。
       *
       * @given 応答のステータスが401で、エラー本文が JSON の文字列である
       * @when generate を "質問" で呼び出す
       * @then 401 の説明と本文を含む RuntimeException を投げ、応答コードを1回だけ取得する
       */
      @Test
      void 応答が401の場合_RuntimeExceptionを投げる() throws Exception {
        HttpURLConnection conn = status(401, "{\"error\":\"x\"}", null);
        try (AutoCloseable opened = open(conn)) {
          assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
              .isInstanceOf(RuntimeException.class)
              .hasMessageContaining("401 Unauthorized")
              .hasMessageContaining("| OpenAI: {\"error\":\"x\"}");
        }
        verify(conn, times(1)).getResponseCode();
      }

      /**
       * 応答が各エラーステータスの場合に、そのステータスの説明を含む例外を投げることを確かめる。 ステータスごとの原因を取り違えずに伝えることを守る。
       *
       * @given 応答のステータスが400、403、404、408、500 のいずれかで、エラー本文が無い
       * @when generate を "質問" で呼び出す
       * @then 各ステータスの説明を含む RuntimeException を投げ、各ステータスで応答コードを1回だけ取得する
       */
      @Test
      void 応答が他のエラーステータスの場合_RuntimeExceptionを投げる() throws Exception {
        int[] codes = {400, 403, 404, 408, 500};
        for (int code : codes) {
          HttpURLConnection conn = status(code, null, null);
          try (AutoCloseable opened = open(conn)) {
            assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining(String.valueOf(code));
          }
          verify(conn, times(1)).getResponseCode();
        }
      }

      /**
       * エラー本文の読み取りが失敗する場合に、要約だけの RuntimeException を投げ、接続を閉じることを確かめる。
       * 本文が読めなくても、エラーの原因を伝え、接続を残さないことを守る。
       *
       * @given 応答のステータスが500で、エラー本文の取得が IOException を投げる
       * @when generate を "質問" で呼び出す
       * @then 500 の説明だけを含む RuntimeException を投げ、接続を1回閉じる
       */
      @Test
      void エラー本文の読み取りが失敗する場合_RuntimeExceptionを投げる() throws Exception {
        HttpURLConnection conn = mock(HttpURLConnection.class);
        when(conn.getResponseCode()).thenReturn(500);
        when(conn.getOutputStream()).thenReturn(new ByteArrayOutputStream());
        when(conn.getErrorStream())
            .thenReturn(
                new InputStream() {
                  @Override
                  public int read() throws IOException {
                    throw new IOException("読み取り失敗");
                  }
                });
        try (AutoCloseable opened = open(conn)) {
          assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
              .isInstanceOf(RuntimeException.class)
              .hasMessage("500 Internal Server Error: OpenAIのサーバーで問題が発生しました");
        }
        verify(conn, times(1)).disconnect();
      }

      /**
       * エラー本文が空白だけの場合に、要約だけの RuntimeException を投げることを確かめる。 空の本文を区切り文字と一緒に出さないことを守る。
       *
       * @given 応答のステータスが500で、エラー本文が空白だけである
       * @when generate を "質問" で呼び出す
       * @then 500 の説明だけを含む RuntimeException を投げる
       */
      @Test
      void エラー本文が空白だけの場合_RuntimeExceptionを投げる() throws Exception {
        try (AutoCloseable opened = open(status(500, "  ", null))) {
          assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
              .isInstanceOf(RuntimeException.class)
              .hasMessage("500 Internal Server Error: OpenAIのサーバーで問題が発生しました");
        }
      }

      /**
       * 応答の本文の読み取りが失敗する場合に、IOException を投げ、接続を閉じることを確かめる。 読めなかった応答を空の回答として扱わず、接続を残さないことを守る。
       *
       * @given 応答のステータスが200で、本文の取得が IOException を投げる
       * @when generate を "質問" で呼び出す
       * @then IOException を投げ、接続を1回閉じる
       */
      @Test
      void 本文の読み取りが失敗する場合_IOExceptionを投げる() throws Exception {
        HttpURLConnection conn = mock(HttpURLConnection.class);
        when(conn.getResponseCode()).thenReturn(200);
        when(conn.getOutputStream()).thenReturn(new ByteArrayOutputStream());
        when(conn.getInputStream()).thenThrow(new IOException("読み取り失敗"));
        try (AutoCloseable opened = open(conn)) {
          assertThatThrownBy(() -> new OpenAI("key").generate("質問"))
              .isInstanceOf(IOException.class);
        }
        verify(conn, times(1)).disconnect();
      }

      /**
       * 既定の接続を使う場合に、エンドポイントが無いことで IOException を投げることを確かめる。 エンドポイントが未設定の状態で外部へ接続しないことを守る。
       *
       * @given エンドポイントの設定が無く、接続の差し替えを行っていない
       * @when generate を "質問" で呼び出す
       * @then IOException を投げる
       */
      @Test
      void 既定の接続を使いエンドポイントが無い場合_IOExceptionを投げる() throws Exception {
        assertThatThrownBy(() -> new OpenAI("key").generate("質問")).isInstanceOf(IOException.class);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 応答全体の期限の残りが10000ミリ秒の場合に、読み取りのタイムアウトを残り時間に合わせることを確かめる。 残りの期限を超えて読むと、応答全体の期限を守れないためである。
       *
       * @given 期限を作った時点の時計が0、その後の時計が15000ミリ秒で、応答の回答が "はい" である
       * @when generate を "質問" で呼び出す
       * @then 読み取りのタイムアウトに 10000 を設定し、回答 "はい" を返す
       */
      @Test
      void 期限の残りが10000ミリ秒の場合_読み取りのタイムアウトを10000にして回答を返す() throws Exception {
        HttpURLConnection conn = okChat(new ByteArrayOutputStream());
        AtomicInteger calls = new AtomicInteger();
        LongSupplier clock = () -> calls.getAndIncrement() == 0 ? 0L : 15_000L * 1_000_000L;
        try (AutoCloseable replaced = clockAt(clock);
            AutoCloseable opened = open(conn)) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isEqualTo("はい");
        }
        verify(conn).setReadTimeout(10_000);
      }

      /**
       * 応答の選択肢が無い場合に、回答が null の GptAnswer を返すことを確かめる。 選択肢が無い応答で例外を投げず、回答の無い結果として扱うことを守る。
       *
       * @given 応答の choices が空の配列である
       * @when generate を "質問" で呼び出す
       * @then 回答が null の GptAnswer を返す
       */
      @Test
      void 応答の選択肢が無い場合_回答がnullのGptAnswerを返す() throws Exception {
        try (AutoCloseable opened = open(status(200, null, CHAT_NO_CHOICE))) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isNull();
        }
      }

      /**
       * 質問が null の場合に、null を返すことを確かめる。 質問が無い時に通信を行わないことを守る。
       *
       * @given 質問が null である
       * @when generate を null で呼び出す
       * @then null を返す
       */
      @Test
      void 質問がnullの場合_nullを返す() throws Exception {
        assertThat(new OpenAI("key").generate(null)).isNull();
      }

      /**
       * 応答に選択肢の項目が無い場合に、回答が null の GptAnswer を返すことを確かめる。 選択肢の無い応答を空の回答として扱い、例外にしないことを守る。
       *
       * @given 応答の本文が choices を持たない JSON である
       * @when generate を "質問" で呼び出す
       * @then 回答が null の GptAnswer を返す
       */
      @Test
      void 応答の選択肢の項目が無い場合_回答がnullのGptAnswerを返す() throws Exception {
        try (AutoCloseable opened = open(status(200, null, "{}"))) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isNull();
        }
      }

      /**
       * 応答の選択肢に本文が無い場合に、回答が null の GptAnswer を返すことを確かめる。 本文の無い選択肢を空の回答として扱い、例外にしないことを守る。
       *
       * @given 応答の choices の先頭が message を持たない
       * @when generate を "質問" で呼び出す
       * @then 回答が null の GptAnswer を返す
       */
      @Test
      void 選択肢に本文が無い場合_回答がnullのGptAnswerを返す() throws Exception {
        try (AutoCloseable opened = open(status(200, null, "{\"choices\":[{}]}"))) {
          assertThat(new OpenAI("key").generate("質問").getAnswer()).isNull();
        }
      }

      /**
       * 温度の設定が空文字の場合に、既定の 0.7 を質問の要求に含めることを確かめる。 空の設定を 0 として扱わず、既定の温度で要求を送ることを守る。
       *
       * @given 設定 OPEN_AI_COMPLETION_TEMPERATURE が空文字である
       * @when generate を "質問" で呼び出す
       * @then 要求の本文に temperature の 0.7 を含む
       */
      @Test
      void 温度の設定が空文字の場合_既定の温度を含む要求を送信する() throws Exception {
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        Properties.putForTest("OPEN_AI_COMPLETION_TEMPERATURE", "");
        try (AutoCloseable opened = open(status(200, null, CHAT_OK, sent))) {
          new OpenAI("key").generate("質問");
        } finally {
          Properties.removeForTest("OPEN_AI_COMPLETION_TEMPERATURE");
        }
        assertThat(sent.toString(StandardCharsets.UTF_8)).contains("\"temperature\":0.7");
      }
    }
  }

  @Nested
  class generate_String_Float {

    @Nested
    class 境界値 {

      /**
       * 温度が null の場合に、null を返すことを確かめる。 温度が無い要求を送らないことを守る。
       *
       * @given 温度が null である
       * @when generate を prompt と null の温度で呼び出す
       * @then null を返す
       */
      @Test
      void 温度がnullの場合_nullを返す() throws Exception {
        assertThat(new OpenAI("key").generate("質問", (Float) null)).isNull();
      }
    }
  }

  /**
   * HTTP 接続の差し替えを設定し、テストの後に元へ戻す.
   *
   * @param conn HTTP 接続のモック
   * @return 元に戻す処理
   */
  private static AutoCloseable openSequence(final HttpURLConnection... conns) {
    OpenAI.ConnectionOpener original = OpenAI.connectionOpener;
    java.util.Iterator<HttpURLConnection> iterator = List.of(conns).iterator();
    OpenAI.connectionOpener = endpoint -> iterator.next();
    return () -> OpenAI.connectionOpener = original;
  }

  /**
   * HTTP 接続の差し替えを設定し、テストの後に元へ戻す.
   *
   * @param conn HTTP 接続のモック
   * @return 元に戻す処理
   */
  private static AutoCloseable open(final HttpURLConnection conn) {
    OpenAI.ConnectionOpener original = OpenAI.connectionOpener;
    OpenAI.connectionOpener = endpoint -> conn;
    return () -> OpenAI.connectionOpener = original;
  }

  /**
   * 応答全体の期限を測る時計を差し替え、テストの後に元へ戻す.
   *
   * @param clock 期限の判定に使う時計（ナノ秒）
   * @return 元に戻す処理
   */
  private static AutoCloseable clockAt(final LongSupplier clock) {
    LongSupplier original = HttpTimeout.nanoClock;
    HttpTimeout.nanoClock = clock;
    return () -> HttpTimeout.nanoClock = original;
  }

  /**
   * 質問の応答を返すための HTTP 接続を作る.
   *
   * @param body 送信内容を受け取るストリーム
   * @return HTTP 接続のモック
   */
  private static HttpURLConnection okChat(final ByteArrayOutputStream body) {
    return status(200, null, CHAT_OK, body);
  }

  /**
   * embedding の応答を返すための HTTP 接続を作る.
   *
   * @return HTTP 接続のモック
   */
  private static HttpURLConnection okEmbedding() {
    return okEmbeddingBody(EMBEDDING_OK);
  }

  /**
   * 指定の本文の embedding 応答を返す HTTP 接続を作る.
   *
   * @param body 応答本文
   * @return HTTP 接続のモック
   */
  private static HttpURLConnection okEmbeddingBody(final String body) {
    return status(200, null, body);
  }

  /**
   * ステータスと本文を指定した HTTP 接続を作る.
   *
   * @param code ステータス
   * @param errorBody エラー本文（null の場合はエラー本文を持たない）
   * @param okBody 成功時の本文（null の場合は空）
   * @return HTTP 接続のモック
   */
  private static HttpURLConnection status(
      final int code, final String errorBody, final String okBody) {
    return status(code, errorBody, okBody, new ByteArrayOutputStream());
  }

  /**
   * ステータスと本文と送信内容の受け口を指定した HTTP 接続を作る.
   *
   * @param code ステータス
   * @param errorBody エラー本文
   * @param okBody 成功時の本文
   * @param sent 送信内容を受け取るストリーム
   * @return HTTP 接続のモック
   */
  private static HttpURLConnection status(
      final int code,
      final String errorBody,
      final String okBody,
      final ByteArrayOutputStream sent) {
    HttpURLConnection conn = mock(HttpURLConnection.class);
    try {
      when(conn.getOutputStream()).thenReturn(sent);
      when(conn.getResponseCode()).thenReturn(code);
      when(conn.getInputStream()).thenReturn(stream(okBody != null ? okBody : ""));
      when(conn.getErrorStream()).thenReturn(errorBody == null ? null : stream(errorBody));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    return conn;
  }

  /**
   * 文字列を入力ストリームにする.
   *
   * @param text 文字列
   * @return 入力ストリーム
   */
  private static InputStream stream(final String text) {
    return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * 応答コードの取得で読み取りがタイムアウトする HTTP 接続を作る.
   *
   * @return 応答コードの取得で SocketTimeoutException を投げる HTTP 接続のモック
   */
  private static HttpURLConnection readTimingOut() {
    HttpURLConnection conn = mock(HttpURLConnection.class);
    try {
      when(conn.getOutputStream()).thenReturn(new ByteArrayOutputStream());
      when(conn.getResponseCode()).thenThrow(new SocketTimeoutException("Read timed out"));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    return conn;
  }

  @Nested
  class openDefault {

    @Nested
    class 正常系 {

      /**
       * URL を指定した場合に、通信を行わずに HTTP 接続を開くことを確かめる。 既定の接続は接続を開くだけで、通信は後から行うためである。
       *
       * @given 送信先が "http://127.0.0.1/embedding" の URL
       * @when openDefault を実行する
       * @then HttpURLConnection を返す
       */
      @Test
      void URLを指定する場合_HttpURLConnectionを返す() throws IOException {
        assertThat(OpenAI.openDefault("http://127.0.0.1/embedding"))
            .isInstanceOf(HttpURLConnection.class);
      }
    }

    @Nested
    class 異常系 {

      /**
       * URL の形式が不正な場合に例外を投げることを確かめる。 形式の誤った送信先へ接続を試みないためである。
       *
       * @given 送信先が "不正なURL" の文字列
       * @when openDefault を実行する
       * @then MalformedURLException を投げる
       */
      @Test
      void URLの形式が不正な場合_MalformedURLExceptionを投げる() {
        assertThatThrownBy(() -> OpenAI.openDefault("不正なURL"))
            .isInstanceOf(MalformedURLException.class);
      }
    }
  }
}
