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
import org.citydb.util.report.options.FeatureScope;
import org.citydb.util.schema.GenericAttributeDescription;
import org.citydb.util.schema.SchemaDescriber;
import org.citydb.util.schema.SchemaJsonBuilder;
import org.citydb.util.schema.SchemaTextBuilder;
import org.citydb.util.schema.TypeDescription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;

import java.io.OutputStream;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

@CommandLine.Command(
        name = "describe",
        customSynopsis = "${COMMAND-FULL-NAME} [OPTIONS] (<type>... | --all)",
        description = "Describe feature types and data types with their properties.")
public class DescribeSchemaCommand implements Command {
    enum Scope {all, active}

    @CommandLine.ArgGroup(multiplicity = "1")
    private TypeSelection selection;

    @CommandLine.Mixin
    private OutputOptions outputOptions;

    @CommandLine.Option(names = "--descriptions",
            description = "Print the descriptions of the properties on the console.")
    private boolean descriptions;

    @CommandLine.Option(names = "--include-generic-attributes",
            description = "Include generic attributes and their data types.")
    private boolean includeGenericAttributes;

    @CommandLine.Option(names = {"-s", "--feature-scope"}, paramLabel = "<scope>", defaultValue = "all",
            description = "Feature scope: ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}). For 'active', " +
                    "only generic attributes of non-terminated features are considered.")
    private Scope scope;

    @CommandLine.ArgGroup(exclusive = false,
            heading = "Database connection options:%n")
    private ConnectionOptions connectionOptions;

    @CommandLine.Spec
    private CommandLine.Model.CommandSpec commandSpec;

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
        FeatureScope featureScope = scope == Scope.active ? FeatureScope.ACTIVE : FeatureScope.ALL;
        List<Type<?>> requested = selection.all ? List.of() : resolve(describer);
        List<TypeDescription> types;
        List<TypeDescription> jsonTypes;
        if (selection.all) {
            types = describer.describe();
            jsonTypes = types;
        } else {
            types = requested.stream().map(describer::describe).toList();
            jsonTypes = outputOptions.isOutputSpecified() ? describer.describeWithSuperTypes(requested) : types;
        }

        if (includeGenericAttributes) {
            Map<String, List<GenericAttributeDescription>> genericAttributes = getGenericAttributes(describer,
                    requested, featureScope);
            types = addGenericAttributes(types, genericAttributes);
            jsonTypes = addGenericAttributes(jsonTypes, genericAttributes);
        }

        if (outputOptions.isOutputSpecified()) {
            logger.info("Writing schema descriptions as JSON to {}.", outputOptions);
            try (OutputStream stream = outputOptions.openStream()) {
                SchemaJsonBuilder builder = SchemaJsonBuilder.newInstance();
                JsonMapping.prettyMapper().writeValue(stream, includeGenericAttributes
                        ? builder.build(describer.getDatabase(), jsonTypes, databaseAdapter, featureScope)
                        : builder.build(describer.getDatabase(), jsonTypes));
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

    private Map<String, List<GenericAttributeDescription>> getGenericAttributes(SchemaDescriber describer,
                                                                                List<Type<?>> requested,
                                                                                FeatureScope featureScope) throws ExecutionException {
        logger.info("Reading generic attributes from the database...");
        try {
            return selection.all
                    ? describer.describeGenericAttributes(featureScope)
                    : describer.describeGenericAttributes(requested, featureScope);
        } catch (SQLException e) {
            throw new ExecutionException("Failed to read the generic attributes.", e);
        }
    }

    private List<TypeDescription> addGenericAttributes(List<TypeDescription> types,
                                                       Map<String, List<GenericAttributeDescription>> genericAttributes) {
        return types.stream()
                .map(type -> genericAttributes.containsKey(type.name())
                        ? type.withGenericAttributes(genericAttributes.get(type.name()))
                        : type)
                .toList();
    }

    private List<Type<?>> resolve(SchemaDescriber describer) throws ExecutionException {
        try {
            return List.copyOf(SchemaTypes.resolve(describer, selection.typeNames));
        } catch (SchemaException e) {
            throw new ExecutionException("Failed to describe the schema.", e);
        }
    }

    @Override
    public void preprocess(CommandLine commandLine) {
        if (Command.hasMatchedOption("--feature-scope", commandSpec) && !includeGenericAttributes) {
            throw new CommandLine.ParameterException(commandLine,
                    "Error: --feature-scope can only be used together with --include-generic-attributes");
        }
    }
}
