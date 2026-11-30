package copel.sesproductpackage.core.api.gpt.schema.entity;

/**
 * フォールバックモデルによる再抽出の対象となる構造化応答の共通役割を表すインタフェース.
 *
 * <p>初回モデルが構文上有効な JSON を返したにもかかわらず、業務妥当性検証や集計ですべて除外されて有効な結果が得られなかった場合に、 上位モデルによる 1
 * 回限りの再抽出を行うべきかを応答オブジェクト自身の責務で判定する。
 *
 * @author Copel Co., Ltd.
 */
public interface FallbackRetryableSchema {

  /**
   * 抽出された要素が存在するにもかかわらず、後続の検証・集計で有効な結果が得られなかったため フォールバックモデルで再試行すべきかどうかを判定します.
   *
   * @return 再試行が必要な抽出失敗とみなす場合は true、正常応答または元から0件の場合は false
   */
  boolean shouldRetryExtraction();
}
