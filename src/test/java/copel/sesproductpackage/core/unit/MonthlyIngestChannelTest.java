package copel.sesproductpackage.core.unit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link MonthlyIngestChannel} の単体テスト。 */
class MonthlyIngestChannelTest {

  @Nested
  class getSortKeyValue {

    @Nested
    class 正常系 {

      /**
       * 区分ごとに列挙子名の文字列をソートキーとして返すことを確かめる。 既存データの EMAIL と LINE を読み直せるように、文字列を変えないためである。
       *
       * @given 区分の列挙子名が ValueSource の各値
       * @when getSortKeyValue を区分の列挙子で実行する
       * @then 列挙子名と同じ文字列を返す
       */
      @ParameterizedTest
      @ValueSource(strings = {"EMAIL", "LINE", "WEB"})
      void 区分の列挙子名の場合_列挙子名の文字列を返す(final String name) {
        assertThat(MonthlyIngestChannel.valueOf(name).getSortKeyValue()).isEqualTo(name);
      }
    }
  }
}
