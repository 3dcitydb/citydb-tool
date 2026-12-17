/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.common;

import picocli.CommandLine;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.stream.Collectors;

public class IdListOptions implements Option {
    @CommandLine.Option(names = {"-i", "--id"}, split = ",", paramLabel = "<id>",
            description = "IDs of the features to process.")
    protected String[] ids;

    @CommandLine.Option(names = "--id-file", paramLabel = "<file>",
            description = "CSV or text file with the IDs of the features to process.")
    protected Path file;

    @CommandLine.Option(names = "--id-column", paramLabel = "<name|number>",
            description = "Column of the ID file, by name or number (default: 1).")
    private String column;

    @CommandLine.Option(names = "--id-delimiter", paramLabel = "<string>",
            description = "Delimiter of the ID file, \\t for tab (default: ,).")
    private String delimiter;

    private Integer columnNumber;

    public IdList getIdList() {
        IdList idList = new IdList()
                .setFile(file)
                .setDelimiter(delimiter != null ? delimiter.replace("\\t", "\t") : null);

        if (ids != null) {
            idList.setIds(Arrays.stream(ids)
                    .map(String::strip)
                    .filter(id -> !id.isEmpty())
                    .collect(Collectors.toCollection(LinkedHashSet::new)));
        }

        return columnNumber != null
                ? idList.setColumnNumber(columnNumber)
                : idList.setColumnName(column);
    }

    @Override
    public void preprocess(CommandLine commandLine) throws Exception {
        if (file == null && (column != null || delimiter != null)) {
            throw new CommandLine.ParameterException(commandLine,
                    "Error: " + (column != null ? "--id-column" : "--id-delimiter") +
                            " can only be used together with --id-file.");
        }

        if (column != null) {
            try {
                columnNumber = Integer.parseInt(column.strip());
            } catch (NumberFormatException e) {
                columnNumber = null;
            }

            if (column.isBlank() || (columnNumber != null && columnNumber < 1)) {
                throw new CommandLine.ParameterException(commandLine,
                        "Error: The ID column must be a name or a positive integer but was '" + column + "'.");
            }
        }

        if (delimiter != null && delimiter.isEmpty()) {
            throw new CommandLine.ParameterException(commandLine,
                    "Error: The delimiter of the ID file must not be empty.");
        }
    }
}
