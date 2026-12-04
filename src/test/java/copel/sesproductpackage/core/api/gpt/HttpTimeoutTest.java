package copel.sesproductpackage.core.api.gpt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import copel.sesproductpackage.core.unit.ProcessingDeadline;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link HttpTimeout} の単体テスト。 */
class HttpTimeoutTest {

  /** 差し替える前の時計。後始末で元に戻すために保存する。 */
  private LongSupplier originalClock;

  /** テストが進める時計の現在値（ナノ秒）. */
  private static final AtomicLong NOW_NANOS = new AtomicLong();

  /** 1ミリ秒をナノ秒に直す値. */
  private static final long NANOS_PER_MILLI = 1_000_000L;

  /** 1バイトずつ届くたびに進める時間（ミリ秒）。届き続ける応答の再現に使う。 */
  private static final long TRICKLE_STEP_MILLIS = 10_000L;

  @BeforeEach
  void 時計を差し替える() {
    originalClock = HttpTimeout.nanoClock;
    NOW_NANOS.set(0L);
    HttpTimeout.nanoClock = NOW_NANOS::get;
  }

  @AfterEach
  void 時計を元に戻す() {
    HttpTimeout.nanoClock = originalClock;
  }

  @Nested
  class startDeadline {

    @Nested
    class 正常系 {

      /**
       * 期限を作った直後の残り時間が応答全体の上限の25秒であることを確かめる。 応答全体が長く止まると Lambda の上限まで待つため、既定の上限で打ち切る仕様である。
       *
       * @given 時計が開始時点の0ミリ秒のまま
       * @when DEFAULT の startDeadline で作った期限の残り時間を取得する
       * @then 25000 を返す
       */
      @Test
      void 既定の期限を作った直後の場合_25000を返す() {
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();

        assertThat(deadline.remainingMillis()).isEqualTo(25_000L);
      }

      /**
       * 期限を作ってから時間が過ぎた分だけ、残り時間が減ることを確かめる。 通信の途中で過ぎた時間を、残りの期限から引いて判断するためである。
       *
       * @given 期限を作った後に時計が10000ミリ秒進む
       * @when DEFAULT の startDeadline で作った期限の残り時間を取得する
       * @then 15000 を返す
       */
      @Test
      void 開始から10000ミリ秒経過した場合_15000を返す() {
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        NOW_NANOS.addAndGet(10_000L * NANOS_PER_MILLI);

        assertThat(deadline.remainingMillis()).isEqualTo(15_000L);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 開始から応答全体の上限ちょうど時間が過ぎた場合に、残り時間が0になることを確かめる。 0 になった時点で、次の読み取りに進ませないためである。
       *
       * @given 期限を作った後に時計が25000ミリ秒進む
       * @when DEFAULT の startDeadline で作った期限の残り時間を取得する
       * @then 0 を返す
       */
      @Test
      void 開始から25000ミリ秒経過した場合_0を返す() {
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        NOW_NANOS.addAndGet(25_000L * NANOS_PER_MILLI);

        assertThat(deadline.remainingMillis()).isEqualTo(0L);
      }
    }
  }

  @Nested
  class applyConnectTo {

    @Nested
    class 正常系 {

      /**
       * 既定の接続のタイムアウトを接続に設定し、同じ接続を返すことを確かめる。 接続の確立で止まった呼び出しを5秒で打ち切る仕様を守るためである。
       *
       * @given HTTP 接続のモックがある
       * @when DEFAULT の applyConnectTo を接続で実行する
       * @then 接続のタイムアウトに 5000 を設定し、同じ接続を返す
       */
      @Test
      void 既定の接続の場合_接続のタイムアウトを5000ミリ秒に設定した接続を返す() {
        HttpURLConnection conn = mock(HttpURLConnection.class);

        HttpURLConnection result = HttpTimeout.DEFAULT.applyConnectTo(conn);

        verify(conn).setConnectTimeout(5_000);
        assertThat(result).isSameAs(conn);
      }
    }
  }

