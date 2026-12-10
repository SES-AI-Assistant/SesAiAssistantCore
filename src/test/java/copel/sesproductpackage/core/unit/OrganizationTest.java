package copel.sesproductpackage.core.unit;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** {@link Organization} の単体テスト。 */
class OrganizationTest {

  @Nested
  class toDisplayString {

    @Nested
    class 正常系 {

      /**
       * 社先が0で所属形態が正社員の場合に、弊社所属正社員を返すことを確かめる。 自社の要員を保存時と同じ表記で検索にも使えるようにするためである。
       *
       * @given 社先が 0、所属形態が "正社員"
       * @when toDisplayString を実行する
       * @then "弊社所属正社員" を返す
       */
      @Test
      void 社先が0で所属形態が正社員の場合_弊社所属正社員を返す() {
        assertThat(new Organization(0, "正社員").toDisplayString()).isEqualTo("弊社所属正社員");
      }

      /**
       * 社先が0で所属形態が個人事業主の場合に、弊社所属個人事業主を返すことを確かめる。 自社契約の個人事業主も弊社所属として扱うためである。
       *
       * @given 社先が 0、所属形態が "個人事業主"
       * @when toDisplayString を実行する
       * @then "弊社所属個人事業主" を返す
       */
      @Test
      void 社先が0で所属形態が個人事業主の場合_弊社所属個人事業主を返す() {
        assertThat(new Organization(0, "個人事業主").toDisplayString()).isEqualTo("弊社所属個人事業主");
      }

      /**
       * 社先が1以上で所属形態が指定されている場合に、N社先と所属形態の文字列を返すことを確かめる。 協力会社経由の要員を社数と所属形態で区別するためである。
       *
       * @given 社先が 1、所属形態が "正社員"
       * @when toDisplayString を実行する
       * @then "1社先正社員" を返す
       */
      @Test
      void 社先が1で所属形態が正社員の場合_1社先正社員を返す() {
        assertThat(new Organization(1, "正社員").toDisplayString()).isEqualTo("1社先正社員");
      }

      /**
       * 社先が2以上で所属形態がその他の場合に、N社先その他の文字列を返すことを確かめる。 2社先以降でも社数の表記をそのまま使うためである。
       *
       * @given 社先が 2、所属形態が "その他"
       * @when toDisplayString を実行する
       * @then "2社先その他" を返す
       */
      @Test
      void 社先が2で所属形態がその他の場合_2社先その他を返す() {
        assertThat(new Organization(2, "その他").toDisplayString()).isEqualTo("2社先その他");
      }
    }

    @Nested
    class 境界値 {

      /**
       * 社先が null の場合に null を返すことを確かめる。 所属形態だけでは所属を特定できず、不完全な値で保存・検索しないためである。
       *
       * @given 社先が null、所属形態が "正社員"
       * @when toDisplayString を実行する
       * @then null を返す
       */
      @Test
      void 社先がnullの場合_nullを返す() {
        assertThat(new Organization(null, "正社員").toDisplayString()).isNull();
      }

      /**
       * 社先が0で所属形態が null の場合に null を返すことを確かめる。 社先の0だけで弊社所属と誤って保存・検索しないためである。
       *
       * @given 社先が 0、所属形態が null
       * @when toDisplayString を実行する
       * @then null を返す
       */
      @Test
      void 社先が0で所属形態がnullの場合_nullを返す() {
        assertThat(new Organization(0, null).toDisplayString()).isNull();
      }

      /**
       * 社先が1で所属形態が null の場合に null を返すことを確かめる。 社先の数だけでは所属を表せないためである。
       *
       * @given 社先が 1、所属形態が null
       * @when toDisplayString を実行する
       * @then null を返す
       */
      @Test
      void 社先が1で所属形態がnullの場合_nullを返す() {
        assertThat(new Organization(1, null).toDisplayString()).isNull();
      }

      /**
       * 社先が0で所属形態が空文字の場合に null を返すことを確かめる。 形態が空のまま弊社所属だけで一致させると意図しない要員が一致するためである。
       *
       * @given 社先が 0、所属形態が空文字
       * @when toDisplayString を実行する
       * @then null を返す
       */
      @Test
      void 社先が0で所属形態が空文字の場合_nullを返す() {
        assertThat(new Organization(0, "").toDisplayString()).isNull();
      }
    }
  }
}
