package copel.sesproductpackage.core.unit;

/**
 * 要員の所属（N社先と所属形態）を表す値オブジェクト.
 *
 * <p>保存・表示側と検索側で所属表記の組み立て規則が重複すると、社先 0（弊社所属）と 1 社先以降の表記ずれが生じるため、 統一された所属表記の生成をこのクラスに集約する。
 *
 * @author Copel Co., Ltd.
 */
public final class Organization {
  /** 自社所属を表す N社先の数字. */
  private static final int DIRECT_TIER_NUMBER = 0;

  /** N社先の数字（0=弊社所属、1=1社先、2=2社先...）. */
  private final Integer companiesTierNumber;

  /** 所属形態（正社員、個人事業主、その他等）. */
  private final String employmentType;

  /**
   * N社先の数字と所属形態を指定して生成します.
   *
   * @param companiesTierNumber N社先の数字（未設定の場合は null）
   * @param employmentType 所属形態（未設定の場合は null または空文字）
   */
  public Organization(final Integer companiesTierNumber, final String employmentType) {
    this.companiesTierNumber = companiesTierNumber;
    this.employmentType = employmentType;
  }

  /**
   * 所属を表す統一表記文字列に変換します.
   *
   * <p>社先または所属形態のいずれかが欠けている場合は、不完全な文字列で保存・検索されるのを防ぐため null を返します。 社先が 0 の場合は「弊社所属 + 所属形態」、1
   * 以上の場合は「N社先 + 所属形態」を返します。
   *
   * @return 所属表記（例: "弊社所属正社員", "1社先正社員"）。社先または所属形態が無い場合は null
   */
  public String toDisplayString() {
    if (this.companiesTierNumber == null
        || this.employmentType == null
        || this.employmentType.isEmpty()) {
      return null;
    }
    if (this.companiesTierNumber == DIRECT_TIER_NUMBER) {
      return "弊社所属" + this.employmentType;
    }
    return this.companiesTierNumber + "社先" + this.employmentType;
  }
}
