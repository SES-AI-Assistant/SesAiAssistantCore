package copel.sesproductpackage.core.api.gpt.schema.entity;

import java.util.ArrayList;
import java.util.List;

/**
 * スキルシートの要約文を組み立てるクラス. スキルの経験と直近の案件の内訳を、1000文字以内の要約文にする。
 *
 * <p>1000文字を超える場合は、行の途中では切らず、次の順に行を末尾から1行ずつ落とす。 (1) 直近の案件の内訳（全行が落ちたら見出しも出さない） (2)
 * スキルの経験（月数の少ない行から）。
 *
 * @author Copel Co., Ltd.
 */
final class SkillsheetSummary {

  /** 要約文の上限の文字数。AI の入力と DB の列の上限に合わせる。 */
  private static final int MAX_LENGTH = 1000;

  /** 要約文に載せる直近の案件の件数の上限。 */
  private static final int RECENT_DETAIL_LIMIT = 5;

  /** スキルの見出し。 */
  private static final String SKILL_HEADING = "■スキル・経験";

  /** 直近の案件の見出し。 */
  private static final String DETAIL_HEADING = "■直近のPJ経験";

  /** スキルの経験の行。月数の多い順に並ぶ。 */
  private final List<SkillExperience> skills;

  /** 直近の案件の内訳の行。新しい順に並ぶ。 */
  private final List<ProjectDetail> details;

  /**
   * コンストラクタ.
   *
   * @param skills スキルの経験の行
   * @param details 直近の案件の内訳の行
   */
  SkillsheetSummary(final List<SkillExperience> skills, final List<ProjectDetail> details) {
    this.skills = List.copyOf(skills);
    this.details = List.copyOf(details);
  }

  /**
   * 案件の一覧から、要約文の元になる行を作ります.
   *
   * @param projects 集計済みの案件の一覧
   * @return 要約文の元になる行
   */
  static SkillsheetSummary of(final ProjectExperienceList projects) {
    return new SkillsheetSummary(
        projects.skillExperiencesByMonths(), projects.recentDetails(RECENT_DETAIL_LIMIT));
  }

  /**
   * 1000文字以内の要約文を返します.
   *
   * <p>各行は1回だけ組み立て、上限を超える間は文字数の合計から末尾の行を1つずつ落とす。 直近の案件の内訳を先に落とし、内訳が無くなってからスキルの経験を落とす。
   * 行が無くなれば空文字になり、必ず上限以内で止まる。
   *
   * @return 要約文。行が無い場合は空文字
   */
  String toText() {
    List<String> skillLines = this.skills.stream().map(SkillExperience::toSummaryLine).toList();
    List<String> detailLines = this.details.stream().map(ProjectDetail::toSummaryLine).toList();
    int skillCount = skillLines.size();
    int detailCount = detailLines.size();
    // 区切りの改行を除いた文字数と行数。見出しは、その見出しの下に行が残っている間だけ数える
    int chars =
        skillLines.stream().mapToInt(String::length).sum()
            + detailLines.stream().mapToInt(String::length).sum();
    int lineCount = skillCount + detailCount;
    if (skillCount > 0) {
      chars += SKILL_HEADING.length();
      lineCount++;
    }
    if (detailCount > 0) {
      chars += DETAIL_HEADING.length();
      lineCount++;
    }
    while (chars + Math.max(lineCount - 1, 0) > MAX_LENGTH) {
      if (detailCount > 0) {
        detailCount--;
        chars -= detailLines.get(detailCount).length();
        lineCount--;
        if (detailCount == 0) {
          chars -= DETAIL_HEADING.length();
          lineCount--;
        }
      } else {
        skillCount--;
        chars -= skillLines.get(skillCount).length();
        lineCount--;
        if (skillCount == 0) {
          chars -= SKILL_HEADING.length();
          lineCount--;
        }
      }
    }
    List<String> lines = new ArrayList<>();
    if (skillCount > 0) {
      lines.add(SKILL_HEADING);
      lines.addAll(skillLines.subList(0, skillCount));
    }
    if (detailCount > 0) {
      lines.add(DETAIL_HEADING);
      lines.addAll(detailLines.subList(0, detailCount));
    }
    return String.join("\n", lines);
  }
}
