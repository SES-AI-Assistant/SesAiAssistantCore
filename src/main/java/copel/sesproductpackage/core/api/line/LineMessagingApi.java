package copel.sesproductpackage.core.api.line;

import copel.sesproductpackage.core.util.Properties;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;

/**
 * 【フレームワーク部品】 LINE Messaging API で送信されたファイルを取得するクラス.
 *
 * <p>取得には期限を設ける。接続は 5 秒、要求は 15 秒、全体は 15 秒で打ち切る。 全体の期限は、非同期の送信と {@link CompletableFuture#get(long,
 * TimeUnit)} で守る。 期限を超えた場合は送信を cancel し、{@link IOException} を投げる。 ファイルは {@link
 * #MAX_FILE_SIZE_BYTES} を超えると取得しない（{@code ExternalFileLink} と同じ上限）。
 *
 * @author Copel Co., Ltd.
 */
@Slf4j
public class LineMessagingApi {
  // ================================
  // 定数
  // ================================
  /** 接続の確立を待つ時間. */
  static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

  /** 1回の要求の上限時間. */
  static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

  /** 全体の期限（ミリ秒）。送信を開始してから応答を受け取るまでの上限。 */
  static final long OVERALL_TIMEOUT_MILLIS = 15_000L;

  /**
   * 取得するファイルサイズの上限（バイト）: 20MB.
   *
   * <p>{@code ExternalFileLink} の上限と同じ値にする。Matcher と Register の取り込みで扱えるサイズに合わせている。
   */
  static final int MAX_FILE_SIZE_BYTES = 20 * 1024 * 1024;

  // ================================
  // フィールド定義
  // ================================
  /** LINEアクセストークン. */
  private final String channelAccessToken;

  /** 送信に使う HTTP クライアント。テストでは差し替える。 */
  private final HttpClient client;

  // ================================
  // コンストラクタ定義
  // ================================
  /**
   * コンストラクタ.
   *
   * @param channelAccessToken LINE のチャネルアクセストークン
   */
  public LineMessagingApi(final String channelAccessToken) {
    this(channelAccessToken, HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
  }

  /**
   * 送信に使う HTTP クライアントを指定して生成します（テスト用の差し替え口）.
   *
   * <p>実際の通信を行わずに、応答や遅延を再現するため、テストから HTTP クライアントを渡す。 本番では {@link #LineMessagingApi(String)} を使う。
   *
   * @param channelAccessToken LINE のチャネルアクセストークン
   * @param client 送信に使う HTTP クライアント
   */
  LineMessagingApi(final String channelAccessToken, final HttpClient client) {
    this.channelAccessToken = channelAccessToken;
    this.client = client;
  }

  // ================================
  // メソッド定義
  // ================================
  /**
   * 引数で指定したメッセージIDで送信されたファイルをbyte形式で取得する.
   *
   * <p>応答が 200 の場合だけ本文を返す。200 以外は警告ログを出して null を返す。 期限（接続 5 秒、要求 15 秒、全体 15 秒）を超えた場合と、20MB を超える場合は
   * {@link IOException} を投げる。
   *
   * @param messageId メッセージID.
   * @return ファイルのバイナリ値。200 以外の応答の場合は null
   * @throws IOException 入出力（ファイル・ストリーム）の操作に失敗した場合、期限を超えた場合、20MB を超える場合
   * @throws InterruptedException 待機中にスレッドが中断された場合
   */
  public byte[] getFile(final String messageId) throws IOException, InterruptedException {
    // ファイルダウンロード API のエンドポイントは、使う時点で Properties から読む
    String url = String.format(Properties.get("LINE_DONLOAD_FILE_API_ENDPOINT"), messageId);

    HttpRequest request =
        HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(REQUEST_TIMEOUT)
            .header("Authorization", "Bearer " + this.channelAccessToken)
            .GET()
            .build();

    CompletableFuture<HttpResponse<byte[]>> future =
        this.client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
    HttpResponse<byte[]> response;
    try {
      // 全体の期限は future.get で守る。HTTP クライアントの期限では全体を打ち切れないため
      response = future.get(OVERALL_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      // 期限を超えた送信は cancel して、以降の結果を受け取らない
      future.cancel(true);
      throw new IOException("LINE のファイル取得が全体の期限（15 秒）を超えたため中断しました", e);
    } catch (ExecutionException e) {
      // 接続・要求の期限超過（HttpTimeoutException）も、通信の失敗として IOException に包む
      throw new IOException("LINE のファイル取得に失敗しました", e.getCause());
    }

    if (response.statusCode() != HttpURLConnection.HTTP_OK) {
      log.warn(
          "【SesAiAssitantCore】LINE Messaging APIでのファイルダウンロード中にエラーが発生しました：{}",
          response.statusCode());
      return null;
    }

    byte[] body = response.body();
    if (body.length > MAX_FILE_SIZE_BYTES) {
      throw new IOException(
          "LINE のファイルが上限（" + MAX_FILE_SIZE_BYTES / 1024 / 1024 + "MB）を超えたためスキップします: " + messageId);
    }
    return body;
  }
}
