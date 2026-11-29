package copel.sesproductpackage.core.unit;

import static org.assertj.core.api.Assertions.assertThat;

import copel.sesproductpackage.core.internal.SesAiAssistantWebAppNotifierRequestEntity;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@link IngestLimitLevel} の単体テスト。 */
class IngestLimitLevelTest {

  @Nested
  class isReachedBy {

    @Nested
    class 正常系 {

      /**
       * 件数と上限の組み合わせごとに、閾値に達しているかの判定結果を返すことを確かめる。 80 90 100 パーセントの境界を整数の比較で判定するためである。
       *
       * @given 区分と件数と上限が CsvSource の各行の値
       * @when isReachedBy を件数と上限で実行する
       * @then 閾値に達している場合は true、達していない場合は false を返す
       */
      @ParameterizedTest
      @CsvSource({
        "WARN80, 799, 1000, false",
        "WARN80, 800, 1000, true",
        "WARN80, 5, 7, false",
        "WARN80, 6, 7, true",
        "WARN90, 899, 1000, false",
        "WARN90, 900, 1000, true",
        "STOPPED, 999, 1000, false",
        "STOPPED, 1000, 1000, true",
        "STOPPED, 1001, 1000, true"
      })
      void 件数と上限の組み合わせの場合_閾値に達しているかの判定結果を返す(
          final IngestLimitLevel level,
          final long count,
          final long limit,
          final boolean expected) {
        assertThat(level.isReachedBy(count, limit)).isEqualTo(expected);
      }
    }
  }

  @Nested
  class buildNotificationBody {

    @Nested
    class 正常系 {

      /**
       * 80パーセントの区分では、加算後の件数と上限を埋めた本文を返すことを確かめる。 利用者は件数と上限を見て取込の残りを判断するためである。
       *
       * @given 区分が WARN80、件数が 800、上限が 1000
       * @when buildNotificationBody を件数と上限で実行する
       * @then 80パーセントの本文に 800件と 1000件を埋めた文字列を返す
       */
      @Test
      void 区分がWARN80の場合_件数と上限を埋めた80パーセントの本文を返す() {
        assertThat(IngestLimitLevel.WARN80.buildNotificationBody(800L, 1000L))
            .isEqualTo("今月の取込数が上限の80%に達しました（800件/1000件）。");
      }

      /**
       * 90パーセントの区分では、加算後の件数と上限を埋めた本文を返すことを確かめる。 80パーセントの本文と文言を分けて、閾値を利用者に確実に伝えるためである。
       *
       * @given 区分が WARN90、件数が 900、上限が 1000
       * @when buildNotificationBody を件数と上限で実行する
       * @then 90パーセントの本文に 900件と 1000件を埋めた文字列を返す
       */
      @Test
      void 区分がWARN90の場合_件数と上限を埋めた90パーセントの本文を返す() {
        assertThat(IngestLimitLevel.WARN90.buildNotificationBody(900L, 1000L))
            .isEqualTo("今月の取込数が上限の90%に達しました（900件/1000件）。");
      }

      /**
       * 停止の区分では、件数を含まない停止の本文を返すことを確かめる。 停止は上限に達した事実だけを伝えるためである。
       *
       * @given 区分が STOPPED、件数が 1000、上限が 1000
       * @when buildNotificationBody を件数と上限で実行する
       * @then 停止の本文を返し、件数は含まない
       */
      @Test
      void 区分がSTOPPEDの場合_件数を含まない停止の本文を返す() {
        assertThat(IngestLimitLevel.STOPPED.buildNotificationBody(1000L, 1000L))
            .isEqualTo("今月の取込数が上限に達したため、取込を停止しました。");
      }
    }
  }

  @Nested
  class buildNotificationRequest {

    @Nested
    class 正常系 {

      /**
       * 80パーセントの区分では、利用者宛てのタイトル、件数を埋めた本文、タグ、遷移先を持つ通知を作ることを確かめる。 利用者の画面に上限の残りを伝えるためである。
       *
       * @given 区分が WARN80、利用者 "U001"、件数が 800、上限が 1000
       * @when buildNotificationRequest を利用者と件数と上限で実行する
       * @then ユーザー "U001"、タイトル "取込上限のお知らせ"、800件と1000件の本文、タグ ingest-limit-80、遷移先 "/" の通知を返す
       */
      @Test
      void 区分がWARN80の場合_件数と上限を埋めた80パーセントの通知を返す() {
        SesAiAssistantWebAppNotifierRequestEntity request =
            IngestLimitLevel.WARN80.buildNotificationRequest("U001", 800L, 1000L);

        assertThat(request.getUserId()).isEqualTo("U001");
        assertThat(request.getTitle()).isEqualTo("取込上限のお知らせ");
        assertThat(request.getBody()).isEqualTo("今月の取込数が上限の80%に達しました（800件/1000件）。");
        assertThat(request.getTag()).isEqualTo("ingest-limit-80");
        assertThat(request.getUrl()).isEqualTo("/");
      }

