package copel.sesproductpackage.core.api.line;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import copel.sesproductpackage.tools.testsupport.config.TestProperty;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** {@link LineMessagingApi} の単体テスト。 */
@TestProperty(
    key = "LINE_DONLOAD_FILE_API_ENDPOINT",
    value = "https://api-data.line.example/v2/bot/message/%s/content")
class LineMessagingApiTest {

  /** 上限ちょうどのファイルサイズ（バイト）。ExternalFileLink と同じ20MB。 */
  private static final int LIMIT_BYTES = 20 * 1024 * 1024;

  @Nested
  class コンストラクタ_String {

    @Nested
    class 正常系 {

      /**
       * チャネルアクセストークンを指定した場合に、ファイルの取得に使うインスタンスを作ることを確かめる。 取得の認証にトークンを使うため、生成時点で例外にならないことを守る。
       *
       * @given チャネルアクセストークン "token" がある
       * @when LineMessagingApi を生成する
       * @then LineMessagingApi のインスタンスを返す
       */
      @Test
      void トークンを指定した場合_インスタンスを返す() {
        assertThat(new LineMessagingApi("token")).isNotNull();
      }
    }
  }

  @Nested
  class コンストラクタ_String_HttpClient {

    @Nested
    class 正常系 {

      /**
       * 送信に使う HTTP クライアントを差し替えた場合に、そのクライアントで取得できることを確かめる。 実際の通信を行わずに、応答や遅延を再現するための差し替え口だからである。
       *
       * @given チャネルアクセストークン "token" と、応答を返す HTTP クライアントがある
       * @when 差し替えた HTTP クライアントで getFile をメッセージIDで呼び出す
       * @then 差し替えた HTTP クライアントの応答の本文を返す
       */
      @Test
      void 差し替えの_HttpClientを指定した場合_そのクライアントで取得した本文を返す() throws Exception {
        HttpClient client =
            clientWith(CompletableFuture.completedFuture(response(200, new byte[] {7})));

        assertThat(new LineMessagingApi("token", client).getFile("m1")).containsExactly(7);
      }
    }
  }

  @Nested
  class getFile {

    @Nested
    class 正常系 {

      /**
       * 応答が200の場合に、ファイルの本文を返すことを確かめる。 受信したファイルを後続の登録処理で使うため、本文を返すとともに、送信先 URI と Bearer
       * の認証で取得していることを守る。
       *
       * @given 送信の応答が200で、本文が3バイトで、トークンが token である
       * @when getFile をメッセージIDで呼び出す
       * @then 本文の3バイトを返し、送信先 URI と Bearer の認証ヘッダーを使う
       */
      @Test
      void 応答が200の場合_本文を返す() throws Exception {
        HttpClient client =
            clientWith(CompletableFuture.completedFuture(response(200, new byte[] {1, 2, 3})));

        assertThat(new LineMessagingApi("token", client).getFile("m1")).containsExactly(1, 2, 3);

        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).sendAsync(captor.capture(), any());
        assertThat(captor.getValue().uri().toString())
            .isEqualTo("https://api-data.line.example/v2/bot/message/m1/content");
        assertThat(captor.getValue().headers().firstValue("Authorization"))
            .contains("Bearer token");
      }
    }

    @Nested
    class 異常系 {

      /**
       * 通信が失敗した場合に、入出力の例外を投げることを確かめる。 通信の失敗を黙って握りつぶさず、呼び出し元に伝えることを守る。
       *
       * @given 送信が IOException で失敗する
       * @when getFile をメッセージIDで呼び出す
       * @then 原因の IOException を持つ IOException を投げる
       */
      @Test
      void 通信が失敗する場合_IOExceptionを投げる() throws Exception {
        HttpClient client = clientWith(CompletableFuture.failedFuture(new IOException("接続失敗")));

        assertThatThrownBy(() -> new LineMessagingApi("token", client).getFile("m1"))
            .isInstanceOf(IOException.class)
            .hasCauseInstanceOf(IOException.class);
      }