  @Nested
  class applyReadTo {

    @Nested
    class 正常系 {

      /**
       * 残り時間が読み取りの上限より短い場合に、読み取りのタイムアウトを残り時間に合わせることを確かめる。 残りの期限を超えて待つと、応答全体の期限を守れないためである。
       *
       * @given 期限を作った後に時計が15000ミリ秒進み、残り時間が10000ミリ秒
       * @when DEFAULT の applyReadTo を接続と期限で実行する
       * @then 読み取りのタイムアウトに 10000 を設定した同じ接続を返す
       */
      @Test
      void 残り時間が10000ミリ秒の場合_読み取りのタイムアウトを10000ミリ秒に設定した接続を返す() throws Exception {
        HttpURLConnection conn = mock(HttpURLConnection.class);
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        NOW_NANOS.addAndGet(15_000L * NANOS_PER_MILLI);

        HttpURLConnection result = HttpTimeout.DEFAULT.applyReadTo(conn, deadline);

        verify(conn).setReadTimeout(10_000);
        assertThat(result).isSameAs(conn);
      }
    }

    @Nested
    class 異常系 {

      /**
       * 応答全体の期限を超えている場合に、読み取りを始めずに例外を投げることを確かめる。 残り時間の0を読み取りのタイムアウトに設定すると、無期限に待ってしまうためである。
       *
       * @given 期限を作った後に時計が25000ミリ秒進み、残り時間が0ミリ秒
       * @when DEFAULT の applyReadTo を接続と期限で実行する
       * @then SocketTimeoutException を投げ、読み取りのタイムアウトを設定しない
       */
      @Test
      void 残り時間が0ミリ秒の場合_SocketTimeoutExceptionを投げる() {
        HttpURLConnection conn = mock(HttpURLConnection.class);
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        NOW_NANOS.addAndGet(25_000L * NANOS_PER_MILLI);

        assertThatThrownBy(() -> HttpTimeout.DEFAULT.applyReadTo(conn, deadline))
            .isInstanceOf(SocketTimeoutException.class);

        verify(conn, never()).setReadTimeout(anyInt());
      }
    }
  }

  @Nested
  class requireRemainingMillis {

    @Nested
    class 正常系 {

      /**
       * 期限が残っている場合に、残り時間をそのまま返すことを確かめる。 本文を読む前に、続けて読んでよいかを判断するために使うためである。
       *
       * @given 期限を作った後に時計が20000ミリ秒進み、残り時間が5000ミリ秒
       * @when DEFAULT の requireRemainingMillis を期限で実行する
       * @then 5000 を返す
       */
      @Test
      void 残り時間が5000ミリ秒の場合_5000を返す() throws Exception {
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        NOW_NANOS.addAndGet(20_000L * NANOS_PER_MILLI);

        assertThat(HttpTimeout.DEFAULT.requireRemainingMillis(deadline)).isEqualTo(5_000L);
      }
    }

    @Nested
    class 異常系 {

      /**
       * 応答全体の期限を超えた場合に、期限超過の例外を投げることを確かめる。 期限を超えた応答を読み続けると、Lambda の上限まで待つことになるためである。
       *
       * @given 期限を作った後に時計が25001ミリ秒進み、残り時間が-1ミリ秒
       * @when DEFAULT の requireRemainingMillis を期限で実行する
       * @then SocketTimeoutException を投げる
       */
      @Test
      void 期限を超えた場合_SocketTimeoutExceptionを投げる() {
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        NOW_NANOS.addAndGet(25_001L * NANOS_PER_MILLI);

        assertThatThrownBy(() -> HttpTimeout.DEFAULT.requireRemainingMillis(deadline))
            .isInstanceOf(SocketTimeoutException.class);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 残り時間がちょうど0になった場合に、期限超過の例外を投げることを確かめる。 0 ミリ秒の残りでは読み取りを始めても、すぐに期限を超えるためである。
       *
       * @given 期限を作った後に時計が25000ミリ秒進み、残り時間が0ミリ秒
       * @when DEFAULT の requireRemainingMillis を期限で実行する
       * @then SocketTimeoutException を投げる
       */
      @Test
      void 残り時間がちょうど0の場合_SocketTimeoutExceptionを投げる() {
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        NOW_NANOS.addAndGet(25_000L * NANOS_PER_MILLI);

        assertThatThrownBy(() -> HttpTimeout.DEFAULT.requireRemainingMillis(deadline))
            .isInstanceOf(SocketTimeoutException.class);
      }
    }
  }

