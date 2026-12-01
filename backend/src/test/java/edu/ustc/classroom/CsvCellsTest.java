package edu.ustc.classroom;

import static org.assertj.core.api.Assertions.assertThat;

import edu.ustc.classroom.service.CsvCells;
import org.junit.jupiter.api.Test;

class CsvCellsTest {
    @Test
    void quotesValuesAndEscapesEmbeddedQuotes() {
        assertThat(CsvCells.cell(null)).isEqualTo("\"\"");
        assertThat(CsvCells.cell("投入")).isEqualTo("\"投入\"");
        assertThat(CsvCells.cell("a\"b")).isEqualTo("\"a\"\"b\"");
    }
    @Test
    void neutralizesSpreadsheetFormulaPrefixes() {
        assertThat(CsvCells.cell("=cmd")).isEqualTo("\"'=cmd\"");
        assertThat(CsvCells.cell("+1")).isEqualTo("\"'+1\"");
        assertThat(CsvCells.cell("-1")).isEqualTo("\"'-1\"");
        assertThat(CsvCells.cell("@x")).isEqualTo("\"'@x\"");
        assertThat(CsvCells.cell("\t=cmd")).isEqualTo("\"'\t=cmd\"");
        assertThat(CsvCells.cell("\r=cmd")).isEqualTo("\"'\r=cmd\"");
        assertThat(CsvCells.cell("投入=好")).isEqualTo("\"投入=好\"");
    }
}
