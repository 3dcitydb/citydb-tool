/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.csv;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;

class CsvReaderTest {
    @TempDir
    private Path tempDir;

    @Test
    void readsWholeRowsWithLineNumbers() throws Exception {
        try (CsvReader reader = CsvReader.of(write("\uFEFFid,a,b\nB1,x,\n\n# comment\n   \nB2,\"y,1\",z\n"),
                CsvOptions.newInstance().setCommentMarker("#"))) {
            assertEquals(List.of("id", "a", "b"), reader.getHeader());
            CsvReader.Row row = reader.next();
            assertEquals(List.of("B1", "x", ""), row.values());
            assertEquals(2, row.lineNumber());
            assertEquals(1, row.recordNumber());
            row = reader.next();
            assertEquals(List.of("B2", "y,1", "z"), row.values());
            assertEquals(6, reader.getCurrentLineNumber());
            // the line of blanks is a record, which is skipped
            assertEquals(3, reader.getCurrentRecordNumber());
            assertFalse(reader.hasNext());
            assertThrows(NoSuchElementException.class, reader::next);
        }
    }

    @Test
    void readsFirstLineAsRowWithoutHeader() throws Exception {
        try (CsvReader reader = CsvReader.of(write("B1;x\n"), CsvOptions.newInstance()
                .setHeader(false)
                .setDelimiter(";"))) {
            assertEquals(List.of(), reader.getHeader());
            CsvException e = assertThrows(CsvException.class, () -> reader.getColumnIndex("id"));
            assertTrue(e.getMessage().contains("without a header line"), e.getMessage());
            assertEquals(List.of("B1", "x"), reader.next().values());
        }
    }

    @Test
    void findsColumnsByName() throws Exception {
        try (CsvReader reader = CsvReader.of(write("no, GmlId ,a\n"), CsvOptions.newInstance())) {
            assertEquals(1, reader.getColumnIndex("gmlid"));
            assertEquals(2, reader.getColumnIndex(" A "));
            CsvException e = assertThrows(CsvException.class, () -> reader.getColumnIndex("id"));
            assertTrue(e.getMessage().contains("'id'") && e.getMessage().contains("'no,GmlId,a'"), e.getMessage());
        }
    }

    @Test
    void rejectsInvalidRows() throws Exception {
        try (CsvReader reader = CsvReader.of(write("id\nB1\n\"B2\" x\n"), CsvOptions.newInstance())) {
            assertEquals("B1", reader.next().get(0));
            CsvException e = assertThrows(CsvException.class, reader::next);
            assertTrue(e.getMessage().contains("line 3"), e.getMessage());
        }
    }

    private Path write(String content) throws IOException {
        return Files.writeString(tempDir.resolve("table.csv"), content, StandardCharsets.UTF_8);
    }
}
