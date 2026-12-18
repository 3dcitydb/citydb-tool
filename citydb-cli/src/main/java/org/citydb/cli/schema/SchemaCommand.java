/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.schema;

import org.citydb.cli.common.Command;
import org.citydb.cli.schema.describe.DescribeSchemaCommand;
import org.citydb.cli.schema.list.ListSchemaCommand;
import picocli.CommandLine;

@CommandLine.Command(
        name = "schema",
        scope = CommandLine.ScopeType.INHERIT,
        description = "Perform schema operations.",
        subcommands = {
                CommandLine.HelpCommand.class,
                ListSchemaCommand.class,
                DescribeSchemaCommand.class
        })
public class SchemaCommand implements Command {

    @Override
    public Integer call() {
        return CommandLine.ExitCode.OK;
    }

    @Override
    public void preprocess(CommandLine commandLine) {
        if (!commandLine.getParseResult().hasSubcommand()) {
            throw new CommandLine.ParameterException(commandLine,
                    "Missing required subcommand for the schema operation.");
        }
    }
}
