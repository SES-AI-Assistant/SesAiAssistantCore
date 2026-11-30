package copel.sesproductpackage.core.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import copel.sesproductpackage.core.util.Properties;
import copel.sesproductpackage.core.util.SsmParameterKey;
import copel.sesproductpackage.tools.testsupport.clock.FixedClock;
import copel.sesproductpackage.tools.testsupport.config.TestProperty;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.LambdaClientBuilder;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;

/** {@link SkillSheet} の単体テスト。 */
@FixedClock("2026-01-15T12:00:00+09:00")
class SkillSheetTest {

  /** markitdown-lambda の呼び出しを差し替えるための Lambda クライアントのモック。 */
  private LambdaClient lambdaClient;

  /** Lambda クライアントの構築を差し替えるハンドル。テスト後に解除する。 */
  private MockedStatic<LambdaClient> lambdaStatic;

  /** SkillSheet が出力するログを集めるアペンダー。ログの重大度を確かめるテストだけが使う。 */
  private final ListAppender<ILoggingEvent> logAppender = new ListAppender<>();

  @BeforeEach
  void Lambdaの呼び出しを差し替える() {
    logAppender.start();
    ((Logger) LoggerFactory.getLogger(SkillSheet.class)).addAppender(logAppender);
    lambdaClient = mock(LambdaClient.class);
    LambdaClientBuilder builder = mock(LambdaClientBuilder.class, RETURNS_SELF);
    when(builder.build()).thenReturn(lambdaClient);
    lambdaStatic = mockStatic(LambdaClient.class);
    lambdaStatic.when(LambdaClient::builder).thenReturn(builder);
    // markitdown-lambda の関数名は呼び出し時に設定から読むため、テストでは名前を設定しておく
    Properties.putForTest(SsmParameterKey.MARKITDOWN_NAME.getKey(), "markitdown-fn");
  }

  @AfterEach
  void Lambdaの差し替えを解除する() {
    ((Logger) LoggerFactory.getLogger(SkillSheet.class)).detachAppender(logAppender);
    logAppender.stop();
    lambdaStatic.close();
    Properties.removeForTest(SsmParameterKey.MARKITDOWN_NAME.getKey());
  }

  /**
   * markitdown-lambda が指定の応答を返すように設定する。
   *
   * @param json 応答の JSON 文字列
   */
  private void markitdownが応答する(final String json) {
    when(lambdaClient.invoke(any(InvokeRequest.class)))
        .thenReturn(InvokeResponse.builder().payload(SdkBytes.fromUtf8String(json)).build());
  }

  /** markitdown-lambda の呼び出しが失敗するように設定し、ローカルの解析へ進ませる。 */
  private void markitdownが失敗する() {
    lambdaStatic.when(LambdaClient::builder).thenThrow(new IllegalStateException("起動失敗"));
  }

  /**
   * Excel の xlsx 形式のバイト列を作る。1 行目に文字列 "a" と数値 1.5 を入れる。
   *
   * @return xlsx のバイト列
   * @throws IOException 作成に失敗した場合
   */
  private static byte[] xlsxを作る() throws IOException {
    try (XSSFWorkbook workbook = new XSSFWorkbook();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Row row = workbook.createSheet().createRow(0);
      row.createCell(0).setCellValue("a");
      row.createCell(1).setCellValue(1.5);
      workbook.write(out);
      return out.toByteArray();
    }
  }

  /**
   * Excel の xls 形式のバイト列を作る。1 行目に文字列 "a" と数値 1.5 を入れる。
   *
   * @return xls のバイト列
   * @throws IOException 作成に失敗した場合
   */
  private static byte[] xlsを作る() throws IOException {
    try (HSSFWorkbook workbook = new HSSFWorkbook();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Sheet sheet = workbook.createSheet();
      Row row = sheet.createRow(0);
      Cell first = row.createCell(0);
      first.setCellValue("a");
      row.createCell(1).setCellValue(1.5);
      workbook.write(out);
      return out.toByteArray();
    }
  }

  /**
   * Word の docx 形式のバイト列を作る。段落に "本文"、表の 1 セルに "セル" を入れる。
   *
   * @return docx のバイト列
   * @throws IOException 作成に失敗した場合
   */
  private static byte[] docxを作る() throws IOException {
    try (XWPFDocument document = new XWPFDocument();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      document.createParagraph().createRun().setText("本文");
      XWPFTable table = document.createTable(1, 1);
      table.getRow(0).getCell(0).setText("セル");
      document.write(out);
      return out.toByteArray();
    }
  }

  /**
   * Word の doc 形式のバイト列を読み込む。本文は "本文" の 1 行である。
   *
   * <p>HWPF は空の文書を作れないため、macOS の textutil で作った固定のファイルを使う。
   *
   * @return doc のバイト列
   * @throws IOException 読み込みに失敗した場合
   */
  private static byte[] docを読み込む() throws IOException {
    try (InputStream in = SkillSheetTest.class.getResourceAsStream("/fixtures/skill-sample.doc")) {
      return in.readAllBytes();
    }
  }

