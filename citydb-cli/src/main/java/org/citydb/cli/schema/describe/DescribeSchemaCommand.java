/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.schema.describe;

import org.citydb.cli.CommandHelper;
import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.Command;
import org.citydb.cli.common.ConnectionOptions;
import org.citydb.cli.common.Inject;
import org.citydb.cli.schema.SchemaTypes;
import org.citydb.core.json.JsonMapping;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.schema.SchemaException;
import org.citydb.database.schema.Type;
import org.citydb.util.schema.SchemaDescriber;
import org.citydb.util.schema.SchemaJsonBuilder;
import org.citydb.util.schema.SchemaTextBuilder;
import org.citydb.util.schema.TypeDescription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;

import java.io.OutputStream;
import java.util.List;

@CommandLine.Command(
        name = "describe",
        description = "Describe the feature types and data types of the database schema.")
public class DescribeSchemaCommand implements Command {
    @CommandLine.ArgGroup(multiplicity = "1")
    private TypeSelection selection;

    @CommandLine.Mixin
    private OutputOptions outputOptions;

    @CommandLine.Option(names = "--descriptions",
            description = "Print the descriptions of the properties on the console.")
    private boolean descriptions;

    @CommandLine.ArgGroup(exclusive = false,
            heading = "Database connection options:%n")
    private ConnectionOptions connectionOptions;

    @Inject
    private CommandHelper helper;

    private final Logger logger = LoggerFactory.getLogger(DescribeSchemaCommand.class);

    static class TypeSelection {
        @CommandLine.Parameters(paramLabel = "<type>", arity = "1..*",
                description = "Feature types and data types to describe, given as [prefix:]name.")
        private String[] typeNames;

        @CommandLine.Option(names = "--all", required = true,
                description = "Describe all types.")
        private boolean all;
    }

    @Override
    public Integer call() throws ExecutionException {
        DatabaseAdapter databaseAdapter = helper.connect(connectionOptions);
        SchemaDescriber describer = SchemaDescriber.of(databaseAdapter);
        List<TypeDescription> types;
        List<TypeDescription> jsonTypes;
        if (selection.all) {
            types = describer.describe();
            jsonTypes = types;
        } else {
            List<Type<?>> requested = resolve(describer);
            types = requested.stream().map(describer::describe).toList();
            jsonTypes = outputOptions.isOutputSpecified() ? describer.describeWithSuperTypes(requested) : types;
        }

        if (outputOptions.isOutputSpecified()) {
            logger.info("Writing schema descriptions as JSON to {}.", outputOptions);
            try (OutputStream stream = outputOptions.openStream()) {
                JsonMapping.prettyMapper().writeValue(stream, SchemaJsonBuilder.newInstance()
                        .build(describer.getDatabase(), jsonTypes));
            } catch (Exception e) {
                throw new ExecutionException("Failed to write schema descriptions as JSON.", e);
            }
        }

        if (!outputOptions.isWriteToStdout()) {
            SchemaTextBuilder.newInstance()
                    .withDescriptions(descriptions)
                    .build(types, logger::info);
        }

        return CommandLine.ExitCode.OK;
    }

    private List<Type<?>> resolve(SchemaDescriber describer) throws ExecutionException {
        try {
            return List.copyOf(SchemaTypes.resolve(describer, selection.typeNames));
        } catch (SchemaException e) {
            throw new ExecutionException("Failed to describe the schema.", e);
        }
    }
}
