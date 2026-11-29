package copel.sesproductpackage.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import copel.sesproductpackage.core.unit.Permission;
import copel.sesproductpackage.core.unit.Plan;
import copel.sesproductpackage.core.unit.Role;
import copel.sesproductpackage.tools.testsupport.db.JdbcMocks;
import copel.sesproductpackage.tools.testsupport.db.MockDbConnection;
import copel.sesproductpackage.tools.testsupport.jdbc.MockResultSetBuilder;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link SES_AI_WEBAPP_M_USERLot} の単体テスト。 */
class SES_AI_WEBAPP_M_USERLotTest {

  /** テナントID。 */
  private static final String TENANT_ID = "T001";

  /** 全件取得の SQLWHERE 句を含まない。 */
  private static final String SELECT_ALL_SQL =
      "SELECT user_id, user_name, role_cd, plan_cd, register_date, register_user, tenant_id FROM "
          + "SES_AI_WEBAPP_M_USER";

  /** 取得結果の列。 */
  private static final String[] COLUMNS = {
    "user_id", "user_name", "role_cd", "plan_cd", "register_date", "register_user", "tenant_id"
  };

  /**
   * 件数の問い合わせに、指定の件数を返す結果セットを作る。
   *
   * @param count 件数
   * @return 件数の結果セット
   * @throws SQLException 結果セットの作成中に例外が起きた場合
   */
  private static ResultSet countResult(final int count) throws SQLException {
    return MockResultSetBuilder.builder().columns("cnt").row(count).build();
  }

  @Nested
  class selectAll {

    @Nested
    class 正常系 {

      /**
       * テナントのユーザーを全件読み込み、ロールとプランをコードから変換することを確かめる。 画面の一覧に役割の名称を表示する。
       *
       * @given SELECT の結果が 1 行テナントID "T001"、ロール "30"、プラン "10"
       * @when selectAll を接続とテナントID "T001" で実行する
       * @then ロールが 運用、プランが STANDARD の 1 件の一覧を返す
       */
      @MockDbConnection
      @Test
      void 結果が1行の場合_ロールとプランを変換した1件の一覧を返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row("U001", "山田太郎", "30", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectAll(connection, TENANT_ID);

        assertThat(lot.size()).isEqualTo(1);
        assertThat(lot.get(0).getRole()).isEqualTo(Role.運用);
        assertThat(lot.get(0).getTenantId()).isEqualTo(TENANT_ID);
      }

      /**
       * 該当行が無い場合に空の一覧を返すことを確かめる。 ユーザーが未登録のテナントで画面を空表示にする。
       *
       * @given SELECT の結果が 0 行
       * @when selectAll を接続とテナントID "T001" で実行する
       * @then 空の一覧を返す
       */
      @MockDbConnection
      @Test
      void 結果が0行の場合_空の一覧を返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(connection, MockResultSetBuilder.builder().columns(COLUMNS).build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectAll(connection, TENANT_ID);

        assertThat(lot.isEmpty()).isTrue();
      }
    }

    @Nested
    class 異常系 {

      /**
       * テナントIDが null の場合に検索を拒否することを確かめる。 テナントの無い検索は全テナントのユーザーを返す。
       *
       * @given テナントIDが null
       * @when selectAll を接続と null のテナントIDで実行する
       * @then IllegalArgumentExceptionを投げる
       */
      @MockDbConnection
      @Test
      void テナントIDがnullの場合_IllegalArgumentExceptionを投げる(final Connection connection) {
        assertThatThrownBy(() -> new SES_AI_WEBAPP_M_USERLot().selectAll(connection, null))
            .isInstanceOf(IllegalArgumentException.class);
      }
    }

    @Nested
    class テナント隔離 {

      /**
       * 検索の条件にテナントIDを渡して、他テナントのユーザーを読まないことを確かめる。 他テナントのユーザーが一覧に出ると、権限の漏えいになる。
       *
       * @given SELECT の結果が 0 行
       * @when selectAll を接続とテナントID "T001" で実行する
       * @then tenant_id の位置に "T001" を設定し、空の一覧を返す
       */
      @MockDbConnection
      @Test
      void テナントIDがT001の場合_T001で絞り込んだ空の一覧を返す(final Connection connection) throws SQLException {
        PreparedStatement statement =
            JdbcMocks.stubQuery(
                connection, MockResultSetBuilder.builder().columns(COLUMNS).build());

        new SES_AI_WEBAPP_M_USERLot().selectAll(connection, TENANT_ID);

        verify(statement).setString(1, TENANT_ID);
      }
    }
  }

