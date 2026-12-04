package copel.sesproductpackage.core.api.gpt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import copel.sesproductpackage.core.unit.ProcessingDeadline;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link ApiRetryHelper} の単体テスト。 */
class ApiRetryHelperTest {

  @Nested
  class executeWithRetry_RetryableCall_ProcessingDeadline {

    @Nested
    class 正常系 {

      /**
       * 期限内に待てる場合は、待ってから2回目の呼び出しで結果を返すことを確かめる。 レート制限の一時的な失敗を、期限内の再試行で回復させるためである。
       *
       * @given 残り時間が25000ミリ秒の期限があり、1回目の呼び出しが429を投げ、2回目が "OK" を返す
       * @when executeWithRetry を呼び出し関数と期限付きで実行する
       * @then "OK" を返し、呼び出し回数が2回である
       */
      @Test
      void ステータス429の後に期限内で成功する場合_2回目の結果を返す() {
        AtomicInteger calls = new AtomicInteger();
        ProcessingDeadline deadline = new ProcessingDeadline(() -> 25_000L, 0L);

        String result =
            ApiRetryHelper.executeWithRetry(
                () -> {
                  if (calls.incrementAndGet() == 1) {
                    throw new ApiRetryHelper.HttpStatusException(429, "429 Too Many Requests");
                  }
                  return "OK";
                },
                deadline);

        assertThat(result).isEqualTo("OK");
        assertThat(calls).hasValue(2);
      }
    }

    @Nested
    class 異常系 {

      /**
       * 期限が尽きるまで429が続く場合に、期限内で再試行を打ち切って最後の例外を投げることを確かめる。 期限を超えて再試行すると、応答全体の上限を超えて Lambda
       * の時間を使い切るためである。
       *
       * @given 呼び出しごとに20000ミリ秒経過し、期限は25000ミリ秒、呼び出しは毎回429を投げる
       * @when executeWithRetry を呼び出し関数と期限付きで実行する
       * @then 429 の最後の例外を投げ、呼び出し回数が2回である
       */
      @Test
      void 期限が尽きるまで429が続く場合_最後の例外を投げる() {
        AtomicLong elapsedMillis = new AtomicLong();
        ProcessingDeadline deadline =
            new ProcessingDeadline(() -> 25_000L - elapsedMillis.get(), 0L);
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(
                () ->
                    ApiRetryHelper.executeWithRetry(
                        () -> {
                          calls.incrementAndGet();
                          elapsedMillis.addAndGet(20_000L);
                          throw new ApiRetryHelper.HttpStatusException(
                              429, "429 Too Many Requests");
                        },
                        deadline))
            .isInstanceOf(ApiRetryHelper.HttpStatusException.class)
            .hasMessage("429 Too Many Requests");
        assertThat(calls).hasValue(2);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 残り時間が待ちの時間とちょうど同じ場合に、待たずに最後の例外を投げることを確かめる。 待った直後に期限を超えるため、境界の値でも待って再試行しない仕様を守る。
       *
       * @given 残り時間が500ミリ秒で固定され、1回目の呼び出しが429を投げる
       * @when executeWithRetry を呼び出し関数と期限付きで実行する
       * @then 429 の最後の例外を投げ、呼び出し回数が1回である
       */
      @Test
      void 残り時間が待ちの時間とちょうど同じ場合_最後の例外を投げる() {
        AtomicInteger calls = new AtomicInteger();
        ProcessingDeadline deadline = new ProcessingDeadline(() -> 500L, 0L);

        assertThatThrownBy(
                () ->
                    ApiRetryHelper.executeWithRetry(
                        () -> {
                          calls.incrementAndGet();
                          throw new ApiRetryHelper.HttpStatusException(
                              429, "429 Too Many Requests");
                        },
                        deadline))
            .isInstanceOf(ApiRetryHelper.HttpStatusException.class);
        assertThat(calls).hasValue(1);
      }

      /**
       * 残り時間が待ちの時間より短い場合に、待たずに最後の例外を投げることを確かめる。 期限を超えてから再試行すると、応答全体の上限を守れないためである。
       *
       * @given 残り時間が499ミリ秒で固定され、1回目の呼び出しが429を投げる
       * @when executeWithRetry を呼び出し関数と期限付きで実行する
       * @then 429 の最後の例外を投げ、呼び出し回数が1回である
       */
      @Test
      void 残り時間が待ちの時間より短い場合_最後の例外を投げる() {
        AtomicInteger calls = new AtomicInteger();
        ProcessingDeadline deadline = new ProcessingDeadline(() -> 499L, 0L);

        assertThatThrownBy(
                () ->
                    ApiRetryHelper.executeWithRetry(
                        () -> {
                          calls.incrementAndGet();
                          throw new ApiRetryHelper.HttpStatusException(
                              429, "429 Too Many Requests");
                        },
                        deadline))
            .isInstanceOf(ApiRetryHelper.HttpStatusException.class);
        assertThat(calls).hasValue(1);
      }
    }
  }

