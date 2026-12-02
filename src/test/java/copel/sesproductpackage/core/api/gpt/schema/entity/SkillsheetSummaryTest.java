package copel.sesproductpackage.core.api.gpt.schema.entity;

import static org.assertj.core.api.Assertions.assertThat;

import copel.sesproductpackage.core.unit.ProjectPeriod;
import copel.sesproductpackage.core.unit.SkillName;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link SkillsheetSummary} の単体テスト。 */
class SkillsheetSummaryTest {

  @Nested
  class toText {

    @Nested
    class 正常系 {

      /**
       * スキルと内訳がある場合に、見出しと行を改行で連結した要約を返すことを確かめる。 要約の書式を AI の入力として固定するためである。
       *
       * @given スキル "Java" の経験が3か月、内訳が 2024年4月から2024年6月 の案件1件
       * @when toText を実行する
       * @then スキルの見出しと行、内訳の見出しと行を改行で連結した文字列を返す
       */
      @Test
      void スキルと内訳がある場合_見出しと行を改行で連結した要約を返す() {
        SkillsheetSummary summary =
            new SkillsheetSummary(
                List.of(skill("Java", "2024年4月", "2024年6月")),
                List.of(detail("2024年4月", "2024年6月", "案件A")));

        assertThat(summary.toText())
            .isEqualTo("■スキル・経験\n・Java: 3ヶ月\n■直近のPJ経験\n2024年4月-2024年6月: 案件A");
      }
    }

    @Nested
    class 境界値 {

      /**
       * スキルの経験が無い場合に、内訳の見出しと行だけを返すことを確かめる。 スキルが無いときに空の見出しを出さないためである。
       *
       * @given スキルが空の一覧、内訳が 2024年4月から2024年6月 の案件1件
       * @when toText を実行する
       * @then 内訳の見出しと行だけを返す
       */
      @Test
      void スキルが無い場合_内訳の見出しと行だけを返す() {
        SkillsheetSummary summary =
            new SkillsheetSummary(List.of(), List.of(detail("2024年4月", "2024年6月", "案件A")));

        assertThat(summary.toText()).isEqualTo("■直近のPJ経験\n2024年4月-2024年6月: 案件A");
      }

      /**
       * 内訳が無い場合に、スキルの見出しと行だけを返すことを確かめる。 内訳が無いときに空の見出しを出さないためである。
       *
       * @given スキル "Java" の経験が3か月、内訳が空の一覧
       * @when toText を実行する
       * @then スキルの見出しと行だけを返す
       */
      @Test
      void 内訳が無い場合_スキルの見出しと行だけを返す() {
        SkillsheetSummary summary =
            new SkillsheetSummary(List.of(skill("Java", "2024年4月", "2024年6月")), List.of());

        assertThat(summary.toText()).isEqualTo("■スキル・経験\n・Java: 3ヶ月");
      }

      /**
       * スキルも内訳も無い場合に、空文字を返すことを確かめる。 見出しだけの要約を返すと、AI が経験の無い要員を経験ありと読むおそれがあるためである。
       *
       * @given スキルと内訳がどちらも空の一覧
       * @when toText を実行する
       * @then 空文字を返す
       */
      @Test
      void スキルも内訳も無い場合_空文字を返す() {
        assertThat(new SkillsheetSummary(List.of(), List.of()).toText()).isEmpty();
      }

      /**
       * 要約が1000文字を超える場合に、末尾の内訳から落として上限以内に収めることを確かめる。 行の途中で切ると文が壊れるため、行単位で落とすという仕様を守るためである。
       *
       * @given 内訳を末尾まで含めると1000文字を超え、内訳を1件落とすと収まる2件の内訳と、スキル "Java" の1件
       * @when toText を実行する
       * @then 末尾の内訳を落とした1000文字以内の要約を返す
       */
      @Test
      void 要約が1000文字を超える場合_末尾の内訳を落とした要約を返す() {
        String perspective = "あ".repeat(600);
        SkillsheetSummary summary =
            new SkillsheetSummary(
                List.of(skill("Java", "2024年4月", "2024年6月")),
                List.of(
                    detail("2024年4月", "2024年6月", perspective),
                    detail("2023年4月", "2023年6月", perspective)));

        assertThat(summary.toText())
            .isEqualTo("■スキル・経験\n・Java: 3ヶ月\n■直近のPJ経験\n2024年4月-2024年6月: " + perspective);
      }

      /**
       * 要約がちょうど1000文字の場合に、行を落とさずそのまま返すことを確かめる。 上限は1000文字以内であり、1000文字は超えないためである。
       *
       * @given スキル "Java" の経験が3か月、内容が 955 文字の内訳1件で、要約がちょうど1000文字になる
       * @when toText を実行する
       * @then スキルと内訳を含む1000文字の要約を返す
       */
      @Test
      void 要約がちょうど1000文字の場合_落とさずに1000文字の要約を返す() {
        SkillsheetSummary summary =
            new SkillsheetSummary(
                List.of(skill("Java", "2024年4月", "2024年6月")),
                List.of(detail("2024年4月", "2024年6月", "あ".repeat(955))));

        assertThat(summary.toText())
            .hasSize(1000)
            .isEqualTo("■スキル・経験\n・Java: 3ヶ月\n■直近のPJ経験\n2024年4月-2024年6月: " + "あ".repeat(955));
      }

