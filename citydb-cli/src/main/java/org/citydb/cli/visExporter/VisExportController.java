/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.cli.visExporter;

import org.citydb.cli.CommandHelper;
import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.*;
import org.citydb.cli.util.FeatureStatistics;
import org.citydb.cli.visExporter.options.QueryOptions;
import org.citydb.cli.visExporter.options.SceneOptions;
import org.citydb.config.ConfigException;
import org.citydb.config.common.ConfigObject;
import org.citydb.config.common.SrsReference;
import org.citydb.core.file.OutputFile;
import org.citydb.core.file.output.RegularOutputFile;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.schema.SchemaMapping;
import org.citydb.io.IOAdapter;
import org.citydb.io.IOAdapterManager;
import org.citydb.io.OutputFileBuilder;
import org.citydb.io.writer.FeatureWriter;
import org.citydb.io.writer.WriteOptions;
import org.citydb.io.writer.options.OutputFormatOptions;
import org.citydb.model.feature.Feature;
import org.citydb.operation.exporter.Exporter;
import org.citydb.operation.exporter.options.AppearanceOptions;
import org.citydb.operation.exporter.options.ImplicitGeometryScope;
import org.citydb.query.Query;
import org.citydb.query.builder.sql.SqlBuildOptions;
import org.citydb.query.executor.QueryExecutor;
import org.citydb.query.executor.QueryResult;
import org.citydb.query.filter.encoding.FilterParseException;
import org.citydb.vis.VisExportException;
import org.citydb.vis.options.ClampMode;
import org.citydb.vis.options.VisFormatOptions;
import org.citydb.vis.geometry.ImplicitReferencePointReprojector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import picocli.CommandLine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

public abstract class VisExportController<T extends VisFormatOptions> implements Command {
    @CommandLine.Option(names = {"-o", "--output"}, required = true, paramLabel = "<file>",
            description = "Name of the output file.")
    protected Path outputFile;

    @CommandLine.Option(names = "--fail-fast",
            description = "Fail fast on errors.")
    protected Boolean failFast;

    @CommandLine.Option(names = "--temp-dir", paramLabel = "<dir>",
            description = "Store temporary files in this directory.")
    protected Path tempDirectory;

