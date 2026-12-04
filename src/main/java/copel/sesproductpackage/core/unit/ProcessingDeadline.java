package copel.sesproductpackage.core.unit;

import com.amazonaws.services.lambda.runtime.Context;
import java.util.function.LongSupplier;

/**
 * 残された時間を表す値クラス（期限の判定）.
 *
 * <p>Lambda のタイムアウトまでに残された時間を、次の1件を始める前に確かめるために使う。 1通に複数の要員が書かれたメールや、複数のメッセージを含むバッチは、全てを処理する前に
 * タイムアウトすることがある。 タイムアウトで強制終了すると、メッセージが SQS に残って再配信されるため、 足りなければ自分で処理を止める。Register と Matcher の両方で使う。
 *
 * @author Copel Co., Ltd.
 */
public final class ProcessingDeadline {

  /** 1件の処理を安全に終えるために残しておく時間（ミリ秒）. 要員1名のスキルシート取得からDB登録までの最悪値を見込む. */
  public static final long DEFAULT_MARGIN_MILLIS = 30_000L;

  /** 残り時間（ミリ秒）の取得元. */
  private final LongSupplier remainingMillis;

  /** 次の1件を始めるために必要な残り時間（ミリ秒）. */
  private final long marginMillis;

  /**
   * 残り時間の取得元と、必要な余裕を指定して生成します.
   *
   * @param remainingMillis 残り時間（ミリ秒）の取得元
   * @param marginMillis 次の1件を始めるために必要な残り時間（ミリ秒）
   */
  public ProcessingDeadline(final LongSupplier remainingMillis, final long marginMillis) {
    this.remainingMillis = remainingMillis;
    this.marginMillis = marginMillis;
  }

  /**
   * Lambda のコンテキストから、既定の余裕で生成します.
   *
   * @param context Lambda のコンテキスト
   * @return 残り時間の判定
   */
  public static ProcessingDeadline of(final Context context) {
    return new ProcessingDeadline(context::getRemainingTimeInMillis, DEFAULT_MARGIN_MILLIS);
  }

  /**
   * 次の1件を始める余裕があるかを返します.
   *
   * @return 残り時間が必要な余裕以上なら true
   */
  public boolean hasRoomForNext() {
    return this.remainingMillis.getAsLong() >= this.marginMillis;
  }

  /**
   * 現在の残り時間（ミリ秒）を返します.
   *
   * @return 残り時間（ミリ秒）
   */
  public long remainingMillis() {
    return this.remainingMillis.getAsLong();
  }
}
