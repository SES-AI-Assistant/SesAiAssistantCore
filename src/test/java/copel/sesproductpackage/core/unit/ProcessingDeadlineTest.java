package copel.sesproductpackage.core.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.amazonaws.services.lambda.runtime.Context;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link ProcessingDeadline} の単体テスト。 */
class ProcessingDeadlineTest {

  @Nested
  class hasRoomForNext {

    @Nested
    class 正常系 {

      /**
       * 残り時間が必要な余裕より長い場合に、次の1件を始められると判定することを確かめる。 時間に余裕があるのに打ち切ると、登録できたはずの情報を取りこぼすからである。
       *
       * @given 残り時間が60000ミリ秒、必要な余裕が30000ミリ秒
       * @when hasRoomForNext を実行する
       * @then true を返す
       */
      @Test
      void 残り時間が余裕より長い場合_trueを返す() {
        ProcessingDeadline deadline = new ProcessingDeadline(() -> 60_000L, 30_000L);

        assertThat(deadline.hasRoomForNext()).isTrue();
      }

      /**
       * 残り時間が必要な余裕より短い場合に、次の1件を始められないと判定することを確かめる。
       * 始めてしまうとタイムアウトで強制終了され、メッセージが再配信されて同じ情報を登録し直すからである。
       *
       * @given 残り時間が29999ミリ秒、必要な余裕が30000ミリ秒
       * @when hasRoomForNext を実行する
       * @then false を返す
       */
      @Test
      void 残り時間が余裕より短い場合_falseを返す() {
        ProcessingDeadline deadline = new ProcessingDeadline(() -> 29_999L, 30_000L);

        assertThat(deadline.hasRoomForNext()).isFalse();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 残り時間が必要な余裕とちょうど同じ場合に、次の1件を始められると判定することを確かめる。
       * 余裕と同じ時間があれば1件を終えられる見込みで、境界を含めるかどうかで挙動が変わるからである。
       *
       * @given 残り時間が30000ミリ秒、必要な余裕が30000ミリ秒
       * @when hasRoomForNext を実行する
       * @then true を返す
       */
      @Test
      void 残り時間が余裕と同じ場合_trueを返す() {
        ProcessingDeadline deadline = new ProcessingDeadline(() -> 30_000L, 30_000L);

        assertThat(deadline.hasRoomForNext()).isTrue();
      }
    }
  }

  @Nested
  class remainingMillis {

    @Nested
    class 正常系 {

      /**
       * 取得元の残り時間をそのまま返すことを確かめる。 打ち切りのログに、判断した時点の残り時間を残すためである。
       *
       * @given 残り時間が12345ミリ秒
       * @when remainingMillis を実行する
       * @then 12345 を返す
       */
      @Test
      void 残り時間が12345ミリ秒の場合_12345を返す() {
        ProcessingDeadline deadline = new ProcessingDeadline(() -> 12_345L, 30_000L);

        assertThat(deadline.remainingMillis()).isEqualTo(12_345L);
      }
    }
  }

  @Nested
  class of {

    @Nested
    class 正常系 {

      /**
       * Lambda のコンテキストの残り時間を使い、既定の余裕で判定することを確かめる。 実行時は Lambda が残り時間を教えるため、コンテキストから作れる必要があるからである。
       *
       * @given コンテキストの残り時間が、既定の余裕より1ミリ秒長い、続けて1ミリ秒短い
       * @when of で作った判定の hasRoomForNext を実行する
       * @then 長いときは true、短いときは false を返す
       */
      @Test
      void コンテキストの残り時間が既定の余裕を挟んで変わる場合_余裕のあるときだけtrueを返す() {
        Context context = mock(Context.class);
        when(context.getRemainingTimeInMillis())
            .thenReturn((int) ProcessingDeadline.DEFAULT_MARGIN_MILLIS + 1)
            .thenReturn((int) ProcessingDeadline.DEFAULT_MARGIN_MILLIS - 1);
        ProcessingDeadline deadline = ProcessingDeadline.of(context);

        assertThat(deadline.hasRoomForNext()).isTrue();
        assertThat(deadline.hasRoomForNext()).isFalse();
      }
    }
  }
}
