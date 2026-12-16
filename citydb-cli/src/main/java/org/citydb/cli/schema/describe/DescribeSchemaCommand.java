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
import org.citydb.core.json.JsonMapping;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.schema.SchemaException;
import org.citydb.database.schema.Type;
import org.citydb.model.common.PrefixedName;
import org.citydb.util.schema.SchemaDescriber;
import org.citydb.util.schema.SchemaJsonBuilder;
import org.citydb.util.schema.SchemaTextBuilder;
import org.citydb.util.schema.TypeDescription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;

import java.io.OutputStream;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@CommandLine.Command(
        name = "describe",
        description = "Describe the feature types and data types of the database schema.")
public class DescribeSchemaCommand implements Command {
    @CommandLine.Parameters(paramLabel = "<type>", arity = "0..*",
            description = "Feature types and data types to describe, given as [prefix:]name. Without types, all " +
                    "types are listed.")
    private String[] typeNames;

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

    @Override
    public Integer call() throws ExecutionException {
        DatabaseAdapter databaseAdapter = helper.connect(connectionOptions);
        SchemaDescriber describer = SchemaDescriber.of(databaseAdapter);
        boolean describeAll = typeNames == null || typeNames.length == 0;
        List<TypeDescription> types = describeAll ? describer.describe() : describe(describer);

        if (outputOptions.isOutputSpecified()) {
            logger.info("Writing schema descriptions as JSON to {}.", outputOptions);
            try (OutputStream stream = outputOptions.openStream()) {
                JsonMapping.prettyMapper().writeValue(stream, SchemaJsonBuilder.newInstance()
                        .build(describer.getDatabase(), types));
            } catch (Exception e) {
                throw new ExecutionException("Failed to write schema descriptions as JSON.", e);
            }
        }

        if (!outputOptions.isWriteToStdout()) {
            SchemaTextBuilder builder = SchemaTextBuilder.newInstance().withDescriptions(descriptions);
            if (describeAll) {
                builder.buildOverview(types, logger::info);
            } else {
                builder.build(types, logger::info);
            }
        }

        return CommandLine.ExitCode.OK;
    }

    private List<TypeDescription> describe(SchemaDescriber describer) throws ExecutionException {
        Set<Type<?>> types = new LinkedHashSet<>();
        for (String typeName : typeNames) {
            try {
                types.add(describer.resolve(PrefixedName.of(typeName)));
            } catch (SchemaException e) {
                throw new ExecutionException("Failed to describe the schema.", e);
            }
        }

        return types.stream()
                .map(describer::describe)
                .toList();
    }
}
