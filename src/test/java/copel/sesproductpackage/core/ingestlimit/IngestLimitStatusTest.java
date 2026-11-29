package copel.sesproductpackage.core.ingestlimit;

import static org.assertj.core.api.Assertions.assertThat;

import copel.sesproductpackage.core.unit.IngestLimitLevel;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link IngestLimitStatus} の単体テスト。 */
class IngestLimitStatusTest {

  @Nested
  class isStopped {

    @Nested
    class 正常系 {

      /**
       * 区分が停止の場合に、停止中と判定することを確かめる。 取込の入口は停止中の判定でメールや LINE の取込を止めるため、停止の判定は区分の STOPPED だけで行う。
       *
       * @given 区分が STOPPED、件数が 1000、上限が 1000
       * @when isStopped を実行する
       * @then trueを返す
       */
      @Test
      void 区分がSTOPPEDの場合_trueを返す() {
        IngestLimitStatus status = new IngestLimitStatus(IngestLimitLevel.STOPPED, 1000L, 1000L);

        assertThat(status.isStopped()).isTrue();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 区分が停止以外の場合に、停止中ではないと判定することを確かめる。 80パーセントと90パーセントは警告であり、取込は止めないためである。
       *
       * @given 区分が NONE、WARN80、WARN90 のいずれか
       * @when isStopped を実行する
       * @then falseを返す
       */
      @ParameterizedTest
      @ValueSource(strings = {"NONE", "WARN80", "WARN90"})
      void 区分が停止以外の場合_falseを返す(final String level) {
        IngestLimitStatus status =
            new IngestLimitStatus(IngestLimitLevel.valueOf(level), 800L, 1000L);

        assertThat(status.isStopped()).isFalse();
      }
    }
  }
}