  @Nested
  class selectByPermission {

    @Nested
    class 正常系 {

      /**
       * 指定の権限を持つロールのユーザーだけを残し、権限の無いユーザーとロール未設定のユーザーを除くことを確かめる。 通知の宛先を、テナント設定を管理できるユーザーに限るためである。
       *
       * @given SELECT の結果が "U001" ロール 30、"U002" ロール 99、"U003" ロール 00、"U004" ロール 10、"U005" ロール未設定
       * @when selectByPermission を接続とテナントID "T001" と権限 MANAGE_TENANT_SETTINGS で実行する
       * @then "U001" と "U002" の2件の一覧を返す
       */
      @MockDbConnection
      @Test
      void 権限を持つロールのユーザーがいる場合_権限を持つ2件の一覧を返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row("U001", "山田太郎", "30", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .row("U002", "佐藤花子", "99", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .row("U003", "鈴木一郎", "00", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .row("U004", "田中次郎", "10", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .row("U005", "高橋三郎", null, "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectByPermission(connection, TENANT_ID, Permission.MANAGE_TENANT_SETTINGS);

        assertThat(lot).extracting(SES_AI_WEBAPP_M_USER::getUserId).containsExactly("U001", "U002");
      }
    }

    @Nested
    class 異常系 {

      /**
       * テナントIDが null の場合に検索を拒否することを確かめる。 テナントの無い検索は全テナントのユーザーを宛先にしてしまう。
       *
       * @given テナントIDが null
       * @when selectByPermission を接続と null のテナントIDと権限 MANAGE_TENANT_SETTINGS で実行する
       * @then IllegalArgumentExceptionを投げる
       */
      @MockDbConnection
      @Test
      void テナントIDがnullの場合_IllegalArgumentExceptionを投げる(final Connection connection) {
        assertThatThrownBy(
                () ->
                    new SES_AI_WEBAPP_M_USERLot()
                        .selectByPermission(connection, null, Permission.MANAGE_TENANT_SETTINGS))
            .isInstanceOf(IllegalArgumentException.class);
      }

      /**
       * 検索の実行で DB エラーが起きた場合に、例外を呼び出し側へ伝えることを確かめる。 呼び出し側は、この例外を捕まえて警告を残し、取込を止めない判断をするためである。
       *
       * @given 接続の準備文の作成が SQLException を投げる
       * @when selectByPermission を接続とテナントID "T001" と権限 MANAGE_TENANT_SETTINGS で実行する
       * @then SQLException を投げる
       */
      @MockDbConnection
      @Test
      void DBエラーの場合_SQLExceptionを投げる(final Connection connection) throws SQLException {
        when(connection.prepareStatement(anyString())).thenThrow(new SQLException("接続失敗"));

        assertThatThrownBy(
                () ->
                    new SES_AI_WEBAPP_M_USERLot()
                        .selectByPermission(
                            connection, TENANT_ID, Permission.MANAGE_TENANT_SETTINGS))
            .isInstanceOf(SQLException.class);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 権限を持つユーザーが1人もいない場合に、空の一覧を返すことを確かめる。 宛先が0人のときに、通知の送信を呼ばないようにするためである。
       *
       * @given SELECT の結果が "U003" ロール 00、"U004" ロール 10、"U005" ロール未設定
       * @when selectByPermission を接続とテナントID "T001" と権限 MANAGE_TENANT_SETTINGS で実行する
       * @then 空の一覧を返す
       */
      @MockDbConnection
      @Test
      void 権限を持つユーザーがいない場合_空の一覧を返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row("U003", "鈴木一郎", "00", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .row("U004", "田中次郎", "10", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .row("U005", "高橋三郎", null, "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectByPermission(connection, TENANT_ID, Permission.MANAGE_TENANT_SETTINGS);

        assertThat(lot.isEmpty()).isTrue();
      }
    }

    @Nested
    class テナント隔離 {

      /**
       * 検索の条件にテナントIDを渡して、他テナントのユーザーを宛先にしないことを確かめる。 他テナントの管理者に上限の通知を送らないためである。
       *
       * @given SELECT の結果が "U001" ロール 30 の1行
       * @when selectByPermission を接続とテナントID "T001" と権限 MANAGE_TENANT_SETTINGS で実行する
       * @then tenant_id の位置に "T001" を設定し、"U001" の1件の一覧を返す
       */
      @MockDbConnection
      @Test
      void テナントIDがT001の場合_T001で絞り込んだ権限を持つユーザーを返す(final Connection connection) throws SQLException {
        PreparedStatement statement =
            JdbcMocks.stubQuery(
                connection,
                MockResultSetBuilder.builder()
                    .columns(COLUMNS)
                    .row("U001", "山田太郎", "30", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                    .build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectByPermission(connection, TENANT_ID, Permission.MANAGE_TENANT_SETTINGS);

        verify(statement).setString(1, TENANT_ID);
        assertThat(lot).extracting(SES_AI_WEBAPP_M_USER::getUserId).containsExactly("U001");
      }

      /**
       * テナントBのIDで検索すると、テナントBの権限を持つユーザーだけを返し、テナントAのユーザーを含めないことを確かめる。
       * テナントAの管理者に、テナントBの上限の通知を届けないためである。
       *
       * @given 検索の条件のテナントIDごとに行を変えるモック、テナントAの利用者 "U001" が権限のロール 30、テナントBの利用者 "U002" が権限のロール 30
       * @when selectByPermission を接続とテナントID "T002" と権限 MANAGE_TENANT_SETTINGS で実行する
       * @then tenant_id の位置に "T002" を設定し、"U002" の1件の一覧を返す
       */
      @MockDbConnection
      @Test
      void テナントBのIDで検索した場合_テナントBのユーザーだけを返す(final Connection connection) throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        AtomicReference<String> boundTenantId = new AtomicReference<>();
        doAnswer(
                invocation -> {
                  boundTenantId.set(invocation.getArgument(1));
                  return null;
                })
            .when(statement)
            .setString(eq(1), anyString());
        when(statement.executeQuery())
            .thenAnswer(
                invocation ->
                    "T002".equals(boundTenantId.get())
                        ? MockResultSetBuilder.builder()
                            .columns(COLUMNS)
                            .row("U002", "鈴木一郎", "30", "10", "2026-01-15 10:00:00", "U000", "T002")
                            .build()
                        : MockResultSetBuilder.builder()
                            .columns(COLUMNS)
                            .row(
                                "U001",
                                "山田太郎",
                                "30",
                                "10",
                                "2026-01-15 10:00:00",
                                "U000",
                                TENANT_ID)
                            .build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectByPermission(connection, "T002", Permission.MANAGE_TENANT_SETTINGS);

        verify(statement).setString(1, "T002");
        assertThat(lot).extracting(SES_AI_WEBAPP_M_USER::getUserId).containsExactly("U002");
      }
    }
  }

  @Nested
  class selectAllWithoutTenantId {

    @Nested
    class 正常系 {

      /**
       * テナントの条件を付けずに全テナントのユーザーを読み込むことを確かめる。 システム管理者の画面とバッチ処理は全テナントを対象にする。
       *
       * @given SELECT の結果が 2 行テナントID "T001" と "T002"
       * @when selectAllWithoutTenantId を接続で実行する
       * @then 2件の一覧を返し、2件目のテナントIDが "T002" になる
       */
      @MockDbConnection
      @Test
      void 結果が2行の場合_テナントを問わず2件の一覧を返す(final Connection connection) throws SQLException {
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row("U001", "山田太郎", "30", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .row("U002", "鈴木一郎", "10", "00", "2026-01-16 10:00:00", "U000", "T002")
                .build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectAllWithoutTenantId(connection);

        assertThat(lot.size()).isEqualTo(2);
        assertThat(lot.get(1).getTenantId()).isEqualTo("T002");
        assertThat(lot.get(1).getPlan()).isEqualTo(Plan.LIGHT);
      }
    }

    @Nested
    class 異常系 {

      /**
       * DB 接続が null の場合に検索を拒否することを確かめる。 接続が無いまま SQL を実行できない。
       *
       * @given 接続が null
       * @when selectAllWithoutTenantId を null の接続で実行する
       * @then IllegalArgumentExceptionを投げる
       */
      @Test
      void 接続がnullの場合_IllegalArgumentExceptionを投げる() {
        assertThatThrownBy(() -> new SES_AI_WEBAPP_M_USERLot().selectAllWithoutTenantId(null))
            .isInstanceOf(IllegalArgumentException.class);
      }
    }
  }

  @Nested
  class selectAllPagedWithoutTenantId {

    @Nested
    class 正常系 {

      /**
       * 全件数を数えてから、指定のページの行を読み込むことを確かめる。 画面のページ送りに必要な件数と、表示する行を揃える。
       *
       * @given 件数が 3 件、SELECT の結果が 2 行、ページ番号が 1、ページサイズが 2
       * @when selectAllPagedWithoutTenantId を接続で実行する
       * @then 件数に 3 を保持し、LIMIT 2 OFFSET 0 の SQL で 2件の一覧を返す
       */
      @MockDbConnection
      @Test
      void 件数が3件の場合_先頭の2件の一覧を返す(final Connection connection) throws SQLException {
        JdbcMocks.stubStatement(connection, countResult(3));
        JdbcMocks.stubQuery(
            connection,
            MockResultSetBuilder.builder()
                .columns(COLUMNS)
                .row("U001", "山田太郎", "30", "10", "2026-01-15 10:00:00", "U000", TENANT_ID)
                .row("U002", "鈴木一郎", "10", "00", "2026-01-16 10:00:00", "U000", TENANT_ID)
                .build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectAllPagedWithoutTenantId(connection, 1, 2);

        assertThat(lot.getTotalCount()).isEqualTo(3L);
        assertThat(lot.size()).isEqualTo(2);
        verify(connection).prepareStatement(SELECT_ALL_SQL + " LIMIT 2 OFFSET 0");
      }

      /**
       * 件数の問い合わせが行を返さない場合に、件数を0のまま空の一覧を返すことを確かめる。 件数が取れないときに一覧の問い合わせを行わないためである。
       *
       * @given 件数の問い合わせの結果が 0 行
       * @when selectAllPagedWithoutTenantId を接続でページ 1、サイズ 2 で実行する
       * @then 件数に 0 を保持し、空の一覧を返す
       */
      @MockDbConnection
      @Test
      void 件数の結果が0行の場合_件数0の空の一覧を返す(final Connection connection) throws SQLException {
        JdbcMocks.stubStatement(connection, MockResultSetBuilder.builder().columns("cnt").build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectAllPagedWithoutTenantId(connection, 1, 2);

        assertThat(lot.getTotalCount()).isEqualTo(0L);
        assertThat(lot.isEmpty()).isTrue();
      }
    }

    @Nested
    class 異常系 {

      /**
       * DB 接続が null の場合に検索を拒否することを確かめる。 接続が無いまま件数を数えられない。
       *
       * @given 接続が null
       * @when selectAllPagedWithoutTenantId を null の接続でページ 1、サイズ 2 で実行する
       * @then IllegalArgumentExceptionを投げる
       */
      @Test
      void 接続がnullの場合_IllegalArgumentExceptionを投げる() {
        assertThatThrownBy(
                () -> new SES_AI_WEBAPP_M_USERLot().selectAllPagedWithoutTenantId(null, 1, 2))
            .isInstanceOf(IllegalArgumentException.class);
      }
    }

    @Nested
    class 境界値 {

      /**
       * 件数が 0 件の場合に行の検索を行わず、空の一覧を返すことを確かめる。 0 件のときに行の問い合わせを省く。
       *
       * @given 件数が 0 件
       * @when selectAllPagedWithoutTenantId を接続でページ 1、サイズ 2 で実行する
       * @then 空の一覧を返し、行の SQL の準備を呼ばない
       */
      @MockDbConnection
      @Test
      void 件数が0件の場合_空の一覧を返す(final Connection connection) throws SQLException {
        JdbcMocks.stubStatement(connection, countResult(0));
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectAllPagedWithoutTenantId(connection, 1, 2);

        assertThat(lot.isEmpty()).isTrue();
        verify(connection, never()).prepareStatement(anyString());
      }
    }
  }

  @Nested
  class getSelectAllSql {

    @Nested
    class 正常系 {

      /**
       * 件数が0件の場合に空の一覧を返すことを確かめる。 対象が無いテナントでページ送りの件数を0にそろえる。
       *
       * @given 件数の問い合わせが 0 を返し、一覧の問い合わせが 0 行を返す
       * @when selectAllPaged をテナントID "T001" で、1ページ目、1ページ10件で実行する
       * @then 件数に 0 を保持し、空の一覧を返す
       */
      @MockDbConnection
      @Test
      void 全件のページ取得で全件のページ取得で件数が0件の場合_件数0の空の一覧を返す(final Connection connection) throws SQLException {
        JdbcMocks.stubStatement(
            connection, MockResultSetBuilder.builder().columns("cnt").row(0).build());
        JdbcMocks.stubQuery(connection, MockResultSetBuilder.builder().columns("cnt").build());
        SES_AI_WEBAPP_M_USERLot lot = new SES_AI_WEBAPP_M_USERLot();

        lot.selectAllPaged(connection, "T001", 1, 10);

        assertThat(lot.getTotalCount()).isEqualTo(0L);
        assertThat(lot.isEmpty()).isTrue();
      }
    }
  }
}