      /**
       * 接続または要求の期限を超えた場合に、入出力の例外を投げることを確かめる。 HTTP クライアントの期限で止まった取得を、取得失敗として呼び出し元に伝えるためである。
       *
       * @given 送信が HttpTimeoutException で失敗する
       * @when getFile をメッセージIDで呼び出す
       * @then HttpTimeoutException を原因に持つ IOException を投げる
       */
      @Test
      void 接続または要求の期限を超える場合_IOExceptionを投げる() throws Exception {
        HttpClient client =
            clientWith(
                CompletableFuture.failedFuture(new HttpTimeoutException("request timed out")));

        assertThatThrownBy(() -> new LineMessagingApi("token", client).getFile("m1"))
            .isInstanceOf(IOException.class)
            .hasCauseInstanceOf(HttpTimeoutException.class);
      }

      /**
       * 全体の期限を超えて応答が届かない場合に、送信を取り消して入出力の例外を投げることを確かめる。 応答が来ない取得を待ち続けると Lambda
       * の上限まで止まるため、15秒で打ち切る仕様である。
       *
       * @given 送信の future が期限まで完了せず、待ちが TimeoutException で終わる
       * @when getFile をメッセージIDで呼び出す
       * @then 15000ミリ秒の待ちで future を取り消し、IOException を投げる
       */
      @Test
      void 全体の期限を超える場合_IOExceptionを投げる() throws Exception {
        @SuppressWarnings("unchecked")
        CompletableFuture<HttpResponse<byte[]>> future = mock(CompletableFuture.class);
        when(future.get(anyLong(), any(TimeUnit.class))).thenThrow(new TimeoutException());
        HttpClient client = clientWith(future);

        assertThatThrownBy(() -> new LineMessagingApi("token", client).getFile("m1"))
            .isInstanceOf(IOException.class);

        verify(future).get(15_000L, TimeUnit.MILLISECONDS);
        verify(future).cancel(true);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 応答が200以外の場合に、null を返すことを確かめる。 取得できないファイルを空の本文として扱うと、誤った登録になることを守る。
       *
       * @given 送信の応答が404である
       * @when getFile をメッセージIDで呼び出す
       * @then null を返す
       */
      @Test
      void 応答が200以外の場合_nullを返す() throws Exception {
        HttpClient client = clientWith(CompletableFuture.completedFuture(response(404, null)));

        assertThat(new LineMessagingApi("token", client).getFile("m1")).isNull();
      }

      /**
       * 本文がちょうど20MBの場合に、本文を返すことを確かめる。 上限と同じサイズは取り込める仕様であり、上限の判定を含めるかどうかで挙動が変わるためである。
       *
       * @given 送信の応答が200で、本文が20MBちょうどである
       * @when getFile をメッセージIDで呼び出す
       * @then 20MBの本文を返す
       */
      @Test
      void 本文が20MBちょうどの場合_本文を返す() throws Exception {
        byte[] body = new byte[LIMIT_BYTES];
        HttpClient client = clientWith(CompletableFuture.completedFuture(response(200, body)));

        assertThat(new LineMessagingApi("token", client).getFile("m1")).hasSize(LIMIT_BYTES);
      }

      /**
       * 本文が20MBより1バイト大きい場合に、入出力の例外を投げることを確かめる。 上限を超えるファイルは扱わないと決めているため、取り込みを止める仕様を守る。
       *
       * @given 送信の応答が200で、本文が20MBより1バイト大きい
       * @when getFile をメッセージIDで呼び出す
       * @then IOException を投げる
       */
      @Test
      void 本文が20MBより1バイト大きい場合_IOExceptionを投げる() throws Exception {
        byte[] body = new byte[LIMIT_BYTES + 1];
        HttpClient client = clientWith(CompletableFuture.completedFuture(response(200, body)));

        assertThatThrownBy(() -> new LineMessagingApi("token", client).getFile("m1"))
            .isInstanceOf(IOException.class);
      }
    }
  }

  /**
   * 指定の未完了・完了済みの送信を返す HttpClient のモックを作る.
   *
   * @param future 送信の結果
   * @return HttpClient のモック
   */
  private static HttpClient clientWith(final CompletableFuture<HttpResponse<byte[]>> future) {
    HttpClient client = mock(HttpClient.class);
    doReturn(future).when(client).sendAsync(any(HttpRequest.class), any());
    return client;
  }

  /**
   * 本文付きの応答を作る.
   *
   * @param status ステータス
   * @param body 本文
   * @return 応答
   */
  @SuppressWarnings("unchecked")
  private static HttpResponse<byte[]> response(final int status, final byte[] body) {
    HttpResponse<byte[]> response = mock(HttpResponse.class);
    when(response.statusCode()).thenReturn(status);
    when(response.body()).thenReturn(body);
    return response;
  }
}