  @Nested
  class executeWithRetry_RetryableCall {

    @Nested
    class 正常系 {

      /**
       * 初回の呼び出しが成功した場合に結果を返すことを確かめる。 成功した呼び出しを繰り返すと外部 API の利用量が無駄に増えるため、初回で戻すことを守る。
       *
       * @given 呼び出しが "OK" を返す
       * @when executeWithRetry を呼び出し関数付きで実行する
       * @then "OK" を返し、呼び出し回数が1回である
       */
      @Test
      void 初回の呼び出しが成功した場合_結果を返す() {
        AtomicInteger calls = new AtomicInteger();

        String result =
            ApiRetryHelper.executeWithRetry(
                () -> {
                  calls.incrementAndGet();
                  return "OK";
                });

        assertThat(result).isEqualTo("OK");
        assertThat(calls).hasValue(1);
      }

      /**
       * 503 が1回発生した後の呼び出しが成功した場合に、2回目の結果を返すことを確かめる。 一時的な過負荷では再試行で成功させ、処理を止めないことを守る。
       *
       * @given 1回目の呼び出しが 503 を含む例外を投げ、2回目の呼び出しが "OK" を返す
       * @when executeWithRetry を呼び出し関数付きで実行する
       * @then "OK" を返し、呼び出し回数が2回である
       */
      @Test
      void ステータス503が1回発生した後に成功する場合_2回目の結果を返す() {
        AtomicInteger calls = new AtomicInteger();

        String result =
            ApiRetryHelper.executeWithRetry(
                () -> {
                  if (calls.incrementAndGet() == 1) {
                    throw new ApiRetryHelper.HttpStatusException(503, "503 Service Unavailable");
                  }
                  return "OK";
                });

        assertThat(result).isEqualTo("OK");
        assertThat(calls).hasValue(2);
      }

      /**
       * 429 が1回発生した後の呼び出しが成功した場合に、2回目の結果を返すことを確かめる。 レート制限も再試行の対象であり、503 と同じ扱いにすることを守る。
       *
       * @given 1回目の呼び出しが 429 を含む例外を投げ、2回目の呼び出しが "OK" を返す
       * @when executeWithRetry を呼び出し関数付きで実行する
       * @then "OK" を返し、呼び出し回数が2回である
       */
      @Test
      void ステータス429が1回発生した後に成功する場合_2回目の結果を返す() {
        AtomicInteger calls = new AtomicInteger();

        String result =
            ApiRetryHelper.executeWithRetry(
                () -> {
                  if (calls.incrementAndGet() == 1) {
                    throw new ApiRetryHelper.HttpStatusException(429, "429 Too Many Requests");
                  }
                  return "OK";
                });

        assertThat(result).isEqualTo("OK");
        assertThat(calls).hasValue(2);
      }
    }

    @Nested
    class 異常系 {

      /**
       * 再試行の対象外の例外は再試行せずに、そのまま投げることを確かめる。 4xx 系の誤ったリクエストは同じ内容で再送しても成功しないため、即座に失敗させることを守る。
       *
       * @given 呼び出しが 400 を含む例外を投げる
       * @when executeWithRetry を呼び出し関数付きで実行する
       * @then 同じ例外を投げ、呼び出し回数が1回である
       */
      @Test
      void 再試行の対象外の例外が発生した場合_再試行せずに例外を投げる() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(
                () ->
                    ApiRetryHelper.executeWithRetry(
                        () -> {
                          calls.incrementAndGet();
                          throw new RuntimeException("400 Bad Request");
                        }))
            .isInstanceOf(RuntimeException.class)
            .hasMessage("400 Bad Request");
        assertThat(calls).hasValue(1);
      }