      /**
       * 上限が小さい場合でも、80パーセントの区分では件数と上限を埋めた本文の通知を作ることを確かめる。 上限が 7 のように割り切れない値でも、閾値の境界の件数を利用者に伝えるためである。
       *
       * @given 区分が WARN80、利用者 "U001"、件数が 6、上限が 7
       * @when buildNotificationRequest を利用者と件数と上限で実行する
       * @then ユーザー "U001"、タイトル "取込上限のお知らせ"、6件と7件の80パーセントの本文、タグ ingest-limit-80、遷移先 "/" の通知を返す
       */
      @Test
      void 上限が7の場合_6件と7件の80パーセントの通知を返す() {
        SesAiAssistantWebAppNotifierRequestEntity request =
            IngestLimitLevel.WARN80.buildNotificationRequest("U001", 6L, 7L);

        assertThat(request.getUserId()).isEqualTo("U001");
        assertThat(request.getTitle()).isEqualTo("取込上限のお知らせ");
        assertThat(request.getBody()).isEqualTo("今月の取込数が上限の80%に達しました（6件/7件）。");
        assertThat(request.getTag()).isEqualTo("ingest-limit-80");
        assertThat(request.getUrl()).isEqualTo("/");
      }

      /**
       * 90パーセントの区分では、件数を埋めた本文とタグを持つ通知を作ることを確かめる。 80パーセントの通知と区別して、停止の前の警告を伝えるためである。
       *
       * @given 区分が WARN90、利用者 "U001"、件数が 900、上限が 1000
       * @when buildNotificationRequest を利用者と件数と上限で実行する
       * @then ユーザー "U001"、タイトル "取込上限のお知らせ"、900件と1000件の本文、タグ ingest-limit-90、遷移先 "/" の通知を返す
       */
      @Test
      void 区分がWARN90の場合_件数と上限を埋めた90パーセントの通知を返す() {
        SesAiAssistantWebAppNotifierRequestEntity request =
            IngestLimitLevel.WARN90.buildNotificationRequest("U001", 900L, 1000L);

        assertThat(request.getUserId()).isEqualTo("U001");
        assertThat(request.getTitle()).isEqualTo("取込上限のお知らせ");
        assertThat(request.getBody()).isEqualTo("今月の取込数が上限の90%に達しました（900件/1000件）。");
        assertThat(request.getTag()).isEqualTo("ingest-limit-90");
        assertThat(request.getUrl()).isEqualTo("/");
      }

      /**
       * 停止の区分では、件数を含まない停止の本文とタグを持つ通知を作ることを確かめる。 取込が止まったことを利用者に伝えるためである。
       *
       * @given 区分が STOPPED、利用者 "U001"、件数が 1000、上限が 1000
       * @when buildNotificationRequest を利用者と件数と上限で実行する
       * @then ユーザー "U001"、タイトル "取込上限のお知らせ"、停止の本文、タグ ingest-limit-100、遷移先 "/" の通知を返す
       */
      @Test
      void 区分がSTOPPEDの場合_停止の本文を持つ通知を返す() {
        SesAiAssistantWebAppNotifierRequestEntity request =
            IngestLimitLevel.STOPPED.buildNotificationRequest("U001", 1000L, 1000L);

        assertThat(request.getUserId()).isEqualTo("U001");
        assertThat(request.getTitle()).isEqualTo("取込上限のお知らせ");
        assertThat(request.getBody()).isEqualTo("今月の取込数が上限に達したため、取込を停止しました。");
        assertThat(request.getTag()).isEqualTo("ingest-limit-100");
        assertThat(request.getUrl()).isEqualTo("/");
      }
    }
  }

  @Nested
  class getNotificationTag {

    @Nested
    class 正常系 {

      /**
       * 閾値の区分ごとに、通知のタグを返すことを確かめる。 同じ閾値の通知をタグで束ねて扱えるようにするためである。
       *
       * @given 区分と期待するタグが CsvSource の各行の値
       * @when getNotificationTag を実行する
       * @then 区分に対応するタグを返す
       */
      @ParameterizedTest
      @CsvSource({
        "WARN80, ingest-limit-80",
        "WARN90, ingest-limit-90",
        "STOPPED, ingest-limit-100"
      })
      void 閾値の区分の場合_区分に対応するタグを返す(final IngestLimitLevel level, final String expected) {
        assertThat(level.getNotificationTag()).isEqualTo(expected);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 閾値に達していない区分では、通知のタグを持たないことを確かめる。 閾値に達していない状態は通知しないため、タグを返さない。
       *
       * @given 区分が NONE
       * @when getNotificationTag を実行する
       * @then nullを返す
       */
      @Test
      void 区分がNONEの場合_nullを返す() {
        assertThat(IngestLimitLevel.NONE.getNotificationTag()).isNull();
      }
    }
  }
}
