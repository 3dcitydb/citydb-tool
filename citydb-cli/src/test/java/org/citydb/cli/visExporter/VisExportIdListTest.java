/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.cli.visExporter;

import org.citydb.cli.common.IdList;
import org.citydb.cli.common.IdType;
import org.citydb.cli.visExporter.i3s.I3SExportCommand;
import org.citydb.cli.visExporter.tiles3d.Tiles3DExportCommand;
import org.citydb.core.json.JsonMapping;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The vis-export commands accept the same ID list options as the regular
 * export command, both on the command line and in the JSON config.
 */
class VisExportIdListTest {

    @Test
    void tiles3dCommandParsesIdListOptions() {
        Tiles3DExportCommand command = new Tiles3DExportCommand();
        new CommandLine(command).parseArgs("-o", "out", "--id", "B1, B2", "-i", "B3");

        IdList idList = command.idListOptions.getIdList();
        assertEquals(List.of("B1", "B2", "B3"), List.copyOf(idList.getIds()));
        assertEquals(IdType.OBJECT_ID, idList.getType());
    }

    @Test
    void i3sCommandParsesIdFileOptions() {
        I3SExportCommand command = new I3SExportCommand();
        new CommandLine(command).parseArgs("-o", "out", "--id-file", "ids.csv", "--id-column", "gmlid",
                "--id-delimiter", ";", "--id-type", "database");

        IdList idList = command.idListOptions.getIdList();
        assertEquals(Path.of("ids.csv"), idList.getFile().orElseThrow());
        assertEquals("gmlid", idList.getColumnName().orElseThrow());
        assertEquals(";", idList.getDelimiter().orElseThrow());
        assertEquals(IdType.DATABASE, idList.getType());
    }

    @Test
    void idListOptionsAreOptional() {
        Tiles3DExportCommand command = new Tiles3DExportCommand();
        new CommandLine(command).parseArgs("-o", "out");
        assertNull(command.idListOptions);
    }

    @Test
    void configReadsIdList() {
        VisExportOptions options = JsonMapping.mapper().readValue("""
                {"idList": {"ids": ["B1", "B2"], "file": "ids.csv", "column": 2, "type": "database"}}
                """, VisExportOptions.class);

        IdList idList = options.getIdList().orElseThrow();
        assertEquals(List.of("B1", "B2"), List.copyOf(idList.getIds()));
        assertEquals(Path.of("ids.csv"), idList.getFile().orElseThrow());
        assertEquals(2, idList.getColumnNumber().orElseThrow());
        assertEquals(IdType.DATABASE, idList.getType());
    }

    @Test
    void configWithoutIdListLeavesItEmpty() {
        assertTrue(JsonMapping.mapper().readValue("{}", VisExportOptions.class).getIdList().isEmpty());
    }
}
