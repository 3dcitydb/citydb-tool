/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.csv;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;

class IdListReaderTest {
    @TempDir
    private Path tempDir;

    @Test
    void readsPlainList() throws Exception {
        assertEquals(List.of("B1", "B2", "B3"), read("B1\nB2\r\nB3", column(0)));
    }

    @Test
    void readsColumnByNumber() throws Exception {
        assertEquals(List.of("B1", "B2"), read("1,B1\n2,B2\n", column(1)));
        assertEquals(List.of("B1", "B2"), read("no,gmlid\n1,B1\n2,B2\n", column(1).setHeader(true)));
    }

    @Test
    void readsColumnByName() throws Exception {
        assertEquals(List.of("B1", "B2"), read("no, GmlId \n1,B1\n2,B2\n", column("gmlid")));
        assertEquals(List.of("B1"), read("no;gmlid;;\n1;B1;;\n", column("gmlid").setDelimiter(";")));
    }

    @Test
    void readsQuotedValues() throws Exception {
        assertEquals(List.of("B,1", "B\"2", "B3"),
                read("\"no\", \"gmlid\"\n1, \"B,1\"\n2,\"B\"\"2\"\n3,\" B3 \"\n", column("gmlid")));
    }

    @Test
    void readsTabSeparatedValues() throws Exception {
        assertEquals(List.of("B1", "B2"), read("1\tB1\n\tB2\n3\t\n", column(1).setDelimiter("\t")));
    }

    @Test
    void readsBackslashesUnchanged() throws Exception {
        assertEquals(List.of("a\\b", "c\\"), read("a\\b\n\"c\\\"\n", column(0)));
        assertEquals(List.of("B\"1"), read("\"B\\\"1\"\n", column(0).setEscape("\\")));
    }

    @Test
    void skipsByteOrderMark() throws Exception {
        assertEquals(List.of("B1", "B2"), read("\uFEFFB1\nB2\n", column(0)));
        assertEquals(List.of("B1"), read("\uFEFFgmlid,no\nB1,1\n", column("gmlid")));
        assertEquals(List.of("B1"), read("\uFEFF\"gmlid\",no\nB1,1\n", column("gmlid")));
        assertEquals(List.of("B1"), read("\uFEFFB1\n", StandardCharsets.UTF_16LE,
                column(0).setEncoding("UTF-16LE")));
        assertEquals(List.of(), read("\uFEFF", column(0)));
    }

    @Test
    void trimsValuesAndSkipsBlankOnes() throws Exception {
        assertEquals(List.of("B1", "B2"), read("  B1 \n\n   \n# comment\n\"\"\n\tB2\n  ",
                column(0).setCommentMarker("#")));
        assertEquals(List.of("B1", "B2"), read("1,B1\n2,\n3,  \n \n4,\" \"\n5,B2\n", column(1)));
    }

    @Test
    void readsLinesStartingWithHashWithoutCommentMarker() throws Exception {
        assertEquals(List.of("#B1", "B2"), read("#B1\nB2\n", column(0)));
        assertEquals(List.of("B2"), read("#B1\nB2\n", column(0).setCommentMarker("#")));
    }

    @Test
    void readsEmptyLists() throws Exception {
        assertEquals(List.of(), read("", column(0)));
        assertEquals(List.of(), read(" \n\n", column(0)));
        assertEquals(List.of(), read("gmlid\n", column("gmlid")));
    }

    @Test
    void keepsLineNumberOfCurrentId() throws Exception {
        try (IdListReader reader = column(0).setCommentMarker("#")
                .parse(write("B1\n\n# comment\nB2\n \nB3", StandardCharsets.UTF_8))) {
            assertTrue(reader.hasNext());
            assertEquals(0, reader.getCurrentLineNumber());
            assertEquals("B1", reader.nextId());
            assertTrue(reader.hasNext());
            assertTrue(reader.hasNext());
            assertEquals(1, reader.getCurrentLineNumber());
            assertEquals("B2", reader.nextId());
            assertEquals(4, reader.getCurrentLineNumber());
            assertEquals("B3", reader.nextId());
            assertEquals(6, reader.getCurrentLineNumber());
            assertFalse(reader.hasNext());
            assertThrows(NoSuchElementException.class, reader::nextId);
        }
    }

