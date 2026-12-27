/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.common;

import org.citydb.cli.deleter.DeleteOptions;
import org.citydb.cli.exporter.ExportOptions;
import org.citydb.cli.importer.ImportOptions;
import org.citydb.core.json.JsonMapping;
import org.citydb.util.csv.IdListOptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IdListTest {
    private static final String JSON = """
            {
              "ids": ["B1", "B2"],
              "file": "data/ids.csv",
              "column": "gmlid",
              "type": "database",
              "delimiter": ";",
              "header": true,
              "quote": "'",
              "escape": "/",
              "commentMarker": "%",
              "encoding": "UTF-16"
            }""";

    private final JsonMapper mapper = JsonMapping.mapper();

    @Test
    void readsAndWritesJson() {
        IdList idList = mapper.readValue(JSON, IdList.class);
        assertEquals(List.of("B1", "B2"), List.copyOf(idList.getIds()));
        assertEquals(Path.of("data/ids.csv"), idList.getFile().orElseThrow());
        assertEquals(IdType.DATABASE, idList.getType());
        assertEquals(mapper.readTree(JSON), mapper.readTree(mapper.writeValueAsString(idList)));

        IdListOptions options = idList.toIdListOptions();
        assertEquals("gmlid", options.getColumnName().orElseThrow());
        assertEquals(";", options.getDelimiter());
        assertEquals("'", options.getQuote());
        assertEquals("/", options.getEscape().orElseThrow());
        assertEquals("%", options.getCommentMarker().orElseThrow());
        assertEquals("UTF-16", options.getEncoding());
        assertTrue(options.hasHeader());
    }

    @Test
    void usesFirstColumnWithoutHeaderByDefault() {
        IdList idList = mapper.readValue("{\"file\": \"ids.txt\"}", IdList.class);
        assertEquals(IdType.OBJECT_ID, idList.getType());

        IdListOptions options = idList.toIdListOptions();
        assertEquals(0, options.getColumnIndex().orElseThrow());
        assertEquals(",", options.getDelimiter());
        assertTrue(options.getEscape().isEmpty());
        assertFalse(options.hasHeader());
    }

    @Test
    void distinguishesColumnNumbersFromNames() {
        IdList idList = mapper.readValue("{\"column\": 5}", IdList.class);
        assertEquals("{\"column\":5}", mapper.writeValueAsString(idList));
        assertEquals(4, idList.toIdListOptions().getColumnIndex().orElseThrow());
        assertFalse(idList.toIdListOptions().hasHeader());

        idList = mapper.readValue("{\"column\": 5, \"header\": true}", IdList.class);
        assertEquals(4, idList.toIdListOptions().getColumnIndex().orElseThrow());
        assertTrue(idList.toIdListOptions().hasHeader());

        idList = mapper.readValue("{\"column\": \"5\"}", IdList.class);
        assertEquals("5", idList.toIdListOptions().getColumnName().orElseThrow());
        assertTrue(idList.toIdListOptions().hasHeader());
    }

    @Test
    void readsIntegersAsIds() {
        IdList idList = mapper.readValue("{\"ids\": [1, 20], \"type\": \"database\"}", IdList.class);
        assertEquals(List.of("1", "20"), List.copyOf(idList.getIds()));
    }

    @Test
    void distinguishesEmptyListsFromMissingSources() {
        assertFalse(mapper.readValue("{\"column\": 1}", IdList.class).hasSource());
        assertTrue(mapper.readValue("{\"file\": \"ids.txt\"}", IdList.class).hasSource());

        IdList idList = mapper.readValue("{\"ids\": []}", IdList.class);
        assertTrue(idList.hasSource());
        assertFalse(idList.hasIds());
    }

    @Test
    void rejectsUnknownTypes() {
        assertThrows(DatabindException.class, () -> mapper.readValue("{\"type\": \"unknown\"}", IdList.class));
    }

    @Test
    void leavesInvalidColumnsToTheReader() {
        IdList idList = mapper.readValue("{\"column\": 0}", IdList.class);
        assertEquals(-1, idList.toIdListOptions().getColumnIndex().orElseThrow());

        idList = mapper.readValue("{\"column\": 1.5}", IdList.class);
        assertEquals("1.5", idList.toIdListOptions().getColumnName().orElseThrow());
    }

    @Test
    void isPartOfCommandOptions() {
        String json = "{\"idList\": {\"file\": \"ids.txt\"}}";
        Path file = Path.of("ids.txt");
        assertEquals(file, mapper.readValue(json, ExportOptions.class).getIdList()
                .flatMap(IdList::getFile).orElseThrow());
        assertEquals(file, mapper.readValue(json, DeleteOptions.class).getIdList()
                .flatMap(IdList::getFile).orElseThrow());
        assertEquals(file, mapper.readValue(json, ImportOptions.class).getIdList()
                .flatMap(IdList::getFile).orElseThrow());
    }
}
