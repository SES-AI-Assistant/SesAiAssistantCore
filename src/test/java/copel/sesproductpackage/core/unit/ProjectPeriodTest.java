package copel.sesproductpackage.core.unit;

import static org.assertj.core.api.Assertions.assertThat;

import copel.sesproductpackage.tools.testsupport.clock.FixedClock;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link ProjectPeriod} の単体テスト。 */
class ProjectPeriodTest {

  @Nested
  class of_String_String {

    @Nested
    class 正常系 {

      /**
       * 開始と終了が有効な年月の場合に、案件期間を作ることを確かめる。 案件の期間を月数に変換して集計するための前提である。
       *
       * @given 開始年月が "2023年4月"、終了年月が "2023年6月"
       * @when of を実行する
       * @then 3か月の案件期間を返す
       */
      @Test
      void 開始と終了が有効な年月の場合_3か月の案件期間を返す() {
        ProjectPeriod period = ProjectPeriod.of("2023年4月", "2023年6月").orElseThrow();

        assertThat(period.months()).isEqualTo(3);
        assertThat(period.start().toJapaneseFormat()).isEqualTo("2023年4月");
        assertThat(period.end().toJapaneseFormat()).isEqualTo("2023年6月");
      }

      /**
       * 日を含む年月日形式の場合に、日を切り捨てて案件期間を作ることを確かめる。 日付表記の案件も年月単位で月数を集計するためである。
       *
       * @given 開始年月が "2023年4月1日"、終了年月が "2023年6月30日"
       * @when of を実行する
       * @then 開始が "2023年4月"、終了が "2023年6月" の3か月の案件期間を返す
       */
      @Test
      void 日を含む年月日形式の場合_日を切り捨てた案件期間を返す() {
        ProjectPeriod period = ProjectPeriod.of("2023年4月1日", "2023年6月30日").orElseThrow();

        assertThat(period.months()).isEqualTo(3);
        assertThat(period.start().toJapaneseFormat()).isEqualTo("2023年4月");
        assertThat(period.end().toJapaneseFormat()).isEqualTo("2023年6月");
      }

      /**
       * 終了年月が現在の場合に、固定時計の実行当月を終了年月として案件期間を作ることを確かめる。 参画中の案件を当月までの経験として集計するためである。
       *
       * @given 現在時刻が 2026年11月22日 で、開始年月が "2026年4月"、終了年月が "現在"
       * @when of を実行する
       * @then 開始が "2026年4月"、終了が "2026年11月" の8か月の案件期間を返す
       */
      @Test
      @FixedClock("2026-11-22T10:00:00+09:00")
      void 終了年月が現在の場合_実行当月までの案件期間を返す() {
        ProjectPeriod period = ProjectPeriod.of("2026年4月", "現在").orElseThrow();

        assertThat(period.months()).isEqualTo(8);
        assertThat(period.start().toJapaneseFormat()).isEqualTo("2026年4月");
        assertThat(period.end().toJapaneseFormat()).isEqualTo("2026年11月");
      }
    }

    @Nested
    class 異常系 {

      /**
       * 開始年月が null の場合は案件期間を作らないことを確かめる。 開始が無い案件は期間が決まらず、月数を計算できないため集計から除外する。
       *
       * @given 開始年月が null、終了年月が "2023年6月"
       * @when of を実行する
       * @then 空を返す
       */
      @Test
      void 開始年月がnullの場合_空を返す() {
        assertThat(ProjectPeriod.of(null, "2023年6月")).isEmpty();
      }

      /**
       * 終了年月が解釈できない場合は案件期間を作らないことを確かめる。 解釈できない終了年月で月数を計算すると、誤った合計になるためである。
       *
       * @given 開始年月が "2023年4月"、終了年月が "2023年13月"
       * @when of を実行する
       * @then 空を返す
       */
      @Test
      void 終了年月が解釈できない場合_空を返す() {
        assertThat(ProjectPeriod.of("2023年4月", "2023年13月")).isEmpty();
      }

      /**
       * 終了年月が開始年月より前の場合は案件期間を作らないことを確かめる。 負の月数が合計に混ざると、経験月数が実際より少なく出るためである。
       *
       * @given 開始年月が "2023年9月"、終了年月が "2023年4月"
       * @when of を実行する
       * @then 空を返す
       */
      @Test
      void 終了年月が開始年月より前の場合_空を返す() {
        assertThat(ProjectPeriod.of("2023年9月", "2023年4月")).isEmpty();
      }

      /**
       * 開始年月が現在の場合は解釈できないものとして空を返すことを確かめる。 現在は終了年月にのみ許容し、開始不明の案件を集計しないためである。
       *
       * @given 開始年月が "現在"、終了年月が "2026年11月"
       * @when of を実行する
       * @then 空を返す
       */
      @Test
      @FixedClock("2026-11-22T10:00:00+09:00")
      void 開始年月が現在の場合_空を返す() {
        assertThat(ProjectPeriod.of("現在", "2026年11月")).isEmpty();
      }