  @Nested
  class readBody {

    @Nested
    class 正常系 {

      /**
       * 期限内に本文が届いた場合に、届いたバイト列を全て返すことを確かめる。 応答が上限内に完了した場合は、従来どおり本文を取りこぼさないためである。
       *
       * @given 本文が "abc" の入力ストリームがあり、時計が進まない
       * @when DEFAULT の readBody を期限で実行する
       * @then "abc" のバイト列を返す
       */
      @Test
      void 本文が期限内に届く場合_届いた本文のバイト列を返す() throws Exception {
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        InputStream in = new ByteArrayInputStream("abc".getBytes(StandardCharsets.UTF_8));

        assertThat(HttpTimeout.DEFAULT.readBody(in, deadline))
            .isEqualTo("abc".getBytes(StandardCharsets.UTF_8));
      }
    }

    @Nested
    class 異常系 {

      /**
       * 本文が少しずつ届き続けて期限を超えた場合に、期限超過の例外を投げることを確かめる。 読み取りのタイムアウトは届き続ける応答を止めないため、ここで打ち切る必要があるためである。
       *
       * @given 本文が "abcdef" で、1バイト届くたびに時計が10000ミリ秒進む
       * @when DEFAULT の readBody を期限で実行する
       * @then SocketTimeoutException を投げる
       */
      @Test
      void 本文が少しずつ届いて期限を超える場合_SocketTimeoutExceptionを投げる() {
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        InputStream in = trickling("abcdef");

        assertThatThrownBy(() -> HttpTimeout.DEFAULT.readBody(in, deadline))
            .isInstanceOf(SocketTimeoutException.class);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 本文が空の場合に、空のバイト列を返すことを確かめる。 本文が無い応答でも、読み取りを例外にせずに終えるためである。
       *
       * @given 本文が空の入力ストリームがあり、時計が進まない
       * @when DEFAULT の readBody を期限で実行する
       * @then 空のバイト列を返す
       */
      @Test
      void 本文が空の場合_空のバイト列を返す() throws Exception {
        ProcessingDeadline deadline = HttpTimeout.DEFAULT.startDeadline();
        InputStream in = new ByteArrayInputStream(new byte[0]);

        assertThat(HttpTimeout.DEFAULT.readBody(in, deadline)).isEmpty();
      }
    }
  }

  /**
   * 1バイト届くたびに時計を進める入力ストリームを作る.
   *
   * <p>届き続ける応答を、テストの中で時間が過ぎる形で再現するために使う。
   *
   * @param text 届かせる本文
   * @return 1バイトずつ返し、返すたびに時計を進める入力ストリーム
   */
  private static InputStream trickling(final String text) {
    final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    return new InputStream() {
      /** 次に返すバイトの位置. */
      private int index;

      @Override
      public int read() throws IOException {
        throw new IOException("1バイト読みはテストでは使わない");
      }

      @Override
      public int read(final byte[] buffer, final int offset, final int length) {
        if (index >= bytes.length) {
          return -1;
        }
        NOW_NANOS.addAndGet(TRICKLE_STEP_MILLIS * NANOS_PER_MILLI);
        buffer[offset] = bytes[index];
        index++;
        return 1;
      }
    };
  }
}