  /**
   * PDF のバイト列を作る。本文に "Hello" を入れる。
   *
   * @return pdf のバイト列
   * @throws IOException 作成に失敗した場合
   */
  private static byte[] pdfを作る() throws IOException {
    try (PDDocument document = new PDDocument();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(PDType1Font.HELVETICA, 12);
        stream.newLineAtOffset(50, 700);
        stream.showText("Hello");
        stream.endText();
      }
      document.save(out);
      return out.toByteArray();
    }
  }

  /**
   * Excel の xlsx 形式のバイト列を作る。1 シート目に "a", 1.5、2 シート目に "b", 2.5 を入れる。
   *
   * @return 複数シートを持つ xlsx のバイト列
   * @throws IOException 作成に失敗した場合
   */
  private static byte[] multiSheetXlsxを作る() throws IOException {
    try (XSSFWorkbook workbook = new XSSFWorkbook();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      Row row1 = workbook.createSheet("経歴1").createRow(0);
      row1.createCell(0).setCellValue("a");
      row1.createCell(1).setCellValue(1.5);
      Row row2 = workbook.createSheet("経歴2").createRow(0);
      row2.createCell(0).setCellValue("b");
      row2.createCell(1).setCellValue(2.5);
      workbook.write(out);
      return out.toByteArray();
    }
  }

  /**
   * Excel の xls 形式のバイト列を作る。1 シート目に "a"、2 シート目に "b" を入れる。
   *
   * @return 複数シートを持つ xls のバイト列
   * @throws IOException 作成に失敗した場合
   */
  private static byte[] multiSheetXlsを作る() throws IOException {
    try (HSSFWorkbook workbook = new HSSFWorkbook();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      workbook.createSheet("経歴1").createRow(0).createCell(0).setCellValue("a");
      workbook.createSheet("経歴2").createRow(0).createCell(0).setCellValue("b");
      workbook.write(out);
      return out.toByteArray();
    }
  }

  /**
   * 空のシートだけを持つ xlsx のバイト列を作る。
   *
   * @return 空の xlsx のバイト列
   * @throws IOException 作成に失敗した場合
   */
  private static byte[] emptyXlsxを作る() throws IOException {
    try (XSSFWorkbook workbook = new XSSFWorkbook();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      workbook.createSheet("空シート");
      workbook.write(out);
      return out.toByteArray();
    }
  }

  @Nested
  class コンストラクタ {

    @Nested
    class 正常系 {

      /**
       * 引数なしで生成した場合、各項目が未設定であることを確かめる。 解析前の状態を空として扱わないと解析結果と混同するので、未設定の状態にする。
       *
       * @given 引数を指定しない
       * @when 生成する
       * @then ファイルの項目が null のインスタンスを返す
       */
      @Test
      void 引数なしで生成した場合_各項目が未設定のインスタンスを返す() {
        SkillSheet skillSheet = new SkillSheet();

        assertThat(skillSheet.getFileId()).isNull();
        assertThat(skillSheet.getFileName()).isNull();
        assertThat(skillSheet.getFileContentSummary()).isNull();
      }
    }
  }

  @Nested
  class コンストラクタ_String_String_String {

    @Nested
    class 正常系 {

      /**
       * ファイルの ID と名前と内容を指定した場合、その値を保持することを確かめる。 読み込んだスキルシートの情報を後続の処理へ渡さないと情報が失われるので、値を保持する。
       *
       * @given ファイル ID が "F001"、ファイル名が "skill.xlsx"、内容が "本文"
       * @when 生成する
       * @then 指定した ID と名前を保持し、内容の取得で "本文" を返す
       */
      @Test
      void ファイルの情報を指定した場合_指定した値を保持するインスタンスを返す() {
        SkillSheet skillSheet = new SkillSheet("F001", "skill.xlsx", "本文");

        assertThat(skillSheet.getFileId()).isEqualTo("F001");
        assertThat(skillSheet.getFileName()).isEqualTo("skill.xlsx");
        assertThat(skillSheet.getFileContent()).isEqualTo("本文");
      }
    }
  }

  @Nested
  class setFileContentFromByte {

    @Nested
    class 正常系 {

      /**
       * markitdown-lambda が本文を返す場合は、その本文をファイル内容に設定することを確かめる。 markitdown
       * の変換結果を使わないと精度の高い本文が無駄になるので、変換結果を優先する。
       *
       * @given ファイル名が "skill.docx"、markitdown-lambda が本文 "# 本文" を返す
       * @when setFileContentFromByte をバイト列で実行する
       * @then ファイル内容が "# 本文" になる
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void markitdownが本文を返す場合_本文の内容を返す() throws IOException {
        markitdownが応答する("{\"success\":true,\"markdown\":\"# 本文\"}");
        SkillSheet skillSheet = new SkillSheet("F001", "skill.docx", null);

        skillSheet.setFileContentFromByte(new byte[] {1, 2, 3});

        assertThat(skillSheet.getFileContent()).isEqualTo("# 本文");
      }
    }

    @Nested
    class 異常系 {

      /**
       * markitdown-lambda が本文を返さない場合は、ローカルの解析の本文を返すことを確かめる。 変換が失敗しても Excel から本文を取り出せることを守る。
       *
       * @given markitdown-lambda が本文を返さない応答、ファイル名が "skill.xlsx"、Excel の内容がある
       * @when setFileContentFromByte をバイト列で実行する
       * @then ローカルの解析の本文 "a,1.5,\n" を返し、ERROR を出力しない
       * @throws IOException 読み込みに失敗した場合
       */
      @ValueSource(
          strings = {
            "{\"success\":false,\"error\":{\"type\":\"X\",\"message\":\"失敗\"}}",
            "{\"success\":false}",
            "{\"success\":true}",
            "{\"success\":true,\"markdown\":\"  \"}"
          })
      @ParameterizedTest
      void markitdownが本文を返さない場合_ローカル解析の本文を返す(final String json) throws IOException {
        markitdownが応答する(json);
        SkillSheet skillSheet = new SkillSheet("F001", "skill.xlsx", null);

        skillSheet.setFileContentFromByte(xlsxを作る());

        assertThat(skillSheet.getFileContent()).isEqualTo("a,1.5,\n");
        assertThat(logAppender.list)
            .extracting(ILoggingEvent::getLevel)
            .contains(Level.WARN)
            .doesNotContain(Level.ERROR);
      }

      /**
       * markitdown-lambda の呼び出しに失敗した場合は、docx のローカル解析の本文を返すことを確かめる。 Word
       * の段落と表が連結されないと表の内容が本文から抜けるので、段落と表を両方取り出す。
       *
       * @given markitdown-lambda の呼び出しが失敗する、ファイル名が "skill.docx"
       * @when setFileContentFromByte をバイト列で実行する
       * @then 段落の "本文" と表の "セル" を連結した文字列を返し、ERROR を出力しない
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void docxの場合_段落と表の文字を連結した本文を返す() throws IOException {
        markitdownが失敗する();
        SkillSheet skillSheet = new SkillSheet("F001", "skill.docx", null);

        skillSheet.setFileContentFromByte(docxを作る());

        assertThat(skillSheet.getFileContent()).isEqualTo("本文\nセル\t\n");
        assertThat(logAppender.list)
            .extracting(ILoggingEvent::getLevel)
            .contains(Level.WARN)
            .doesNotContain(Level.ERROR);
      }

      /**
       * markitdown-lambda の呼び出しに失敗した場合は、doc のローカル解析の本文を返すことを確かめる。 古い Word
       * の本文を取り出せないと旧形式のスキルシートが読めないので、doc の経路を固定する。
       *
       * @given markitdown-lambda の呼び出しが失敗する、ファイル名が "skill.doc"
       * @when setFileContentFromByte をバイト列で実行する
       * @then 本文の "本文" を含む文字列を返す
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void docの場合_本文を含む文字列を返す() throws IOException {
        markitdownが失敗する();
        SkillSheet skillSheet = new SkillSheet("F001", "skill.doc", null);

        skillSheet.setFileContentFromByte(docを読み込む());

        assertThat(skillSheet.getFileContent()).contains("本文");
      }

      /**
       * markitdown-lambda の呼び出しに失敗した場合は、pdf のローカル解析の本文を返すことを確かめる。 PDF の本文を取り出せないと PDF
       * のスキルシートが読めないので、pdf の経路を固定する。
       *
       * @given markitdown-lambda の呼び出しが失敗する、ファイル名が "skill.pdf"
       * @when setFileContentFromByte をバイト列で実行する
       * @then 本文の "Hello" を含む文字列を返す
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void pdfの場合_本文を含む文字列を返す() throws IOException {
        markitdownが失敗する();
        SkillSheet skillSheet = new SkillSheet("F001", "skill.pdf", null);

        skillSheet.setFileContentFromByte(pdfを作る());

        assertThat(skillSheet.getFileContent()).contains("Hello");
      }

      /**
       * markitdown-lambda の呼び出しに失敗した場合は、xls のローカル解析の本文を返すことを確かめる。 旧形式の Excel
       * のセルを取り出せないと旧形式のスキルシートが読めないので、xls の経路を固定する。
       *
       * @given markitdown-lambda の呼び出しが失敗する、ファイル名が "skill.xls"
       * @when setFileContentFromByte をバイト列で実行する
       * @then セルの値をカンマと改行で連結した "a,1.5,\n" を返す
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void xlsの場合_セルの値を連結した本文を返す() throws IOException {
        markitdownが失敗する();
        SkillSheet skillSheet = new SkillSheet("F001", "skill.xls", null);

        skillSheet.setFileContentFromByte(xlsを作る());

        assertThat(skillSheet.getFileContent()).isEqualTo("a,1.5,\n");
      }

      /**
       * 対象外の拡張子の場合は、ローカル解析でもファイル内容を設定しないことを確かめる。 対象外の形式を解析すると誤った本文が保存されるので、何もしない。
       *
       * @given markitdown-lambda の呼び出しが失敗する、ファイル名が "memo.txt"
       * @when setFileContentFromByte をバイト列で実行する
       * @then 何もしない
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void 対象外の拡張子の場合_何もしない() throws IOException {
        markitdownが失敗する();
        SkillSheet skillSheet = new SkillSheet("F001", "memo.txt", null);

        skillSheet.setFileContentFromByte(new byte[] {1});

        assertThat(skillSheet.getFileContent()).isNull();
      }
    }

    @Nested
    class 境界値 {

      /**
       * ファイル名が未設定の場合は、何もしないことを確かめる。 ファイル名が無いと形式を判定できないので、解析せずに終わる。
       *
       * @given ファイル名が null、データが空でない
       * @when setFileContentFromByte をバイト列で実行する
       * @then 何もしない
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void ファイル名が未設定の場合_何もしない() throws IOException {
        SkillSheet skillSheet = new SkillSheet("F001", null, null);

        skillSheet.setFileContentFromByte(new byte[] {1});

        verify(lambdaClient, org.mockito.Mockito.never()).invoke(any(InvokeRequest.class));
        assertThat(skillSheet.getFileContent()).isNull();
      }

      /**
       * データが null の場合は、何もしないことを確かめる。 データが無いと解析できないので、何もしない。
       *
       * @given ファイル名が "skill.docx"、データが null
       * @when setFileContentFromByte を null で実行する
       * @then 何もしない
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void データがnullの場合_何もしない() throws IOException {
        SkillSheet skillSheet = new SkillSheet("F001", "skill.docx", null);

        skillSheet.setFileContentFromByte(null);

        verify(lambdaClient, org.mockito.Mockito.never()).invoke(any(InvokeRequest.class));
        assertThat(skillSheet.getFileContent()).isNull();
      }

      /**
       * 本文が空白で対象外の拡張子の場合は、何もしないことを確かめる。 解析できない形式の本文を設定すると誤った内容が保存されるので、何もしない。
       *
       * @given markitdown-lambda が空白だけの本文を返す、ファイル名が "memo.txt"
       * @when setFileContentFromByte をバイト列で実行する
       * @then 何もしない
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void 本文が空白で対象外の拡張子の場合_何もしない() throws IOException {
        markitdownが応答する("{\"success\":true,\"markdown\":\"  \"}");
        SkillSheet skillSheet = new SkillSheet("F001", "memo.txt", null);

        skillSheet.setFileContentFromByte(new byte[] {1});

        assertThat(skillSheet.getFileContent()).isNull();
      }

      /**
       * markitdown-lambda が正常応答で空文字を返した場合に、WARN ログへ空テキスト理由を出力することを確かめる。 error
       * が空でも不明なエラーと誤認させないためである。
       *
       * @given markitdown-lambda が空の markdown を持つ正常 JSON を返す
       * @when setFileContentFromByte を実行する
       * @then WARN ログに "抽出されたテキストが空でした" が含まれ "不明なエラー" が含まれない
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void markitdownが正常応答で空文字を返す場合_空テキスト理由のWARNログとフォールバック本文を更新する() throws IOException {
        markitdownが応答する("{\"success\":true,\"markdown\":\"\"}");
        SkillSheet skillSheet = new SkillSheet("F001", "skill.xlsx", null);

        skillSheet.setFileContentFromByte(xlsxを作る());

        assertThat(skillSheet.getFileContent()).isEqualTo("a,1.5,\n");
        assertThat(logAppender.list)
            .filteredOn(event -> event.getLevel() == Level.WARN)
            .extracting(ILoggingEvent::getFormattedMessage)
            .anyMatch(msg -> msg.contains("抽出されたテキストが空でした"))
            .noneMatch(msg -> msg.contains("不明なエラー"));
      }
    }
  }

  @Nested
  class setFileContentFromS3 {

    @Nested
    class 正常系 {

      /**
       * S3 バケットとキーを指定した場合、S3 参照モードで markitdown-lambda を呼び出して本文を設定することを確かめる。 S3 上の原本を Base64
       * 化せずに直接変換するためである。
       *
       * @given ファイル名 "skill.xlsx"、S3 バケット "skillsheet-bucket"、キー "F001_skill.xlsx"
       * @when setFileContentFromS3 を実行する
       * @then S3 参照ペイロードで Lambda を呼び出し、返却 Markdown で本文を更新する
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void S3参照が有効な場合_S3モードでmarkitdownを呼び出し本文を更新する() throws IOException {
        markitdownが応答する("{\"success\":true,\"markdown\":\"# S3本文\"}");
        SkillSheet skillSheet = new SkillSheet("F001", "skill.xlsx", null);

        skillSheet.setFileContentFromS3("skillsheet-bucket", "F001_skill.xlsx", new byte[] {1});

        assertThat(skillSheet.getFileContent()).isEqualTo("# S3本文");
        ArgumentCaptor<InvokeRequest> captor = ArgumentCaptor.forClass(InvokeRequest.class);
        verify(lambdaClient).invoke(captor.capture());
        String sentJson = captor.getValue().payload().asUtf8String();
        assertThat(sentJson)
            .contains("\"bucket\":\"skillsheet-bucket\"")
            .contains("\"key\":\"F001_skill.xlsx\"")
            .contains("\"filename\":\"skill.xlsx\"")
            .doesNotContain("file_base64");
      }
    }

    @Nested
    class 異常系 {

      /**
       * S3 参照の markitdown-lambda 呼び出しが失敗した場合、fallbackData でローカルパースへフォールバックすることを確かめる。
       * 変換基盤の一時障害時にも業務継続を保つためである。
       *
       * @given markitdown-lambda が失敗し、ファイル名 "SKILL.XLSX" の複数シート xlsx バイナリがある
       * @when setFileContentFromS3 を実行する
       * @then 大文字拡張子でも全シートから抽出した本文を設定し、WARN のみ出力する
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void S3モードが失敗した場合_ローカルパースの結果で本文を更新する() throws IOException {
        markitdownが失敗する();
        SkillSheet skillSheet = new SkillSheet("F001", "SKILL.XLSX", null);

        skillSheet.setFileContentFromS3(
            "skillsheet-bucket", "F001_SKILL.XLSX", multiSheetXlsxを作る());

        assertThat(skillSheet.getFileContent()).isEqualTo("a,1.5,\nb,2.5,\n");
        assertThat(logAppender.list)
            .extracting(ILoggingEvent::getLevel)
            .contains(Level.WARN)
            .doesNotContain(Level.ERROR);
      }

      /**
       * S3 モードが空文字を返した場合にローカルパースへフォールバックすることを確かめる。 空の応答のまま処理を継続して案件抽出を失敗させないためである。
       *
       * @given markitdown-lambda が空の markdown を返す、複数シートの xls バイナリ
       * @when setFileContentFromS3 を実行する
       * @then 全シートの本文を設定し、WARN ログに "抽出されたテキストが空でした" を出す
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void S3モードが空文字を返した場合_ローカルパースの結果で本文を更新する() throws IOException {
        markitdownが応答する("{\"success\":true,\"markdown\":\"\"}");
        SkillSheet skillSheet = new SkillSheet("F001", "SKILL.XLS", null);

        skillSheet.setFileContentFromS3("skillsheet-bucket", "F001_SKILL.XLS", multiSheetXlsを作る());

        assertThat(skillSheet.getFileContent()).isEqualTo("a,\nb,\n");
        assertThat(logAppender.list)
            .filteredOn(event -> event.getLevel() == Level.WARN)
            .extracting(ILoggingEvent::getFormattedMessage)
            .anyMatch(msg -> msg.contains("抽出されたテキストが空でした"));
      }
    }

    @Nested
    class 境界値 {

      /**
       * ファイル名が null の場合は Lambda を呼ばず何もしないことを確かめる。 拡張子が不明なファイルに対する無駄な外部呼び出しを防ぐためである。
       *
       * @given ファイル名が null
       * @when setFileContentFromS3 を実行する
       * @then Lambda を呼ばず fileContent も null のままにする
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void ファイル名がnullの場合_何もしない() throws IOException {
        SkillSheet skillSheet = new SkillSheet("F001", null, null);

        skillSheet.setFileContentFromS3("skillsheet-bucket", "F001_skill.xlsx", xlsxを作る());

        verify(lambdaClient, org.mockito.Mockito.never()).invoke(any(InvokeRequest.class));
        assertThat(skillSheet.getFileContent()).isNull();
      }

      /**
       * S3 バケットまたはキーが未指定で fallbackData がある場合は、ローカルパースを実行することを確かめる。 S3
       * 配置が無い経路でもフォールバックデータで抽出するためである。
       *
       * @given S3 バケットまたはキーが空白・null、fallbackData が xlsx バイナリ
       * @when setFileContentFromS3 を実行する
       * @then Lambda を呼ばずにローカルパースで本文を設定する
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void S3情報が未指定でfallbackDataがある場合_ローカルパースの結果で本文を更新する() throws IOException {
        SkillSheet skillSheet1 = new SkillSheet("F001", "skill.xlsx", null);
        skillSheet1.setFileContentFromS3(null, "key", xlsxを作る());
        assertThat(skillSheet1.getFileContent()).isEqualTo("a,1.5,\n");

        SkillSheet skillSheet2 = new SkillSheet("F001", "skill.xlsx", null);
        skillSheet2.setFileContentFromS3(" ", "key", xlsxを作る());
        assertThat(skillSheet2.getFileContent()).isEqualTo("a,1.5,\n");

        SkillSheet skillSheet3 = new SkillSheet("F001", "skill.xlsx", null);
        skillSheet3.setFileContentFromS3("bucket", null, xlsxを作る());
        assertThat(skillSheet3.getFileContent()).isEqualTo("a,1.5,\n");

        SkillSheet skillSheet4 = new SkillSheet("F001", "skill.xlsx", null);
        skillSheet4.setFileContentFromS3("bucket", "  ", xlsxを作る());
        assertThat(skillSheet4.getFileContent()).isEqualTo("a,1.5,\n");

        verify(lambdaClient, org.mockito.Mockito.never()).invoke(any(InvokeRequest.class));
      }

      /**
       * S3 情報が未指定かつ fallbackData も null の場合は何もしないことを確かめる。 入力手段が一切無い場合に安全に処理をスキップするためである。
       *
       * @given S3 バケットが null、fallbackData が null
       * @when setFileContentFromS3 を実行する
       * @then fileContent は null のままにする
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void S3情報が未指定かつfallbackDataもnullの場合_何もしない() throws IOException {
        SkillSheet skillSheet = new SkillSheet("F001", "skill.xlsx", null);

        skillSheet.setFileContentFromS3(null, null, null);

        verify(lambdaClient, org.mockito.Mockito.never()).invoke(any(InvokeRequest.class));
        assertThat(skillSheet.getFileContent()).isNull();
      }

      /**
       * S3 モードが失敗し fallbackData が null の場合でも例外を投げないことを確かめる。 フォールバック用データが無い場合も安全に中断できるようにするためである。
       *
       * @given markitdown-lambda が失敗する、fallbackData が null
       * @when setFileContentFromS3 を実行する
       * @then 例外を投げず fileContent は null のままにする
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void S3モードが失敗しfallbackDataがnullの場合_何もしない() throws IOException {
        markitdownが失敗する();
        SkillSheet skillSheet = new SkillSheet("F001", "skill.xlsx", null);

        skillSheet.setFileContentFromS3("skillsheet-bucket", "F001_skill.xlsx", null);

        assertThat(skillSheet.getFileContent()).isNull();
      }
    }
  }

  @Nested
  class fallbackLocalParse {

    @Nested
    class 正常系 {

      /**
       * 拡張子が大文字であっても大文字小文字を区別せず抽出できることを確かめる。 クライアントがアップロードした大文字拡張子ファイルでも解析できるようにするためである。
       *
       * @given 大文字拡張子のファイル名と各形式のバイナリ
       * @when fallbackLocalParse を実行する
       * @then すべての形式で本文が抽出される
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void 大文字拡張子の場合_全形式から抽出した本文を更新する() throws IOException {
        SkillSheet docx = new SkillSheet("F001", "SKILL.DOCX", null);
        docx.fallbackLocalParse(docxを作る());
        assertThat(docx.getFileContent()).isEqualTo("本文\nセル\t\n");

        SkillSheet doc = new SkillSheet("F001", "SKILL.DOC", null);
        doc.fallbackLocalParse(docを読み込む());
        assertThat(doc.getFileContent()).contains("本文");

        SkillSheet pdf = new SkillSheet("F001", "SKILL.PDF", null);
        pdf.fallbackLocalParse(pdfを作る());
        assertThat(pdf.getFileContent()).contains("Hello");

        SkillSheet xlsx = new SkillSheet("F001", "SKILL.XLSX", null);
        xlsx.fallbackLocalParse(multiSheetXlsxを作る());
        assertThat(xlsx.getFileContent()).isEqualTo("a,1.5,\nb,2.5,\n");

        SkillSheet xls = new SkillSheet("F001", "SKILL.XLS", null);
        xls.fallbackLocalParse(multiSheetXlsを作る());
        assertThat(xls.getFileContent()).isEqualTo("a,\nb,\n");
      }
    }

    @Nested
    class 境界値 {

      /**
       * ファイル名またはデータが null の場合は何もしないことを確かめる。 不完全な入力で NullPointerException を起こさないためである。
       *
       * @given ファイル名が null、またはデータが null
       * @when fallbackLocalParse を実行する
       * @then fileContent は null のままにする
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void ファイル名またはデータがnullの場合_何もしない() throws IOException {
        SkillSheet noName = new SkillSheet("F001", null, null);
        noName.fallbackLocalParse(xlsxを作る());
        assertThat(noName.getFileContent()).isNull();

        SkillSheet noData = new SkillSheet("F001", "skill.xlsx", null);
        noData.fallbackLocalParse(null);
        assertThat(noData.getFileContent()).isNull();
      }

      /**
       * ローカルフォールバックで抽出したテキストが 0 文字の場合に、空テキストである旨を INFO ログに出力することを確かめる。 解析不能な空ファイルの原因調査を容易にするためである。
       *
       * @given 空のシートだけを持つ xlsx バイナリ
       * @when fallbackLocalParse を実行する
       * @then fileContent が空文字になり、INFO ログへ 0 文字である旨を出力する
       * @throws IOException 読み込みに失敗した場合
       */
      @Test
      void 抽出結果が0文字の場合_空文字で本文を更新する() throws IOException {
        SkillSheet empty = new SkillSheet("F001", "empty.xlsx", null);
        empty.fallbackLocalParse(emptyXlsxを作る());

        assertThat(empty.getFileContent()).isEmpty();
        assertThat(logAppender.list)
            .filteredOn(event -> event.getLevel() == Level.INFO)
            .extracting(ILoggingEvent::getFormattedMessage)
            .anyMatch(msg -> msg.contains("0文字"));
      }
    }
  }

  @Nested
  class getFileUrl {

    @Nested
    class 正常系 {

      /**
       * ファイルの公開 URL を、バケット名と東京リージョンと保存キーから組み立てることを確かめる。 URL の形式が変わると保存先の資料が開けなくなるので、形式を固定する。
       *
       * @given 設定値 S3_BUCKET_NAME が "nectar-bucket"、ファイル ID が "F001"、ファイル名が "skill.xlsx"
       * @when getFileUrl を実行する
       * @then 東京リージョンの S3 の URL を返す
       */
      @TestProperty(key = "S3_BUCKET_NAME", value = "nectar-bucket")
      @Test
      void ファイルIDとファイル名がある場合_S3の公開URLを返す() {
        SkillSheet skillSheet = new SkillSheet("F001", "skill.xlsx", null);

        assertThat(skillSheet.getFileUrl())
            .isEqualTo("https://nectar-bucket.s3.ap-northeast-1.amazonaws.com/F001_skill.xlsx");
      }
    }

    @Nested
    class 境界値 {

      /**
       * 保存キーが決められない場合は、ダウンロードURLも null を返すことを確かめる。 保存キーが無い状態で URL を作ると無効なリンクになるので、null を返す。
       *
       * @given ファイル ID とファイル名が null
       * @when getFileUrl を実行する
       * @then null を返す
       */
      @TestProperty(key = "S3_BUCKET_NAME", value = "nectar-bucket")
      @Test
      void 保存キーが無い場合_nullを返す() {
        assertThat(new SkillSheet(null, null, null).getFileUrl()).isNull();
      }
    }
  }

  @Nested
  class getObjectKey {

    @Nested
    class 正常系 {

      /**
       * ファイル ID がファイル名で終わらない場合は、ID とファイル名を連結したキーを返すことを確かめる。 キーの形式が変わると既存の保存先と一致しなくなるので、形式を固定する。
       *
       * @given ファイル ID が "F001"、ファイル名が "skill.xlsx"
       * @when getObjectKey を実行する
       * @then "F001_skill.xlsx" を返す
       */
      @Test
      void ファイルIDがファイル名で終わらない場合_IDとファイル名を連結したキーを返す() {
        assertThat(new SkillSheet("F001", "skill.xlsx", null).getObjectKey())
            .isEqualTo("F001_skill.xlsx");
      }

      /**
       * ファイル ID がファイル名で終わる場合は、ファイル ID をそのままキーとして返すことを確かめる。 同じファイル名が二重に付くと保存先のキーが見つからなくなるので、ID を返す。
       *
       * @given ファイル ID が "F001_skill.xlsx"、ファイル名が "skill.xlsx"
       * @when getObjectKey を実行する
       * @then "F001_skill.xlsx" を返す
       */
      @Test
      void ファイルIDがファイル名で終わる場合_ファイルIDを返す() {
        assertThat(new SkillSheet("F001_skill.xlsx", "skill.xlsx", null).getObjectKey())
            .isEqualTo("F001_skill.xlsx");
      }
    }

    @Nested
    class 境界値 {

      /**
       * ファイル ID が未設定でファイル名だけがある場合は、ファイル名をキーとして返すことを確かめる。
       * 片方の情報しかない場合も保存先を特定できないとスキルシートを取り出せないので、ファイル名を使う。
       *
       * @given ファイル ID が null、ファイル名が "skill.xlsx"
       * @when getObjectKey を実行する
       * @then "skill.xlsx" を返す
       */
      @Test
      void ファイルIDが未設定でファイル名がある場合_ファイル名を返す() {
        assertThat(new SkillSheet(null, "skill.xlsx", null).getObjectKey()).isEqualTo("skill.xlsx");
      }

      /**
       * ファイル名が未設定でファイル ID だけがある場合は、ファイル ID をキーとして返すことを確かめる。
       * 片方の情報しかない場合も保存先を特定できないとスキルシートを取り出せないので、ID を使う。
       *
       * @given ファイル ID が "F001"、ファイル名が null
       * @when getObjectKey を実行する
       * @then "F001" を返す
       */
      @Test
      void ファイル名が未設定でファイルIDがある場合_ファイルIDを返す() {
        assertThat(new SkillSheet("F001", null, null).getObjectKey()).isEqualTo("F001");
      }

      /**
       * ファイル ID とファイル名が両方未設定の場合は null を返すことを確かめる。 保存先を決められない状態で null を返さないと誤ったキーで検索してしまうので、null
       * を返す。
       *
       * @given ファイル ID とファイル名が null
       * @when getObjectKey を実行する
       * @then null を返す
       */
      @Test
      void ファイルIDとファイル名が両方未設定の場合_nullを返す() {
        assertThat(new SkillSheet(null, null, null).getObjectKey()).isNull();
      }
    }
  }

  @Nested
  class getFileContent {

    @Nested
    class 正常系 {

      /**
       * 本文が上限を超える場合は、上限の文字数ちょうどの先頭部分を返すことを確かめる。 上限を超えた本文を保存すると DB の列に入らないので、上限の文字数で切る。
       *
       * @given 設定値の上限が 5、ファイル内容が "abcdefgh"
       * @when getFileContent を実行する
       * @then 先頭 5 文字の "abcde" を返す
       */
      @TestProperty(key = "SES_AI_T_SKILLSHEET_MAX_RAW_CONTENT_LENGTH", value = "5")
      @Test
      void 本文が上限を超える場合_上限の文字数の先頭部分を返す() {
        assertThat(new SkillSheet("F001", "skill.xlsx", "abcdefgh").getFileContent())
            .isEqualTo("abcde");
      }

      /**
       * 本文に NUL 文字が含まれる場合は、NUL 文字を除いた本文を返すことを確かめる。 NUL 文字は DB
       * の文字列に保存できず、そのまま渡すと重複チェックや登録が失敗するためである。
       *
       * @given 設定値の上限が 0、ファイル内容が NUL 文字を挟んだ "ab\0cd\0"
       * @when getFileContent を実行する
       * @then NUL 文字を除いた "abcd" を返す
       */
      @TestProperty(key = "SES_AI_T_SKILLSHEET_MAX_RAW_CONTENT_LENGTH", value = "0")
      @Test
      void 本文にNUL文字が含まれる場合_NUL文字を除いた本文を返す() {
        assertThat(new SkillSheet("F001", "skill.xlsx", "ab\u0000cd\u0000").getFileContent())
            .isEqualTo("abcd");
      }

      /**
       * NUL 文字を含む本文が上限を超える場合は、NUL 文字を除いてから上限の文字数で切ることを確かめる。 NUL 文字を数えたまま切ると、保存できる本文が上限より短くなるためである。
       *
       * @given 設定値の上限が 4、ファイル内容が "a\0b\0cdef"
       * @when getFileContent を実行する
       * @then NUL 文字を除いた先頭 4 文字の "abcd" を返す
       */
      @TestProperty(key = "SES_AI_T_SKILLSHEET_MAX_RAW_CONTENT_LENGTH", value = "4")
      @Test
      void NUL文字を含む本文が上限を超える場合_NUL文字を除いた先頭部分を返す() {
        assertThat(new SkillSheet("F001", "skill.xlsx", "a\u0000b\u0000cdef").getFileContent())
            .isEqualTo("abcd");
      }
    }

    @Nested
    class 境界値 {

      /**
       * ファイル内容が未設定の場合は null を返すことを確かめる。 未抽出の本文を空文字として扱うと抽出済みと誤認するので、null を返す。
       *
       * @given ファイル内容が null
       * @when getFileContent を実行する
       * @then null を返す
       */
      @Test
      void ファイル内容が未設定の場合_nullを返す() {
        assertThat(new SkillSheet("F001", "skill.xlsx", null).getFileContent()).isNull();
      }

      /**
       * 上限が 0 の場合は、本文の全文を返すことを確かめる。 上限が未設定の環境で本文を切ると内容が欠けるので、全文を返す。
       *
       * @given 設定値の上限が 0、ファイル内容が "abcdefgh"
       * @when getFileContent を実行する
       * @then 全文の "abcdefgh" を返す
       */
      @TestProperty(key = "SES_AI_T_SKILLSHEET_MAX_RAW_CONTENT_LENGTH", value = "0")
      @Test
      void 上限が0の場合_全文を返す() {
        assertThat(new SkillSheet("F001", "skill.xlsx", "abcdefgh").getFileContent())
            .isEqualTo("abcdefgh");
      }

      /**
       * 本文が上限と同じ長さの場合は、全文を返すことを確かめる。 上限ちょうどの本文を切ると末尾の 1 文字が欠けるので、全文を返す。
       *
       * @given 設定値の上限が 5、ファイル内容が "abcde"
       * @when getFileContent を実行する
       * @then 全文の "abcde" を返す
       */
      @TestProperty(key = "SES_AI_T_SKILLSHEET_MAX_RAW_CONTENT_LENGTH", value = "5")
      @Test
      void 本文が上限と同じ長さの場合_全文を返す() {
        assertThat(new SkillSheet("F001", "skill.xlsx", "abcde").getFileContent())
            .isEqualTo("abcde");
      }
    }
  }

  @Nested
  class removeNoiseLines {

    @Nested
    class 正常系 {

      /**
       * 空白の行、空の表の行、区切り行の2つ目以降、3回目以降の重複行を取り除き、それ以外の行を残すことを確かめる。 読み取りの妨げになる行だけを除き、本文の内容を消さないためである。
       *
       * @given ファイル内容が見出し、空行、空白の行、表の見出し、空の表の行、区切り行2行、表の値、同じ行4回、末尾の順の Markdown
       * @when removeNoiseLines を実行する
       * @then 除去対象の行を除いた本文を返す
       */
      @Test
      void 除去対象の行を含む場合_対象の行だけを除いた本文を返す() {
        SkillSheet sheet =
            new SkillSheet(
                "F001",
                "skill.xlsx",
                "見出し\n\n   \n| 項目 | 内容 |\n|  |  |\n| --- | --- |\n| --- | --- |\n| 値 | 1 |\n"
                    + "同じ行\n同じ行\n同じ行\n同じ行\n末尾");

        sheet.removeNoiseLines();

        assertThat(sheet.getFileContent())
            .isEqualTo("見出し\n| 項目 | 内容 |\n| --- | --- |\n| 値 | 1 |\n同じ行\n同じ行\n末尾");
      }

      /**
       * 日付の範囲やスキルの名前の行は、取り除かずに残すことを確かめる。 経歴の期間やスキルを消すと、AI が経歴を読み違えるためである。
       *
       * @given ファイル内容が "2023年4月〜2024年3月"、"Java"、"SE" の3行
       * @when removeNoiseLines を実行する
       * @then 本文を変えずに返す
       */
      @Test
      void 日付とスキルの行の場合_本文と同じ文字列を返す() {
        SkillSheet sheet = new SkillSheet("F001", "skill.xlsx", "2023年4月〜2024年3月\nJava\nSE");

        sheet.removeNoiseLines();

        assertThat(sheet.getFileContent()).isEqualTo("2023年4月〜2024年3月\nJava\nSE");
      }

      /**
       * 空白の行を取り除いたあとの本文が上限以内なら、全文を返すことを確かめる。 空白の行で上限の文字数を使い切らず、本文の内容を欠かさないためである。
       *
       * @given 設定値の上限が 15000、ファイル内容が 14000 文字の本文の後に空白だけの行が2000行続く
       * @when removeNoiseLines を実行して getFileContent を実行する
       * @then 14000文字の本文の全文を返す
       */
      @TestProperty(key = "SES_AI_T_SKILLSHEET_MAX_RAW_CONTENT_LENGTH", value = "15000")
      @Test
      void 空白の行が上限を超える場合_前処理後の全文を返す() {
        String body = "あ".repeat(14000);
        SkillSheet sheet = new SkillSheet("F001", "skill.xlsx", body + "\n" + "   \n".repeat(2000));

        sheet.removeNoiseLines();

        assertThat(sheet.getFileContent()).isEqualTo(body);
      }

      /**
       * 前処理のあとで上限の文字数に切り詰めることを確かめる。 先頭の空白の行を切り詰めの前に取り除かないと、本文の先頭が上限の分だけ欠けるためである。
       *
       * @given 設定値の上限が 15000、ファイル内容が 100 行の空白の行と 15100 文字の本文
       * @when removeNoiseLines を実行して getFileContent を実行する
       * @then 空白の行を除いた本文の先頭15000文字を返す
       */
      @TestProperty(key = "SES_AI_T_SKILLSHEET_MAX_RAW_CONTENT_LENGTH", value = "15000")
      @Test
      void 前処理後も上限を超える場合_前処理後の先頭部分を返す() {
        SkillSheet sheet =
            new SkillSheet("F001", "skill.xlsx", "   \n".repeat(100) + "い".repeat(15100));

        sheet.removeNoiseLines();

        assertThat(sheet.getFileContent()).isEqualTo("い".repeat(15000));
      }

      /**
       * Markdown 表の NaN セルと Unnamed ヘッダーを空欄へ正規化し、空セル列を圧縮することを確かめる。 無意味な空列と空行を除いてトークン数を抑えるためである。
       *
       * @given Unnamed と NaN 列および NaN のみ行を含む Markdown 表
       * @when removeNoiseLines を実行する
       * @then 空セル列と空セル行を除去した本文を返す
       */
      @Test
      void Markdown表にNaNと空セル列がある場合_圧縮した本文を返す() {
        SkillSheet sheet =
            new SkillSheet(
                "F001",
                "skill.xlsx",
                "| Unnamed: 0 | 案件 | Unnamed: 2 |\n"
                    + "| --- | --- | --- |\n"
                    + "| NaN | 基幹改修 | NaN |\n"
                    + "| NaN | NaN | NaN |");

        sheet.removeNoiseLines();

        assertThat(sheet.getFileContent()).isEqualTo("| 案件 |\n| --- |\n| 基幹改修 |");
      }
    }

    @Nested
    class 境界値 {

      /**
       * ファイル内容が null の場合は、前処理をせず未抽出のままにすることを確かめる。 未抽出の本文を空文字として扱うと、抽出済みと誤認するためである。
       *
       * @given ファイル内容が null
       * @when removeNoiseLines を実行する
       * @then getFileContent が null を返す
       */
      @Test
      void ファイル内容がnullの場合_nullを返す() {
        SkillSheet sheet = new SkillSheet("F001", "skill.xlsx", null);

        sheet.removeNoiseLines();

        assertThat(sheet.getFileContent()).isNull();
      }

      /**
       * ファイル内容が空文字の場合は、例外を投げずに空文字のままにすることを確かめる。 空のファイルでも登録の処理を止めないためである。
       *
       * @given ファイル内容が空文字
       * @when removeNoiseLines を実行する
       * @then getFileContent が空文字を返す
       */
      @Test
      void ファイル内容が空文字の場合_空文字を返す() {
        SkillSheet sheet = new SkillSheet("F001", "skill.xlsx", "");

        sheet.removeNoiseLines();

        assertThat(sheet.getFileContent()).isEmpty();
      }
    }
  }
}