      /**
       * 開始年月が実行当月より未来で、終了年月が現在の場合は空を返すことを確かめる。 開始年月が終了年月より後になる不正な期間を集計から除外するためである。
       *
       * @given 現在時刻が 2026年11月22日 で、開始年月が "2026年12月"、終了年月が "現在"
       * @when of を実行する
       * @then 空を返す
       */
      @Test
      @FixedClock("2026-11-22T10:00:00+09:00")
      void 開始年月が実行当月より未来で終了年月が現在の場合_空を返す() {
        assertThat(ProjectPeriod.of("2026年12月", "現在")).isEmpty();
      }

      /**
       * 開始年月が年のみの場合は空を返すことを確かめる。 月が不明な開始年月を集計に含めないためである。
       *
       * @given 開始年月が "2026年"、終了年月が "現在"
       * @when of を実行する
       * @then 空を返す
       */
      @Test
      @FixedClock("2026-11-22T10:00:00+09:00")
      void 開始年月が年のみの場合_空を返す() {
        assertThat(ProjectPeriod.of("2026年", "現在")).isEmpty();
      }
    }

    @Nested
    class 境界値 {

      /**
       * 開始と終了が同じ年月の場合に、1か月の案件期間を作ることを確かめる。 開始と終了の両方を含めて数えるため、1か月の案件も経験として残す。
       *
       * @given 開始年月が "2023年4月"、終了年月が "2023年4月"
       * @when of を実行する
       * @then 1か月の案件期間を返す
       */
      @Test
      void 開始と終了が同じ年月の場合_1か月の案件期間を返す() {
        assertThat(ProjectPeriod.of("2023年4月", "2023年4月").map(ProjectPeriod::months)).contains(1);
      }

      /**
       * 終了年月が無く開始年月だけが有効な場合は、案件期間を作らないことを確かめる。 終了が無い案件を開始だけで集計すると、期間を勝手に決めることになるためである。
       *
       * @given 開始年月が "2023年4月"、終了年月が null
       * @when of を実行する
       * @then 空を返す
       */
      @Test
      void 終了年月がnullで開始年月が有効な場合_空を返す() {
        assertThat(ProjectPeriod.of("2023年4月", null)).isEmpty();
      }

      /**
       * 年をまたぐ案件の期間が、開始と終了を含めて12か月になることを確かめる。 年の境目で月数が1つ減らないようにするためである。
       *
       * @given 開始年月が "2023年4月"、終了年月が "2024年3月"
       * @when of を実行する
       * @then 12か月の案件期間を返す
       */
      @Test
      void 年をまたぐ期間の場合_12か月の案件期間を返す() {
        assertThat(ProjectPeriod.of("2023年4月", "2024年3月").map(ProjectPeriod::months)).contains(12);
      }

      /**
       * 前後に空白がある現在を終了年月とし、開始が実行当月と同じ場合に1か月の案件期間を作ることを確かめる。 当月開始で進行中の案件も1か月として集計するためである。
       *
       * @given 現在時刻が 2026年11月22日 で、開始年月が "2026年11月"、終了年月が " 現在 "
       * @when of を実行する
       * @then 開始・終了ともに "2026年11月" の1か月の案件期間を返す
       */
      @Test
      @FixedClock("2026-11-22T10:00:00+09:00")
      void 終了年月が前後空白付きの現在で開始が実行当月の場合_1か月の案件期間を返す() {
        ProjectPeriod period = ProjectPeriod.of("2026年11月", " 現在 ").orElseThrow();

        assertThat(period.months()).isEqualTo(1);
        assertThat(period.start().toJapaneseFormat()).isEqualTo("2026年11月");
        assertThat(period.end().toJapaneseFormat()).isEqualTo("2026年11月");
      }
    }
  }

  @Nested
  class of_String_String_Clock {

    @Nested
    class 正常系 {

      /**
       * 時計を引数で指定した場合に、Asia/Tokyo 基準の実行当月で終了年月を解釈することを確かめる。 実行環境のタイムゾーンに左右されず当月を統一するためである。
       *
       * @given UTC の時計が 2026-11-30T15:00:00Z で、開始年月が "2026年4月"、終了年月が "現在"
       * @when of を時計付きで実行する
       * @then 開始が "2026年4月"、終了が "2026年12月" の9か月の案件期間を返す
       */
      @Test
      void 時計を指定して終了年月が現在の場合_AsiaTokyo基準の実行当月で案件期間を返す() {
        Clock utcClock = Clock.fixed(Instant.parse("2026-11-30T15:00:00Z"), ZoneId.of("UTC"));
        ProjectPeriod period = ProjectPeriod.of("2026年4月", "現在", utcClock).orElseThrow();

        assertThat(period.months()).isEqualTo(9);
        assertThat(period.start().toJapaneseFormat()).isEqualTo("2026年4月");
        assertThat(period.end().toJapaneseFormat()).isEqualTo("2026年12月");
      }
    }
  }

  @Nested
  class months {

    @Nested
    class 正常系 {

      /**
       * 未来の年月を含む案件期間を、記載どおりに月数へ数えることを確かめる。 終了年月が基準日より未来でも補正や除外をしない仕様のためである。
       *
       * @given 開始年月が "2099年10月"、終了年月が "2099年12月"
       * @when months を実行する
       * @then 3を返す
       */
      @Test
      void 終了年月が未来の場合_記載どおりの月数を返す() {
        assertThat(ProjectPeriod.of("2099年10月", "2099年12月").orElseThrow().months()).isEqualTo(3);
      }
    }
  }
}
