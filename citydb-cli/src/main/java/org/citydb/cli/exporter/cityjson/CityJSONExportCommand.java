/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.exporter.cityjson;

import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.Command;
import org.citydb.cli.exporter.ExportController;
import org.citydb.cli.exporter.ExportOptions;
import org.citydb.cli.exporter.QueryContext;
import org.citydb.config.ConfigException;
import org.citydb.config.common.ConfigObject;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.util.SqlHelper;
import org.citydb.io.IOAdapter;
import org.citydb.io.IOAdapterManager;
import org.citydb.io.citygml.CityJSONAdapter;
import org.citydb.io.citygml.writer.CityJSONFormatOptions;
import org.citydb.io.writer.WriteOptions;
import org.citydb.io.writer.options.OutputFormatOptions;
import org.citydb.operation.exporter.Exporter;
import org.citydb.sqlbuilder.common.SqlObject;
import org.citygml4j.cityjson.adapter.appearance.serializer.AppearanceSerializer;
import org.citygml4j.cityjson.adapter.geometry.serializer.GeometrySerializer;
import org.citygml4j.cityjson.model.CityJSONVersion;
import org.citygml4j.cityjson.model.metadata.ReferenceSystem;
import picocli.CommandLine;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

@CommandLine.Command(
        name = "cityjson",
        description = "Export data in CityJSON format.")
public class CityJSONExportCommand extends ExportController {
    // more digits can exceed the value range of the integer coordinates
    private static final int MAX_VERTEX_PRECISION = 11;