      /**
       * メッセージを持たない例外は再試行の対象外として、そのまま投げることを確かめる。 メッセージの判定で NullPointerException
       * が起きると本来の例外が隠れるので、null を許容する仕様を守る。
       *
       * @given 呼び出しが メッセージを持たない RuntimeException を投げる
       * @when executeWithRetry を呼び出し関数付きで実行する
       * @then 同じ例外を投げ、呼び出し回数が1回である
       */
      @Test
      void メッセージがnullの例外が発生した場合_再試行せずに例外を投げる() {
        AtomicInteger calls = new AtomicInteger();
        RuntimeException cause = new RuntimeException((String) null);

        assertThatThrownBy(
                () ->
                    ApiRetryHelper.executeWithRetry(
                        () -> {
                          calls.incrementAndGet();
                          throw cause;
                        }))
            .isSameAs(cause);
        assertThat(calls).hasValue(1);
      }

      /**
       * 503 が最大回数まで続いた場合に、最後の例外を投げることを確かめる。 再試行を無限に続けると Lambda の実行時間を超えるため、上限で打ち切ることを守る。
       *
       * @given 呼び出しが毎回 503 を含む例外を投げる
       * @when executeWithRetry を呼び出し関数付きで実行する
       * @then 最後の例外を投げ、呼び出し回数が3回である
       */
      @Test
      void ステータス503が最大回数まで続いた場合_最後の例外を投げる() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(
                () ->
                    ApiRetryHelper.executeWithRetry(
                        () -> {
                          calls.incrementAndGet();
                          throw new ApiRetryHelper.HttpStatusException(
                              503, "503 Service Unavailable");
                        }))
            .isInstanceOf(RuntimeException.class)
            .hasMessage("503 Service Unavailable");
        assertThat(calls).hasValue(3);
      }

      /**
       * 429 が最大回数まで続いた場合に、最後の例外を投げることを確かめる。 レート制限が続く間も再試行を上限で打ち切る仕様は、既存の呼び出し元の挙動を変えないためである。
       *
       * @given 呼び出しが毎回 429 を含む例外を投げる
       * @when executeWithRetry を呼び出し関数付きで実行する
       * @then 最後の例外を投げ、呼び出し回数が3回である
       */
      @Test
      void ステータス429が最大回数まで続いた場合_最後の例外を投げる() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(
                () ->
                    ApiRetryHelper.executeWithRetry(
                        () -> {
                          calls.incrementAndGet();
                          throw new ApiRetryHelper.HttpStatusException(
                              429, "429 Too Many Requests");
                        }))
            .isInstanceOf(RuntimeException.class)
            .hasMessage("429 Too Many Requests");
        assertThat(calls).hasValue(3);
      }

      /**
       * 待機中にスレッドが中断された場合に、例外を投げて割り込み状態を保持することを確かめる。 中断を握りつぶすと停止要求が呼び出し元に伝わらないので、割り込み状態を保持する仕様を守る。
       *
       * @given 呼び出しが割り込み状態を設定したうえで 503 を含む例外を投げる
       * @when executeWithRetry を呼び出し関数付きで実行する
       * @then API リトライ中に割り込まれたことを示す例外を投げ、スレッドの割り込み状態が true である
       */
      @Test
      void 待機中にスレッドが割り込まれた場合_割り込み状態を保持して例外を投げる() {
        try {
          assertThatThrownBy(
                  () ->
                      ApiRetryHelper.executeWithRetry(
                          () -> {
                            Thread.currentThread().interrupt();
                            throw new ApiRetryHelper.HttpStatusException(
                                503, "503 Service Unavailable");
                          }))
              .isInstanceOf(RuntimeException.class)
              .hasMessage("API リトライ中に割り込まれました")
              .hasCauseInstanceOf(InterruptedException.class);
          assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
          // 後続のテストに割り込み状態を残さないように解除する
          Thread.interrupted();
        }
      }

      /**
       * 状態コードを持たない例外は、メッセージに 503 を含んでいても再試行せずに投げることを確かめる。 再試行の判定を状態コードだけで行い、文字列の偶然の一致で再送しないことを守る。
       *
       * @given 呼び出しがメッセージに 503 を含む RuntimeException を投げる
       * @when executeWithRetry を呼び出し関数付きで実行する
       * @then 同じ例外を投げ、呼び出し回数が1回である
       */
      @Test
      void 状態コードを持たない例外の場合_メッセージに503を含んでも再試行せずに例外を投げる() {
        AtomicInteger calls = new AtomicInteger();
        RuntimeException failure = new RuntimeException("503 Service Unavailable");

        assertThatThrownBy(
                () ->
                    ApiRetryHelper.executeWithRetry(
                        () -> {
                          calls.incrementAndGet();
                          throw failure;
                        }))
            .isSameAs(failure);
        assertThat(calls).hasValue(1);
      }
    }
  }
}
