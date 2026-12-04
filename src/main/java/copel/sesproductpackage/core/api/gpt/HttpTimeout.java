package copel.sesproductpackage.core.api.gpt;

import copel.sesproductpackage.core.unit.ProcessingDeadline;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.util.function.LongSupplier;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 外部 API への HTTP 通信の期限と、タイムアウトの設定.
 *
 * <p>応答が止まった呼び出しが Lambda のタイムアウトまで待ち続けないように、通信ごとに期限を作る。 期限は応答全体の上限であり、接続・読み取りの各時間とは別に管理する。
 * 読み取りのタイムアウトは「データが届かない時間」の上限、期限は「応答全体の時間」の上限である。 期限を超えると、再試行せず {@link SocketTimeoutException} にする。
 *
 * <p>OpenAI の呼び出しと Gemini Decision の呼び出しで、同じ値を使う。
 *
 * @author Copel Co., Ltd.
 */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class HttpTimeout {

  /** 本文を読むときに1回で受け取る最大のバイト数. */
  private static final int READ_BUFFER_BYTES = 8_192;

  /**
   * 期限の基準にする時計（ナノ秒）.
   *
   * <p>本番では {@link System#nanoTime()} を使う。 期限を超えた場合の確認をテストするため、テストだけが時間を進められるように差し替えられる。
   */
  static LongSupplier nanoClock = System::nanoTime;

  /**
   * 既定のタイムアウト（接続 5 秒、読み取り 60 秒、応答全体 25 秒）.
   *
   * <p>応答時間の実測がないため、暫定の値である。接続は TCP と TLS の確立だけなので、短くても足りる。 読み取りは、データが届くのを待つ時間の上限である。 応答全体は、Lambda
   * の Matcher（タイムアウト 90 秒）の中で 1 回の呼び出しが長く止まらないように 25 秒にした。
   */
  public static final HttpTimeout DEFAULT = new HttpTimeout(5_000, 60_000, 25_000);

  /** 接続の確立を待つ時間（ミリ秒）. */
  private final int connectMillis;

  /** 応答のデータが届くのを待つ時間の上限（ミリ秒）。応答全体の上限ではない。 */
  private final int readMillis;

  /** 応答全体の上限（ミリ秒）。通信の開始から、本文を読み終えるまでの時間。 */
  private final int totalMillis;

  /**
   * 通信の開始時点から、応答全体の期限を作ります.
   *
   * <p>期限の残り時間は、呼び出しのたびに {@link #nanoClock} から計算する。 通信ごとに1回作るため、再試行で呼び出しを繰り返すときは、それぞれの期限が別になる。
   *
   * @return 応答全体の期限
   */
  public ProcessingDeadline startDeadline() {
    final long startNanos = nanoClock.getAsLong();
    final int budgetMillis = this.totalMillis;
    return new ProcessingDeadline(
        () -> budgetMillis - (nanoClock.getAsLong() - startNanos) / 1_000_000L, 0L);
  }

  /**
   * 接続に、接続のタイムアウトを設定します.
   *
   * <p>接続の確立は期限より前に行うため、ここでは接続のタイムアウトだけを設定する。
   *
   * @param conn タイムアウトを設定する HTTP 接続
   * @return タイムアウトを設定した同じ HTTP 接続
   */
  public HttpURLConnection applyConnectTo(final HttpURLConnection conn) {
    conn.setConnectTimeout(this.connectMillis);
    return conn;
  }

  /**
   * 応答を読む前に、読み取りのタイムアウトを「残り時間」と「読み取りの上限」の小さい方に設定します.
   *
   * <p>残り時間が無い状態で 0 を設定すると、接続は無期限に待つことになる。 そのため残り時間が 0 以下なら、設定せずに {@link SocketTimeoutException}
   * を投げる。
   *
   * @param conn タイムアウトを設定する HTTP 接続
   * @param deadline 応答全体の期限
   * @return タイムアウトを設定した同じ HTTP 接続
   * @throws SocketTimeoutException 応答全体の期限を超えている場合
   */
  public HttpURLConnection applyReadTo(
      final HttpURLConnection conn, final ProcessingDeadline deadline)
      throws SocketTimeoutException {
    final long remaining = requireRemainingMillis(deadline);
    conn.setReadTimeout((int) Math.min(remaining, this.readMillis));
    return conn;
  }

  /**
   * 残り時間を返します。残り時間が無い場合は、期限超過の例外を投げます.
   *
   * <p>本文を1回読むたびに呼び、期限を超えていれば次の読み取りに進まないようにする。
   *
   * @param deadline 応答全体の期限
   * @return 残り時間（ミリ秒）。0 より大きい
   * @throws SocketTimeoutException 応答全体の期限を超えている場合
   */
  public long requireRemainingMillis(final ProcessingDeadline deadline)
      throws SocketTimeoutException {
    final long remaining = deadline.remainingMillis();
    if (remaining <= 0) {
      throw new SocketTimeoutException(
          "応答全体の期限（" + this.totalMillis / 1_000 + " 秒）を超えたため、読み取りを打ち切りました");
    }
    return remaining;
  }

  /**
   * 本文を、期限を確かめながら最後まで読みます.
   *
   * <p>1回の読み取りごとに期限を確かめる。 少しずつ届き続ける応答は、読み取りのタイムアウトでは打ち切られないため、ここで止める。
   *
   * @param in 応答本文の入力ストリーム
   * @param deadline 応答全体の期限
   * @return 読み取った本文のバイト列
   * @throws IOException 入出力の操作に失敗した場合、または期限を超えた場合
   */
  public byte[] readBody(final InputStream in, final ProcessingDeadline deadline)
      throws IOException {
    final ByteArrayOutputStream body = new ByteArrayOutputStream();
    final byte[] buffer = new byte[READ_BUFFER_BYTES];
    int count = in.read(buffer);
    while (count >= 0) {
      body.write(buffer, 0, count);
      requireRemainingMillis(deadline);
      count = in.read(buffer);
    }
    return body.toByteArray();
  }
}