    @CommandLine.Option(names = {"-v", "--cityjson-version"}, required = true, defaultValue = "2.0",
            description = "CityJSON version: ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    private CityJSONVersion version;

    @CommandLine.Option(names = "--no-json-lines", negatable = true, defaultValue = "true",
            description = "Write output as CityJSON Text Sequence in JSON lines format (default: ${DEFAULT-VALUE}). " +
                    "This option requires CityJSON 1.1 or later.")
    private boolean jsonLines;

    @CommandLine.Option(names = "--pretty-print",
            description = "Format and indent output file.")
    private Boolean prettyPrint;

    @CommandLine.Option(names = "--html-safe",
            description = "Write JSON that is safe to embed into HTML.")
    private Boolean htmlSafe;

    @CommandLine.Option(names = "--vertex-precision", paramLabel = "<digits>",
            description = "Number of decimal places to keep for geometry vertices " +
                    "(default: ${DEFAULT-VALUE}, or 9 for degrees).")
    private int vertexPrecision = GeometrySerializer.DEFAULT_VERTEX_PRECISION;

    @CommandLine.Option(names = "--template-precision", paramLabel = "<digits>",
            description = "Number of decimal places to keep for template vertices " +
                    "(default: ${DEFAULT-VALUE}, or 9 for degrees).")
    private int templatePrecision = GeometrySerializer.DEFAULT_TEMPLATE_PRECISION;

    @CommandLine.Option(names = "--texture-vertex-precision", paramLabel = "<digits>",
            description = "Number of decimal places to keep for texture vertices (default: ${DEFAULT-VALUE}).")
    private int textureVertexPrecision = AppearanceSerializer.DEFAULT_TEXTURE_VERTEX_PRECISION;

    @CommandLine.Option(names = "--no-transform-coordinates", negatable = true, defaultValue = "true",
            description = "Transform coordinates to integer values when exporting in " +
                    "CityJSON 1.0 (default: ${DEFAULT-VALUE}).")
    private boolean transformCoordinates;

    @CommandLine.Option(names = "--replace-templates",
            description = "Replace template geometries with real coordinates.")
    private Boolean replaceTemplateGeometries;

    @CommandLine.Option(names = "--no-material-defaults", negatable = true, defaultValue = "true",
            description = "Use CityGML default values for material properties (default: ${DEFAULT-VALUE}).")
    private boolean useMaterialDefaults;

    @CommandLine.ArgGroup(exclusive = false, order = ARG_GROUP_ORDER,
            heading = "Upgrade options for CityGML 2.0 and 1.0:%n")
    private UpgradeOptions upgradeOptions;

    @CommandLine.Spec
    private CommandLine.Model.CommandSpec commandSpec;

    private boolean useGlobalTemplates;
    private volatile boolean shouldRun = true;
    private Throwable exception;

    @Override
    protected IOAdapter getIOAdapter(IOAdapterManager ioManager) {
        return ioManager.getAdapter(CityJSONAdapter.class);
    }

    @Override
    protected OutputFormatOptions getFormatOptions(ConfigObject<OutputFormatOptions> formatOptions) throws ExecutionException {
        CityJSONFormatOptions options;
        try {
            options = formatOptions.getOrElse(CityJSONFormatOptions.class, CityJSONFormatOptions::new);
        } catch (ConfigException e) {
            throw new ExecutionException("Failed to get CityJSON format options from config.", e);
        }

        if (Command.hasMatchedOption("--cityjson-version", commandSpec)) {
            options.setVersion(version);
        }

        if (Command.hasMatchedOption("--no-json-lines", commandSpec)) {
            options.setJsonLines(jsonLines);
        }

        if (Command.hasMatchedOption("--vertex-precision", commandSpec)) {
            options.setVertexPrecision(vertexPrecision);
        }

        if (Command.hasMatchedOption("--template-precision", commandSpec)) {
            options.setTemplatePrecision(templatePrecision);
        }

        if (Command.hasMatchedOption("--texture-vertex-precision", commandSpec)) {
            options.setTextureVertexPrecision(textureVertexPrecision);
        }

        if (Command.hasMatchedOption("--no-transform-coordinates", commandSpec)) {
            options.setTransformCoordinates(transformCoordinates);
        }

        if (Command.hasMatchedOption("--no-material-defaults", commandSpec)) {
            options.setUseMaterialDefaults(useMaterialDefaults);
        }

        if (prettyPrint != null) {
            options.setPrettyPrint(prettyPrint);
        }

        if (htmlSafe != null) {
            options.setHtmlSafe(htmlSafe);
        }

        if (replaceTemplateGeometries != null) {
            options.setReplaceTemplateGeometries(replaceTemplateGeometries);
        }

        if (upgradeOptions != null && upgradeOptions.getUseLod4AsLod3() != null) {
            options.setUseLod4AsLod3(upgradeOptions.getUseLod4AsLod3());
        }

        return options;
    }

    @Override
    protected void beforeExport(ExportOptions exportOptions, WriteOptions writeOptions, DatabaseAdapter adapter) throws ExecutionException {
        String srsName = writeOptions.getSrsName().orElse(null);
        if (ReferenceSystem.parse(srsName) == null) {
            String identifier = adapter.getGeometryAdapter().getSrsHelper()
                    .getDefaultIdentifier(getTargetSrs(exportOptions, adapter).getSRID());
            logger.info("The SRS name '{}' cannot be used in CityJSON. Using '{}' instead.", srsName, identifier);
            writeOptions.setSrsName(identifier);
        }

        try {
            CityJSONFormatOptions formatOptions = getCityJSONFormatOptions(writeOptions);
            useGlobalTemplates = (formatOptions.isJsonLines() || formatOptions.isReplaceTemplateGeometries())
                    && adapter.getGeometryAdapter().hasImplicitGeometries();
        } catch (SQLException e) {
            throw new ExecutionException("Failed to check for global template geometries.", e);
        }
    }

    @Override
    protected void beforeTileExport(QueryContext context, ExportOptions exportOptions, WriteOptions writeOptions, DatabaseAdapter adapter) throws ExecutionException {
        if (!useGlobalTemplates) {
            return;
        }

        try {
            logger.debug("Retrieving global template geometries...");
            CityJSONFormatOptions formatOptions = getCityJSONFormatOptions(writeOptions);
            SqlHelper helper = adapter.getSchemaAdapter().getSqlHelper();
            SqlObject query = adapter.getSchemaAdapter()
                    .getRecursiveImplicitGeometryQuery(context.getQueryExecutor().getSelect());

            try (Exporter exporter = Exporter.newInstance();
                 PreparedStatement stmt = helper.prepareStatement(query, context.getConnection());
                 ResultSet rs = stmt.executeQuery()) {
                exporter.startSession(adapter, exportOptions);
                while (shouldRun && rs.next()) {
                    long id = rs.getLong("id");
                    String lod = rs.getString("lod");

                    exporter.exportImplicitGeometry(id).whenComplete((implicitGeometry, e) -> {
                        if (implicitGeometry != null) {
                            formatOptions.addGlobalTemplate(implicitGeometry, lod);
                        } else {
                            shouldRun = false;
                            exception = e;
                        }
                    });
                }
            }

            if (exception != null) {
                throw exception;
            }
        } catch (Throwable e) {
            throw new ExecutionException("Failed to process global template geometries.", e);
        }
    }

    private CityJSONFormatOptions getCityJSONFormatOptions(WriteOptions writeOptions) throws ExecutionException {
        try {
            return writeOptions.getFormatOptions()
                    .getOrElse(CityJSONFormatOptions.class, CityJSONFormatOptions::new);
        } catch (ConfigException e) {
            throw new ExecutionException("Failed to get CityJSON format options from config.", e);
        }
    }

    @Override
    public void preprocess(CommandLine commandLine) {
        if (version == CityJSONVersion.v1_0) {
            jsonLines = false;
        }

        if (jsonLines && prettyPrint != null) {
            throw new CommandLine.ParameterException(commandLine,
                    "Error: --json-lines and --pretty-print are mutually exclusive (specify only one)");
        }

        if (!transformCoordinates && version != CityJSONVersion.v1_0) {
            throw new CommandLine.ParameterException(commandLine,
                    "Error: --no-transform-coordinates can only be used with CityJSON 1.0");
        }

        checkPrecision("--vertex-precision", vertexPrecision, MAX_VERTEX_PRECISION, commandLine);
        checkPrecision("--template-precision", templatePrecision, MAX_VERTEX_PRECISION, commandLine);
        checkPrecision("--texture-vertex-precision", textureVertexPrecision, Integer.MAX_VALUE, commandLine);
    }

    private void checkPrecision(String option, int precision, int maximum, CommandLine commandLine) {
        if (precision < 0) {
            throw new CommandLine.ParameterException(commandLine,
                    "Error: The value of " + option + " must be a non-negative integer but was '" + precision + "'");
        } else if (precision > maximum) {
            throw new CommandLine.ParameterException(commandLine,
                    "Error: The value of " + option + " must not exceed " + maximum + " but was '" + precision + "'");
        }
    }
}
