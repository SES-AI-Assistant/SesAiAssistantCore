package copel.sesproductpackage.core.ingestlimit;

import com.fasterxml.jackson.core.JsonProcessingException;
import copel.sesproductpackage.core.database.SES_AI_WEBAPP_M_USER;
import copel.sesproductpackage.core.database.SES_AI_WEBAPP_M_USERLot;
import copel.sesproductpackage.core.internal.SesAiAssistantWebAppNotifierRequestEntity;
import copel.sesproductpackage.core.internal.SesAiAssistantWebAppNotifierSqsEntity;
import copel.sesproductpackage.core.unit.IngestLimitLevel;
import copel.sesproductpackage.core.unit.Permission;
import copel.sesproductpackage.core.unit.Role;
import copel.sesproductpackage.core.util.DBConnection;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

/**
 * 月次取込上限の閾値を跨いだときの Web Push 通知クラス.
 *
 * <p>取込の加算の前後で閾値（80%・90%・100%）を跨いだときだけ、そのテナントの管理者へ通知する。宛先は、テナントの {@link Role} が {@link
 * Permission#MANAGE_TENANT_SETTINGS} を持つユーザー全員である。ロールの番号は直接書かず、権限で判定する。 1 ユーザーに 1 メッセージを notifier
 * 用の SQS へ送る。
 *
 * <p>通知の失敗は取込に影響させない。宛先の取得に失敗した場合と送信に失敗した場合は WARN ログを出すだけで、例外を投げず、再送もしない。
 *
 * <p>二重通知は仕様として許容する。通知済みのフラグを持たないため、並行して実行された2つの処理が同じ閾値を跨ぐと、同じ通知が2回届くことがある。 通知済みのフラグを DB
 * に持つと、通知の失敗時に通知の記録と送信が食い違うため、割り切っている。
 *
 * @author Copel Co., Ltd.
 */
@Slf4j
public class MonthlyIngestLimitNotifier {

  /** 通知のタイトル。 */
  private static final String TITLE = "取込上限のお知らせ";

  /** 通知をタップしたときの遷移先。 */
  private static final String URL = "/";

  /**
   * 加算の前後の件数を見て、閾値を跨いだ場合に管理者へ通知します.
   *
   * <p>加算後の件数が取得できなかった（fail-open）場合は、どの閾値を跨いだか分からないため通知しない。 跨いでいない場合と無制限の場合も、宛先を読まず、送信もしない。
   *
   * @param tenantId テナントID。宛先の絞り込みに使う
   * @param policy テナントの月次取込上限の判定クラス
   * @param before 加算の前の件数。加算後の件数から加算数を引いた値
   * @param after 加算の後の件数。取得できなかった場合は null
   */
  public void notifyIfCrossed(
      final String tenantId,
      final MonthlyIngestLimitPolicy policy,
      final Long before,
      final Long after) {
    if (before == null || after == null) {
      return;
    }
    IngestLimitLevel level = policy.crossedLevel(before, after);
    if (level == IngestLimitLevel.NONE) {
      return;
    }

    List<String> recipientUserIds = new ArrayList<>();
    try (Connection connection = DBConnection.getConnection()) {
      SES_AI_WEBAPP_M_USERLot users = new SES_AI_WEBAPP_M_USERLot();
      users.selectAll(connection, tenantId);
      for (SES_AI_WEBAPP_M_USER user : users) {
        Role role = user.getRole();
        if (role != null && role.getPermissions().contains(Permission.MANAGE_TENANT_SETTINGS)) {
          recipientUserIds.add(user.getUserId());
        }
      }
    } catch (SQLException | ClassNotFoundException | RuntimeException e) {
      // 接続の取得では、接続情報の初期化などで RuntimeException も起こりうるため、まとめて捕まえて取込を止めない
      log.warn(
          "取込上限の通知の宛先を取得できなかったため、通知しません: tenantId={}, tag={}",
          tenantId,
          level.getNotificationTag(),
          e);
      return;
    }

    String body = level.buildNotificationBody(after, policy.getMonthlyIngestLimit());
    for (String userId : recipientUserIds) {
      SesAiAssistantWebAppNotifierRequestEntity request =
          new SesAiAssistantWebAppNotifierRequestEntity(
              userId, TITLE, body, null, null, level.getNotificationTag(), URL);
      try {
        new SesAiAssistantWebAppNotifierSqsEntity(request).sendMessage();
      } catch (JsonProcessingException | RuntimeException e) {
        log.warn(
            "取込上限の通知の送信に失敗しました。再送はしません: tenantId={}, userId={}, tag={}",
            tenantId,
            userId,
            level.getNotificationTag(),
            e);
      }
    }
  }
}
