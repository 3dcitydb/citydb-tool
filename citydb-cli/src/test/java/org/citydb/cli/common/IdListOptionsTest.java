/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import picocli.CommandLine;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IdListOptionsTest {

    @Test
    void readsIds() throws Exception {
        IdList idList = parse("--id", "B1, B2,,B1", "-i", "B3");
        assertEquals(List.of("B1", "B2", "B3"), List.copyOf(idList.getIds()));
        assertEquals(IdType.OBJECT_ID, idList.getType());
        assertTrue(idList.getFile().isEmpty());
    }

    @Test
    void readsFileOptions() throws Exception {
        IdList idList = parse("--id-file", "ids.csv", "--id-column", "gmlid", "--id-delimiter", ";",
                "--id-type", "database");
        assertEquals(Path.of("ids.csv"), idList.getFile().orElseThrow());
        assertEquals("gmlid", idList.getColumnName().orElseThrow());
        assertEquals(";", idList.getDelimiter().orElseThrow());
        assertEquals(IdType.DATABASE, idList.getType());
        assertTrue(idList.hasHeader());
    }

    @Test
    void takesNumberAsColumnNumber() throws Exception {
        IdList idList = parse("--id-file", "ids.csv", "--id-column", "5");
        assertEquals(5, idList.getColumnNumber().orElseThrow());
        assertTrue(idList.getColumnName().isEmpty());
        assertFalse(idList.hasHeader());
    }

    @Test
    void acceptsTabAsDelimiter() throws Exception {
        assertEquals("\t", parse("--id-file", "ids.csv", "--id-delimiter", "\\t").getDelimiter().orElseThrow());
        assertEquals("\t", parse("--id-file", "ids.csv", "--id-delimiter", "\t").getDelimiter().orElseThrow());
    }

    @Test
    void acceptsDatabaseIds() throws Exception {
        IdList idList = parse("--id", "1,20", "--id-type", "database");
        assertEquals(List.of("1", "20"), List.copyOf(idList.getIds()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "--id B1 --id-column 1",
            "--id B1 --id-delimiter ;",
            "--id-type database",
            "--id-file ids.csv --id-column 0",
            "--id-file ids.csv --id-column -1",
            "--id 1,B2 --id-type database",
            "--id-file ids.csv --id-type unknown"
    })
    void rejectsInvalidOptions(String args) {
        assertThrows(CommandLine.ParameterException.class, () -> parse(args.split(" ")));
    }

    @Test
    void rejectsEmptyValues() {
        assertThrows(CommandLine.ParameterException.class, () -> parse("--id-file", "ids.csv", "--id-column", " "));
        assertThrows(CommandLine.ParameterException.class, () -> parse("--id-file", "ids.csv", "--id-delimiter", ""));
    }

    @Test
    void offersIdTypeOnlyForDatabaseCommands() {
        CommandLine commandLine = new CommandLine(new FileCommand());
        assertNotNull(commandLine.getCommandSpec().findOption("--id-file"));
        assertNull(commandLine.getCommandSpec().findOption("--id-type"));
    }

    private IdList parse(String... args) throws Exception {
        DatabaseCommand command = new DatabaseCommand();
        CommandLine commandLine = new CommandLine(command);
        commandLine.parseArgs(args);
        command.options.preprocess(commandLine);
        return command.options.getIdList();
    }

    @CommandLine.Command
    static class DatabaseCommand {
        @CommandLine.ArgGroup(exclusive = false)
        DatabaseIdListOptions options;
    }

    @CommandLine.Command
    static class FileCommand {
        @CommandLine.ArgGroup(exclusive = false)
        IdListOptions options;
    }
}
