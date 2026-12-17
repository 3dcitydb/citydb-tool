/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.schema.list;

import org.citydb.cli.CommandHelper;
import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.Command;
import org.citydb.cli.common.ConnectionOptions;
import org.citydb.cli.common.Inject;
import org.citydb.cli.schema.SchemaTypes;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.schema.SchemaException;
import org.citydb.database.schema.Type;
import org.citydb.util.schema.SchemaDescriber;
import org.citydb.util.schema.SchemaTextBuilder;
import org.citydb.util.schema.TypeDescription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;

import java.util.List;
import java.util.Set;

@CommandLine.Command(
        name = "list",
        description = "List the feature types and data types of the database schema.")
public class ListSchemaCommand implements Command {
    @CommandLine.Parameters(paramLabel = "<type>", arity = "0..*",
            description = "Types whose subtypes are listed, given as [prefix:]name. Without types, all types are " +
                    "listed.")
    private String[] typeNames;

    @CommandLine.Option(names = "--tree",
            description = "Show the type hierarchy as a tree.")
    private boolean tree;

    @CommandLine.ArgGroup(exclusive = false,
            heading = "Database connection options:%n")
    private ConnectionOptions connectionOptions;

    @Inject
    private CommandHelper helper;

    private final Logger logger = LoggerFactory.getLogger(ListSchemaCommand.class);

    @Override
    public Integer call() throws ExecutionException {
        DatabaseAdapter databaseAdapter = helper.connect(connectionOptions);
        SchemaDescriber describer = SchemaDescriber.of(databaseAdapter);
        List<TypeDescription> types = describer.describe();
        SchemaTextBuilder builder = SchemaTextBuilder.newInstance();

        if (typeNames == null || typeNames.length == 0) {
            if (tree) {
                builder.buildTree(types, logger::info);
            } else {
                builder.buildList(types, logger::info);
            }
        } else {
            Set<Type<?>> resolved;
            try {
                resolved = SchemaTypes.resolve(describer, typeNames);
            } catch (SchemaException e) {
                throw new ExecutionException("Failed to list the schema types.", e);
            }

            for (Type<?> type : resolved) {
                TypeDescription description = describer.describe(type);
                if (tree) {
                    builder.buildTree(description, types, logger::info);
                } else {
                    builder.buildList(description, types, logger::info);
                }
            }
        }

        return CommandLine.ExitCode.OK;
    }
}
