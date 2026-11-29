package copel.sesproductpackage.core.unit;

/**
 * 月次取込数の集計区分.
 *
 * <p>テナントの月次取込数は、メール・LINE・Web 画面からの取込の合計で数える。取込ルートの区分（SES_AI_M_INGEST_ROUTE の ChannelType）には WEB
 * を加えない（取込ルートの登録で WEB を選べないようにするため）。そのため、月次の集計専用の区分をこの enum で持つ。
 *
 * <p>DynamoDB（SES_AI_TENANT_MONTHLY_INGEST_COUNT）のソートキーには {@link #getSortKeyValue()}
 * の文字列を保存する。既存データの EMAIL と LINE も同じ文字列であり、名前を変えると既存の件数を読めなくなるため、列挙子名を変えてはならない。
 *
 * @author Copel Co., Ltd.
 */
public enum MonthlyIngestChannel {
  /** メールからの取込。 */
  EMAIL,
  /** LINE からの取込。 */
  LINE,
  /** Web 画面からの取込。 */
  WEB;

  /**
   * DynamoDB のソートキーに保存する文字列を返します.
   *
   * <p>列挙子名をそのまま返す。既存データの EMAIL と LINE と同じ文字列を保つためである。
   *
   * @return ソートキーの文字列（列挙子名）
   */
  public String getSortKeyValue() {
    return name();
  }
}
