/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.exporter.cityjson;

import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CityJSONExportCommandTest {
    @Test
    void rejectsInvalidPrecision() {
        for (String option : List.of("--vertex-precision", "--template-precision", "--texture-vertex-precision")) {
            assertDoesNotThrow(() -> preprocess(option + "=0"));
            assertDoesNotThrow(() -> preprocess(option + "=11"));
            assertRejected(option, "-1");
        }

        assertRejected("--vertex-precision", "12");
        assertRejected("--template-precision", "12");
        assertDoesNotThrow(() -> preprocess("--texture-vertex-precision=12"));
    }

    private void assertRejected(String option, String value) {
        String message = assertThrows(CommandLine.ParameterException.class,
                () -> preprocess(option + "=" + value)).getMessage();
        assertTrue(message.contains(option) && message.contains("'" + value + "'"), message);
    }

    private void preprocess(String option) {
        CityJSONExportCommand command = new CityJSONExportCommand();
        CommandLine commandLine = new CommandLine(command);
        commandLine.parseArgs("-o", "output.json", option);
        command.preprocess(commandLine);
    }
}