    @CommandLine.ArgGroup(exclusive = false)
    protected ThreadsOptions threadsOptions;

    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE,
            heading = "Query and filter options:%n")
    protected QueryOptions queryOptions;

    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE,
            heading = "ID list options:%n")
    protected DatabaseIdListOptions idListOptions;

    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE,
            heading = "Time-based feature history options:%n")
    protected ValidityOptions validityOptions;

    // No heading here: the scene options render as separately headed
    // sections (tiling, terrain, texture, styling, attributes) declared
    // on the nested groups inside SceneOptions.
    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE)
    protected SceneOptions sceneOptions;

    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE,
            heading = "Database connection options:%n")
    protected ConnectionOptions connectionOptions;

    @CommandLine.Spec
    protected CommandLine.Model.CommandSpec commandSpec;

    @Inject
    private CommandHelper helper;

    protected static final int ARG_GROUP_ORDER = 1;
    protected final Logger logger = LoggerFactory.getLogger(VisExportController.class);

    private final Object lock = new Object();
    private volatile boolean shouldRun = true;

    private static final int FEATURES_PER_TEXTURE_BUCKET = 1000;

    protected abstract IOAdapter getIOAdapter(IOAdapterManager ioManager) throws ExecutionException;

    /**
     * Return the config-loaded format options for this writer. Implementations
     * should resolve their concrete {@link VisFormatOptions} subtype via
     * {@link ConfigObject#getOrElse(Class, java.util.function.Supplier)} and
     * wrap any {@link ConfigException} as an {@link ExecutionException}.
     * <p>
     * Called once by the {@link #getFormatOptions} template method; do not
     * apply shared {@link SceneOptions} here — the template runs that step next.
     */
    protected abstract T newFormatOptions(ConfigObject<OutputFormatOptions> formatOptions)
            throws ExecutionException;

    /**
     * Hook for subclasses to apply format-specific CLI options that go beyond
     * the shared {@link SceneOptions}. Invoked by {@link #getFormatOptions}
     * after the shared scene options have been applied, so values set here
     * take precedence over both the config and the scene options. This is
     * also the place to validate the merged result of such options: unlike
     * {@link #preprocess}, it sees config-supplied values.
     */
    protected void applyAdditionalFormatOptions(T options) throws ExecutionException {
    }

    /**
     * File extension (with or without the leading dot) appended to an output
     * path given without one, or {@code null} to leave such a path untouched. Defaults
     * to the first extension registered for the writer's {@link IOAdapter};
     * subclasses override it when the merged format options select a
     * different container.
     */
    protected String getDefaultFileExtension(IOAdapterManager ioManager, IOAdapter ioAdapter,
                                             OutputFormatOptions formatOptions) {
        return ioManager.getFileExtensions(ioAdapter).stream()
                .findFirst()
                .orElse(null);
    }

    /**
     * Where the export ends up, for the log. The writers produce a folder
     * named after the output file without its extension, so that is the
     * default; subclasses override it when the merged format options make the
     * writer produce the output file itself.
     */
    protected Path getOutputLocation(Path outputFile, OutputFormatOptions formatOptions) {
        String name = outputFile.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? outputFile.resolveSibling(name.substring(0, dot)) : outputFile;
    }

    /**
     * Template method assembling the final format options in a fixed order:
     * <ol>
     *   <li>{@link #newFormatOptions} loads the format-specific options from config</li>
     *   <li>Shared {@link SceneOptions} CLI values override matching config entries</li>
     *   <li>{@link #applyAdditionalFormatOptions} applies any format-specific CLI overrides</li>
     * </ol>
     * Declared {@code final} to preserve this ordering. Subclasses customize
     * behavior by implementing {@link #newFormatOptions} and optionally
     * overriding {@link #applyAdditionalFormatOptions}.
     */
    protected final OutputFormatOptions getFormatOptions(ConfigObject<OutputFormatOptions> formatOptions,
                                                         SchemaMapping schemaMapping)
            throws ExecutionException {
        T options = newFormatOptions(formatOptions);
        applySceneOptions(options, schemaMapping);
        applyAdditionalFormatOptions(options);
        return options;
    }

    /**
     * Apply the shared scene CLI options to the given format options, then
     * build the derived runtime objects (styling registry, attribute
     * projection) from the resulting string inputs.
     * <p>
     * Only values explicitly matched on the command line override the config:
     * the raw {@code --default-color} / {@code --feature-type-style} /
     * {@code --attributes} strings are copied onto the format options, leaving
     * any config-file values in place when the corresponding flag is absent.
     * {@link VisFormatOptions#buildStyleRegistry} and
     * {@link VisFormatOptions#buildAttributeProjection} then turn those strings
     * (whatever their source) into the runtime {@code ObjectStyleRegistry} and
     * {@code AttributeProjection}, so config-only styling and attribute
     * projections are honoured even when no scene CLI options are supplied.
     */
    private void applySceneOptions(VisFormatOptions options, SchemaMapping schemaMapping)
            throws ExecutionException {
        if (sceneOptions != null) {
            if (Command.hasMatchedOption("--grid-edge-length", commandSpec)) {
                options.setGridEdgeLength(sceneOptions.getGridEdgeLength());
            }

            if (Command.hasMatchedOption("--screen-pixel-threshold", commandSpec)) {
                options.setScreenPixelThreshold(sceneOptions.getScreenPixelThreshold());
            }

            if (Command.hasMatchedOption("--clamp-to-ground", commandSpec)) {
                options.setClampMode(sceneOptions.getClampMode());
            }

            if (Command.hasMatchedOption("--texture-scale", commandSpec)) {
                options.setTextureScale(sceneOptions.getTextureScale());
            }

            if (Command.hasMatchedOption("--max-atlas-size", commandSpec)) {
                options.setMaxAtlasSize(sceneOptions.getMaxAtlasSize());
            }

            if (Command.hasMatchedOption("--atlas-overflow-mode", commandSpec)) {
                options.setAtlasOverflowMode(sceneOptions.getAtlasOverflowMode());
            }

            if (Command.hasMatchedOption("--atlas-fallback", commandSpec)) {
                options.setAtlasFallbackStrategy(sceneOptions.getAtlasFallbackStrategy());
            }

            if (Command.hasMatchedOption("--enable-shading", commandSpec)) {
                options.setEnableShading(sceneOptions.isEnableShading());
            }

            // Raw string inputs for the derived styling/attribute objects:
            // a matched flag overrides the config, otherwise the config value
            // stands. The strings are validated/parsed by the build* calls below.
            if (Command.hasMatchedOption("--default-color", commandSpec)) {
                options.setDefaultColor(sceneOptions.getDefaultColor());
            }

            if (Command.hasMatchedOption("--feature-type-style", commandSpec)) {
                options.setFeatureTypeStyles(sceneOptions.getFeatureTypeStyles());
            }

            if (Command.hasMatchedOption("--attributes", commandSpec)) {
                options.setAttributes(sceneOptions.getAttributes());
            }
        }

        // Resolve the ion token with the same precedence as the database
        // password: CLI flag > config file > CESIUM_ION_TOKEN env var. This runs
        // outside the sceneOptions guard above because the clamp mode (and the
        // config token) can come from the config file alone, with no scene CLI
        // flags present — in which case sceneOptions is null. The config token,
        // if any, is already deserialized into options; the CLI flag overrides
        // it, and the env var fills in when neither CLI nor config supplied one.
        if (options.getClampMode() == ClampMode.CESIUM_WORLD_TERRAIN) {
            if (sceneOptions != null && Command.hasMatchedOption("--cesium-ion-token", commandSpec)) {
                options.setCesiumIonToken(sceneOptions.getCesiumIonToken());
            } else if (options.getCesiumIonToken() == null || options.getCesiumIonToken().isBlank()) {
                options.setCesiumIonToken(System.getenv("CESIUM_ION_TOKEN"));
            }
            if (options.getCesiumIonToken() == null || options.getCesiumIonToken().isBlank()) {
                throw new ExecutionException("Error: --clamp-to-ground=cesium-world-terrain " +
                        "requires a Cesium ion token via --cesium-ion-token, the config file, " +
                        "or the CESIUM_ION_TOKEN environment variable.");
            }
        }

        // Build the derived runtime objects from the final string inputs
        // (whatever their source). Style errors name the offending concept
        // ("default color", "feature type style") and are surfaced as-is.
        // Attribute-projection errors already carry the parser's
        // "--attributes[i]:" location, which doubles as the CLI flag
        // attribution; only config-file input gets an extra source note.
        try {
            options.buildStyleRegistry(schemaMapping);
        } catch (VisExportException e) {
            throw new ExecutionException("Error: " + e.getMessage(), e);
        }

        try {
            options.buildAttributeProjection(schemaMapping);
        } catch (VisExportException e) {
            String prefix = Command.hasMatchedOption("--attributes", commandSpec) ?
                    "" :
                    "Invalid attribute projection in config: ";
            throw new ExecutionException("Error: " + prefix + e.getMessage(), e);
        }
    }

    private void configureTextureBuckets(VisExportOptions exportOptions, QueryExecutor executor) throws ExecutionException {
        if (!exportOptions.getAppearanceOptions()
                .map(AppearanceOptions::isExportAppearances)
                .orElse(true)) {
            return;
        }

        long featureCount;
        try {
            featureCount = executor.countHits();
        } catch (SQLException e) {
            throw new ExecutionException("Failed to count features for texture-bucket sizing.", e);
        }

        int buckets = (int) ((featureCount + FEATURES_PER_TEXTURE_BUCKET - 1)
                / FEATURES_PER_TEXTURE_BUCKET);
        logger.debug("Sized texture buckets to {} for {} features.", buckets, featureCount);

        getAppearanceOptions(exportOptions).setNumberOfTextureBuckets(buckets);
    }

    @Override
    public Integer call() throws ExecutionException {
        return doExport() ?
                CommandLine.ExitCode.OK :
                CommandLine.ExitCode.SOFTWARE;
    }

    /**
     * Orchestrates the visualization export pipeline:
     * <ol>
     *   <li>Resolve the format adapter, output file, and write/export options</li>
     *   <li>Connect to the database and allocate the per-run temp directory</li>
     *   <li>Stream features through the {@link Exporter} into the {@link FeatureWriter}</li>
     *   <li>Log per-feature statistics and abort on the first fatal error</li>
     * </ol>
     * Feature writes run asynchronously; {@link #abort} ensures the loop stops on error.
     *
     * @return {@code true} on successful completion, {@code false} if aborted
     */
    protected boolean doExport() throws ExecutionException {
        IOAdapterManager ioManager = helper.getIOAdapterManager();
        IOAdapter ioAdapter = getIOAdapter(ioManager);
        OutputFileBuilder builder = OutputFileBuilder.newInstance()
                .tempDirectory(helper.resolveAgainstWorkingDir(tempDirectory));

        DatabaseAdapter databaseAdapter = helper.connect(connectionOptions);
        VisExportOptions exportOptions = getExportOptions();
        WriteOptions writeOptions = getWriteOptions(databaseAdapter);
        SchemaMapping schemaMapping = databaseAdapter.getSchemaAdapter().getSchemaMapping();
        OutputFormatOptions formatOptions = getFormatOptions(writeOptions.getFormatOptions(), schemaMapping);
        writeOptions.getFormatOptions().set(formatOptions);
        // Resolved after the format options: the extension appended to an
        // output path without one can depend on them (I3S folder vs. SLPK).
        builder.defaultFileExtension(getDefaultFileExtension(ioManager, ioAdapter, formatOptions));

        helper.logIndexStatus(Level.INFO, databaseAdapter);

        Query query = getQuery(exportOptions);

        FeatureStatistics statistics = new FeatureStatistics(databaseAdapter);
        AtomicLong counter = new AtomicLong();

        try (VisExportQueryHelper queryHelper = VisExportQueryHelper.of(query,
                exportOptions.getIdList().orElse(null), databaseAdapter)) {
            QueryExecutor executor = queryHelper.getQueryExecutor(
                    SqlBuildOptions.defaults().omitDistinct(true),
                    helper.resolveAgainstWorkingDir(tempDirectory));

            // Everything that can still fail without the writer is done before
            // the temp directory below is created, so a failure here leaves
            // nothing behind.
            configureTextureBuckets(exportOptions, executor);

            // Pre-create a unique temp directory shared by the DB exporter and the
            // VisWriter stores. The DB exporter's OutputFile is rooted here (see
            // setOutputFile below), so external files it emits — textures under the
            // default "appearance" folder, library objects under "library-objects" —
            // land inside this temp tree. Having both write into one directory keeps
            // all intermediate files together so --temp-dir redirects everything, and
            // lets close-time deletion clean the whole tree in one shot without racing
            // concurrent exports (each run gets its own .citydb-vis-tmp-* subdirectory).
            Path file = helper.resolveAgainstWorkingDir(outputFile);
            Path outputFileParent = file.toAbsolutePath().normalize().getParent();
            Path tempDir;
            try {
                Path tempRoot = helper.resolveAgainstWorkingDir(tempDirectory);
                if (tempRoot == null) {
                    tempRoot = outputFileParent;
                }
                Files.createDirectories(tempRoot);
                tempDir = Files.createTempDirectory(tempRoot, ".citydb-vis-tmp-");
                exportOptions.setOutputFile(new RegularOutputFile(tempDir.resolve("temp")));
            } catch (IOException e) {
                throw new ExecutionException("Failed to create temp directory for vis export.", e);
            }
            writeOptions.setTempDirectory(tempDir);

            // The writer removes the temp directory when it is closed. Until it
            // exists nobody else does, so a writer that could not be created
            // (e.g., rejected output path) must not leave the directory behind.
            boolean writerCreated = false;
            try (OutputFile output = builder.newOutputFile(file);
                 FeatureWriter writer = ioAdapter.createWriter(output, writeOptions);
                 Exporter exporter = Exporter.newInstance()) {
                writerCreated = true;

                logger.info("Exporting to {} file {}.",
                        ioManager.getFileFormat(ioAdapter),
                        getOutputLocation(output.getFile(), formatOptions));

                logger.debug("Querying features for export...");
                logger.trace("Using SQL query:\n{}", helper.getFormattedSql(executor.getSelect(), databaseAdapter));

                long sequenceId = 1;
                try (QueryResult result = executor.executeQuery()) {
                    exporter.startSession(databaseAdapter, exportOptions);
                    while (shouldRun && result.hasNext()) {
                        long id = result.getId();
                        exporter.exportFeature(id, sequenceId++).whenComplete((feature, t) -> {
                            if (feature == null) {
                                abort(null, id, writer, t);
                                return;
                            }

                            try {
                                ImplicitReferencePointReprojector.reproject(feature, databaseAdapter);
                                writer.write(feature, (success, e) -> {
                                    if (success != Boolean.TRUE) {
                                        abort(feature, id, writer, e);
                                        return;
                                    }

                                    statistics.add(feature);
                                    long count = counter.incrementAndGet();
                                    if (count % 1000 == 0) {
                                        logger.info("{} features exported.", count);
                                    }
                                });
                            } catch (Throwable e) {
                                abort(feature, id, writer, e);
                            }
                        });
                    }
                }

                // All feature IDs are read at this point. Unlike the regular
                // export, the writer does most of its work on close, so the
                // query connection is released now instead of staying idle
                // in a transaction until then.
                queryHelper.close();
            } catch (Throwable e) {
                logger.warn("Database export aborted due to an error.");
                throw new ExecutionException("A fatal error has occurred during export.", e);
            } finally {
                if (!writerCreated) {
                    deleteTempDirectory(tempDir);
                }
            }
        } catch (Throwable e) {
            shouldRun = false;
            throw e;
        } finally {
            logStatistics(statistics, "Export summary:", Level.INFO);
        }

        return shouldRun;
    }

    private void logStatistics(FeatureStatistics statistics, String title, Level level) {
        if (!statistics.isEmpty()) {
            logger.atLevel(level).log(title);
            statistics.logFeatureSummary(level);
        } else {
            logger.atLevel(level).log("No features exported.");
        }
    }

    /**
     * Best-effort removal of the per-run temp directory and whatever a
     * failed writer construction may already have put into it.
     */
    private void deleteTempDirectory(Path tempDir) {
        try (Stream<Path> paths = Files.walk(tempDir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            logger.warn("Failed to remove the temp directory {}.", tempDir, e);
        }
    }

    protected VisExportOptions getExportOptions() throws ExecutionException {
        VisExportOptions exportOptions;
        try {
            exportOptions = helper.getConfig().getOrElse(VisExportOptions.class, VisExportOptions::new);
        } catch (ConfigException e) {
            throw new ExecutionException("Failed to get vis-export options from config.", e);
        }

        if (threadsOptions != null && threadsOptions.getNumberOfThreads() != null) {
            exportOptions.setNumberOfThreads(threadsOptions.getNumberOfThreads());
        }

        // Visualization formats require WGS84 geographic coordinates.
        exportOptions.setTargetSrs(SrsReference.of(4326));

        // Under the default GLOBAL scope only the first feature to use an
        // implicit-geometry template receives the full geometry; every later
        // feature carries a bare reference. The vis pipeline consumes
        // exportFeature output directly and has no resolver for such
        // references, so every property must bring its prototype inline.
        exportOptions.setImplicitGeometryScope(ImplicitGeometryScope.TOP_LEVEL_FEATURE);

        if (queryOptions != null) {
            if (queryOptions.getLodOptions() != null) {
                exportOptions.setLodOptions(queryOptions.getLodOptions().getExportLodOptions());
            }

            if (queryOptions.getAppearanceOptions() != null) {
                getAppearanceOptions(exportOptions)
                        .setExportAppearances(queryOptions.getAppearanceOptions().isProcessAppearances())
                        .setThemes(queryOptions.getAppearanceOptions().getThemes());
            }
        }

        if (idListOptions != null) {
            exportOptions.setIdList(idListOptions.getIdList());
        }

        return exportOptions;
    }

    protected Query getQuery(VisExportOptions exportOptions) throws ExecutionException {
        try {
            Query query = queryOptions != null && queryOptions.getQuery() != null ?
                    queryOptions.getQuery() :
                    exportOptions.getQuery().orElseGet(Query::new);

            helper.setValidity(query, validityOptions);
            exportOptions.setValidity(query.getValidity());
            return query;
        } catch (FilterParseException e) {
            throw new ExecutionException("Failed to parse the provided CQL2 filter expression.", e);
        }
    }

    protected WriteOptions getWriteOptions(DatabaseAdapter adapter) throws ExecutionException {
        WriteOptions writeOptions;
        try {
            writeOptions = helper.getConfig().getOrElse(WriteOptions.class, WriteOptions::new);
        } catch (ConfigException e) {
            throw new ExecutionException("Failed to get write options from config.", e);
        }

        if (failFast != null) {
            writeOptions.setFailFast(failFast);
        }

        // tempDirectory is deliberately NOT set here — doExport overrides it
        // with the unique .citydb-vis-tmp-* directory it allocates for this run.

        if (threadsOptions != null && threadsOptions.getNumberOfThreads() != null) {
            writeOptions.setNumberOfThreads(threadsOptions.getNumberOfThreads());
        }

        if (writeOptions.getSrsName().isEmpty()) {
            writeOptions.setSrsName(adapter.getGeometryAdapter().getSrsHelper()
                    .getDefaultIdentifier(4326));
        }

        return writeOptions;
    }

    private AppearanceOptions getAppearanceOptions(VisExportOptions exportOptions) {
        AppearanceOptions appearanceOptions = exportOptions.getAppearanceOptions()
                .orElseGet(AppearanceOptions::new);
        exportOptions.setAppearanceOptions(appearanceOptions);
        return appearanceOptions;
    }

    private void abort(Feature feature, long id, FeatureWriter writer, Throwable e) {
        synchronized (lock) {
            if (shouldRun) {
                shouldRun = false;
                logger.warn("Database export aborted due to an error.");
                helper.logException(feature == null ?
                        "Failed to export feature (ID: " + id + ")." :
                        "Failed to export " + feature.getFeatureType().getLocalName() +
                                feature.getObjectId().map(objectId -> " '" + objectId + "'").orElse("") +
                                " (ID: " + id + ").", e);
                writer.cancel();
            }
        }
    }
}