      /**
       * 要約が1001文字の場合に、唯一の内訳と内訳の見出しを落とすことを確かめる。 内訳を落としきったときに、見出しだけを残さないためである。
       *
       * @given スキル "Java" の経験が3か月、内容が 956 文字の内訳1件で、要約が1001文字になる
       * @when toText を実行する
       * @then スキルの見出しと行だけを返す
       */
      @Test
      void 要約が1001文字の場合_内訳と見出しを落とした要約を返す() {
        SkillsheetSummary summary =
            new SkillsheetSummary(
                List.of(skill("Java", "2024年4月", "2024年6月")),
                List.of(detail("2024年4月", "2024年6月", "あ".repeat(956))));

        assertThat(summary.toText()).isEqualTo("■スキル・経験\n・Java: 3ヶ月");
      }

      /**
       * 内訳が無く要約が1000文字を超える場合に、月数の少ない末尾のスキルを落とすことを確かめる。 内訳を落とし終えた後は、月数の少ないスキルから落とす仕様である。
       *
       * @given 内訳が空で、スキル "Java" が6か月、1000文字の名前のスキルが3か月の2件
       * @when toText を実行する
       * @then 月数の多い "Java" の行だけを残した要約を返す
       */
      @Test
      void 内訳が無く要約が1000文字を超える場合_末尾のスキルを落とした要約を返す() {
        SkillsheetSummary summary =
            new SkillsheetSummary(
                List.of(
                    skill("Java", "2024年1月", "2024年6月"),
                    skill("あ".repeat(1000), "2024年1月", "2024年3月")),
                List.of());

        assertThat(summary.toText()).isEqualTo("■スキル・経験\n・Java: 6ヶ月");
      }

      /**
       * 先頭のスキルの行だけで1000文字を超える場合に、見出しも出さず空文字を返すことを確かめる。 見出しだけの要約を返すと、AI が経験の無い要員を経験ありと読むためである。
       *
       * @given 内訳が空で、1000文字の名前のスキル1件
       * @when toText を実行する
       * @then 空文字を返す
       */
      @Test
      void 先頭のスキルの行だけで1000文字を超える場合_空文字を返す() {
        SkillsheetSummary summary =
            new SkillsheetSummary(
                List.of(skill("あ".repeat(1000), "2024年1月", "2024年6月")), List.of());

        assertThat(summary.toText()).isEmpty();
      }

      /**
       * スキルが750件ある場合に、1000文字以内の要約を返し、先頭のスキルを残すことを確かめる。 大量のスキルでも、行を落とす処理が終わり上限を守る。
       *
       * @given スキル 750 件と、内容が 100 文字の内訳 50 件
       * @when toText を実行する
       * @then 先頭のスキルの行を含む1000文字以内の要約を返す
       */
      @Test
      void スキルが750件ある場合_1000文字以内の要約を返す() {
        List<SkillExperience> skills = new java.util.ArrayList<>();
        for (int i = 0; i < 750; i++) {
          skills.add(skill("Skill" + i, "2024年1月", "2024年6月"));
        }
        List<ProjectDetail> details = new java.util.ArrayList<>();
        for (int i = 0; i < 50; i++) {
          details.add(detail("2024年1月", "2024年6月", "あ".repeat(100)));
        }

        String text = new SkillsheetSummary(skills, details).toText();

        assertThat(text).hasSizeLessThanOrEqualTo(1000).contains("■スキル・経験\n・Skill0: 6ヶ月");
      }
    }
  }

  /**
   * 1つのスキルの経験を、期間の文字列から作る.
   *
   * @param name スキル名
   * @param start 開始年月
   * @param end 終了年月
   * @return スキルの経験
   */
  private static SkillExperience skill(final String name, final String start, final String end) {
    SkillExperience experience = new SkillExperience(SkillName.of(name).orElseThrow());
    experience.addPeriod(period(start, end));
    return experience;
  }

  /**
   * 内訳の1件を、期間の文字列から作る.
   *
   * @param start 開始年月
   * @param end 終了年月
   * @param perspective 内容
   * @return 内訳の1件
   */
  private static ProjectDetail detail(
      final String start, final String end, final String perspective) {
    return new ProjectDetail(period(start, end), perspective);
  }

  /**
   * 案件期間を文字列から作る.
   *
   * @param start 開始年月の文字列
   * @param end 終了年月の文字列
   * @return 案件期間
   */
  private static ProjectPeriod period(final String start, final String end) {
    return ProjectPeriod.of(start, end).orElseThrow();
  }
}