    @Test
    void readsDatabaseIds() throws Exception {
        try (IdListReader reader = column(0).parse(write("1\n 20 \n", StandardCharsets.UTF_8))) {
            assertEquals(1, reader.nextDatabaseId());
            assertEquals(20, reader.nextDatabaseId());
        }
    }

    @Test
    void rejectsInvalidDatabaseIds() throws Exception {
        try (IdListReader reader = column(0).parse(write("id\n1\n", StandardCharsets.UTF_8))) {
            assertMessage(assertThrows(CsvException.class, reader::nextDatabaseId), "'id'", "line 1", "by name");
        }

        try (IdListReader reader = column("id").parse(write("id\n1\nB2\n", StandardCharsets.UTF_8))) {
            assertEquals(1, reader.nextDatabaseId());
            CsvException e = assertThrows(CsvException.class, reader::nextDatabaseId);
            assertMessage(e, "'B2'", "line 3");
            assertFalse(e.getMessage().contains("by name"), e.getMessage());
        }
    }

    @Test
    void rejectsMissingColumns() {
        assertMessage(assertThrows(CsvException.class, () -> read("no,id\n1,B1\n", column("gmlid"))),
                "'gmlid'", "'no,id'");
        assertMessage(assertThrows(CsvException.class, () -> read("1,B1\n\n2\n", column(1))),
                "Line 3", "column 2");
        assertMessage(assertThrows(CsvException.class, () -> read("no,gmlid\n1,B1\n2\n", column("gmlid"))),
                "Line 3", "'gmlid'");
        assertMessage(assertThrows(CsvException.class, () -> read("B1\n", column(-1))),
                "positive integer but was 0");
        assertMessage(assertThrows(CsvException.class, () -> read(",gmlid\n1,B1\n", column(" "))), "must not be blank");
    }

    @Test
    void rejectsInvalidFiles() {
        assertMessage(assertThrows(CsvException.class, () -> column(0).parse(tempDir.resolve("missing.csv"))),
                "missing.csv", "does not exist");
        assertMessage(assertThrows(CsvException.class, () -> read("B1\n\"B2\" x\n", column(0))), "line 2");
        assertMessage(assertThrows(CsvException.class,
                () -> read("B1\nGeb\u00E4ude\n", StandardCharsets.ISO_8859_1, column(0))), "UTF-8");
    }

    @Test
    void rejectsInvalidSettings() {
        assertMessage(assertThrows(CsvException.class, () -> read("B1", column(0).setDelimiter("\""))),
                "Invalid CSV settings");
        assertMessage(assertThrows(CsvException.class, () -> read("B1", column(0).setEncoding("unknown"))),
                "'unknown'");
    }

    private IdListOptions column(int index) {
        return IdListOptions.newInstance().setColumnIndex(index).setHeader(false);
    }

    private IdListOptions column(String name) {
        return IdListOptions.newInstance().setColumnName(name);
    }

    private List<String> read(String content, IdListOptions options) throws CsvException, IOException {
        return read(content, StandardCharsets.UTF_8, options);
    }

    private List<String> read(String content, Charset charset, IdListOptions options) throws CsvException, IOException {
        List<String> ids = new ArrayList<>();
        try (IdListReader reader = options.parse(write(content, charset))) {
            while (reader.hasNext()) {
                ids.add(reader.nextId());
            }
        }

        return ids;
    }

    private Path write(String content, Charset charset) throws IOException {
        return Files.writeString(tempDir.resolve("ids.csv"), content, charset);
    }

    private void assertMessage(Exception e, String... parts) {
        for (String part : parts) {
            assertTrue(e.getMessage().contains(part), e.getMessage());
        }
    }
}
