/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.exporter;

import org.citydb.cli.CommandHelper;
import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.*;
import org.citydb.cli.exporter.extension.FeatureExportProcessor;
import org.citydb.cli.exporter.options.OutputFileOptions;
import org.citydb.cli.exporter.options.QueryOptions;
import org.citydb.cli.exporter.options.TilingOptions;
import org.citydb.cli.exporter.util.MetadataHelper;
import org.citydb.cli.util.FeatureStatistics;
import org.citydb.cli.util.TokenReplacer;
import org.citydb.config.ConfigException;
import org.citydb.config.common.ConfigObject;
import org.citydb.config.common.SrsReference;
import org.citydb.core.file.OutputFile;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.srs.SpatialReference;
import org.citydb.database.srs.SrsException;
import org.citydb.io.IOAdapter;
import org.citydb.io.IOAdapterManager;
import org.citydb.io.OutputFileBuilder;
import org.citydb.io.writer.FeatureWriter;
import org.citydb.io.writer.WriteException;
import org.citydb.io.writer.WriteOptions;
import org.citydb.io.writer.metadata.Metadata;
import org.citydb.io.writer.options.OutputFormatOptions;
import org.citydb.io.writer.util.SequentialWriter;
import org.citydb.model.feature.Feature;
import org.citydb.operation.exporter.Exporter;
import org.citydb.operation.exporter.options.AppearanceOptions;
import org.citydb.query.Query;
import org.citydb.query.builder.sql.SqlBuildOptions;
import org.citydb.query.executor.QueryExecutor;
import org.citydb.query.executor.QueryResult;
import org.citydb.query.filter.encoding.FilterParseException;
import org.citydb.util.tiling.Tile;
import org.citydb.util.tiling.TileIterator;
import org.citydb.util.tiling.Tiling;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import picocli.CommandLine;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

public abstract class ExportController implements Command {
    @CommandLine.Mixin
    protected OutputFileOptions outputFileOptions;

    @CommandLine.Option(names = "--fail-fast",
            description = "Fail fast on errors.")
    protected Boolean failFast;

    @CommandLine.Option(names = "--temp-dir", paramLabel = "<dir>",
            description = "Store temporary files in this directory.")
    protected Path tempDirectory;

    @CommandLine.Option(names = "--texture-buckets", paramLabel = "<number>",
            description = "Distribute texture files over this number of subfolders (default: 0).")
    protected Integer numberOfTextureBuckets;

    @CommandLine.ArgGroup(exclusive = false)
    protected ThreadsOptions threadsOptions;

    @CommandLine.ArgGroup(exclusive = false)
    protected CrsOptions crsOptions;

    @CommandLine.ArgGroup(exclusive = false)
    protected TransformOptions transformOptions;

    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE,
            heading = "Query and filter options:%n")
    protected QueryOptions queryOptions;

    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE,
            heading = "ID list options:%n")
    protected DatabaseIdListOptions idListOptions;

    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE,
            heading = "Time-based feature history options:%n")
    protected ValidityOptions validityOptions;

    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE,
            heading = "Tiling options:%n")
    protected TilingOptions tilingOptions;

    @CommandLine.ArgGroup(exclusive = false, order = Integer.MAX_VALUE,
            heading = "Database connection options:%n")
    protected ConnectionOptions connectionOptions;

    @Inject
    protected CommandHelper helper;

    protected static final int ARG_GROUP_ORDER = 1;
    protected final Logger logger = LoggerFactory.getLogger(ExportController.class);
    private final Object lock = new Object();
    private volatile boolean shouldRun = true;

    protected abstract IOAdapter getIOAdapter(IOAdapterManager ioManager) throws ExecutionException;

    protected abstract OutputFormatOptions getFormatOptions(ConfigObject<OutputFormatOptions> formatOptions) throws ExecutionException;

    protected void beforeExport(ExportOptions exportOptions, WriteOptions writeOptions, DatabaseAdapter adapter) throws ExecutionException {
    }

    protected void beforeTileExport(QueryContext context, ExportOptions exportOptions, WriteOptions writeOptions, DatabaseAdapter adapter) throws ExecutionException {
    }

    protected void afterExport(boolean success, FeatureStatistics statistics) throws ExecutionException {
    }

    @Override
    public Integer call() throws ExecutionException {
        return doExport()
                ? CommandLine.ExitCode.OK
                : CommandLine.ExitCode.SOFTWARE;
    }

    protected boolean doExport() throws ExecutionException {
        IOAdapterManager ioManager = helper.getIOAdapterManager();
        IOAdapter ioAdapter = getIOAdapter(ioManager);
        OutputFileBuilder builder = OutputFileBuilder.newInstance()
                .tempDirectory(helper.resolveAgainstWorkingDir(tempDirectory))
                .defaultFileExtension(ioManager.getFileExtensions(ioAdapter).stream()
                        .findFirst()
                        .orElse(null));

        DatabaseAdapter databaseAdapter = helper.connect(connectionOptions);
        ExportOptions exportOptions = getExportOptions();
        WriteOptions writeOptions = getWriteOptions(exportOptions, databaseAdapter);
        writeOptions.getFormatOptions().set(getFormatOptions(writeOptions.getFormatOptions()));

        helper.logIndexStatus(Level.INFO, databaseAdapter);

        List<FeatureExportProcessor> featureProcessors = helper.getExtensions(FeatureExportProcessor.class);
        beforeExport(exportOptions, writeOptions, featureProcessors, databaseAdapter);

        Query query = getQuery(exportOptions);
        Tiling tiling = getTiling(exportOptions, writeOptions).orElse(null);
        MetadataHelper metadataHelper = MetadataHelper.of(exportOptions, writeOptions, tiling != null, databaseAdapter);

        FeatureStatistics statistics = new FeatureStatistics(databaseAdapter);
        AtomicLong counter = new AtomicLong();

        try (ExportQueryHelper queryHelper = ExportQueryHelper.of(tiling, query,
                exportOptions.getIdList().orElse(null), databaseAdapter)) {
            if (queryHelper.isUseTiling()) {
                if (!queryHelper.hasTiles()) {
                    logger.info("No matching features found for tiling.");
                    return shouldRun;
                }

                logger.info("Processing {} tile(s) based on provided tiling scheme.",
                        queryHelper.getTileMatrix().size());
            }

            TileIterator iterator = queryHelper.getTileMatrix().getTileIterator();
            while (iterator.hasNext()) {
                Tile tile = iterator.next();
                QueryContext context = queryHelper.getQueryContext(tile,
                        SqlBuildOptions.defaults()
                                .omitDistinct(true)
                                .withColumn(queryHelper.isUseTiling() ? "envelope" : null),
                        helper.resolveAgainstWorkingDir(tempDirectory));
                QueryExecutor executor = context.getQueryExecutor();

                beforeTileExport(context, exportOptions, writeOptions, databaseAdapter);

                Path file = helper.resolveAgainstWorkingDir(getOutputFile(outputFileOptions.getFile(), tile,
                        queryHelper));
                FeatureStatistics tileStatistics = new FeatureStatistics(databaseAdapter);

                try (OutputFile outputFile = builder.newOutputFile(file);
                     FeatureWriter writer = createWriter(outputFile, writeOptions, query, ioAdapter);
                     Exporter exporter = Exporter.newInstance()) {
                    exportOptions.setOutputFile(outputFile);

                    logger.info("{}Exporting to {} file {}.", getTileCounter(queryHelper, tile),
                            ioManager.getFileFormat(ioAdapter), outputFile.getFile());

                    Metadata metadata = metadataHelper.getMetadata(executor, outputFile, tile);
                    writer.writeMetadata(processMetadata(metadata));

                    logger.debug("Querying features for export...");
                    logger.trace("Using SQL query:\n{}", helper.getFormattedSql(executor.getSelect(), databaseAdapter));

                    long sequenceId = 1;
                    try (QueryResult result = executor.executeQuery()) {
                        exporter.startSession(databaseAdapter, exportOptions);
                        while (shouldRun && result.hasNext()) {
                            long id = result.getId();

                            if (queryHelper.isUseTiling() && !tile.isOnTile(databaseAdapter
                                    .getGeometryAdapter()
                                    .getEnvelope(result.get(rs -> rs.getObject("envelope"))))) {
                                continue;
                            }

                            exporter.exportFeature(id, sequenceId++).whenComplete((candidate, t) -> {
                                if (candidate == null) {
                                    abort(null, id, writer, t);
                                    return;
                                }

                                try {
                                    Feature feature = processFeature(candidate, featureProcessors);
                                    if (feature == null) {
                                        if (writer instanceof SequentialWriter sequentialWriter) {
                                            sequentialWriter.skip(candidate);
                                        }

                                        return;
                                    }

                                    writer.write(feature, (success, e) -> {
                                        if (success != Boolean.TRUE) {
                                            abort(feature, id, writer, e);
                                            return;
                                        }

                                        tileStatistics.add(feature);
                                        long count = counter.incrementAndGet();
                                        if (count % 1000 == 0) {
                                            logger.info("{} features exported.", count);
                                        }
                                    });
                                } catch (Throwable e) {
                                    abort(candidate, id, writer, e);
                                }
                            });
                        }
                    }
                } catch (Throwable e) {
                    logger.warn("Database export aborted due to an error.");
                    throw new ExecutionException("A fatal error has occurred during export.", e);
                } finally {
                    statistics.merge(tileStatistics);
                    if (queryHelper.isUseTiling()) {
                        logStatistics(tileStatistics, "Tile export summary:", Level.DEBUG);
                        if (tileStatistics.isEmpty() && writeOptions.isSkipEmptyTiles()) {
                            logger.debug("Deleting empty tile file {}.", file);
                            helper.deleteFileIfExists(file);
                        }
                    }
                }
            }
        } catch (Throwable e) {
            shouldRun = false;
            throw e;
        } finally {
            afterExport(shouldRun, statistics, featureProcessors);
            logStatistics(statistics, "Export summary:", Level.INFO);
        }

        return shouldRun;
    }

    protected Metadata processMetadata(Metadata metadata) throws ExecutionException {
        return metadata;
    }

    protected Feature processFeature(Feature feature) throws ExecutionException {
        return feature;
    }

    protected Query getQuery(ExportOptions exportOptions) throws ExecutionException {
        try {
            Query query = queryOptions != null && queryOptions.getQuery() != null
                    ? queryOptions.getQuery()
                    : exportOptions.getQuery().orElseGet(Query::new);

            helper.setValidity(query, validityOptions);
            exportOptions.setValidity(query.getValidity());
            return query;
        } catch (FilterParseException e) {
            throw new ExecutionException("Failed to parse the provided CQL2 filter expression.", e);
        }
    }

    protected Optional<Tiling> getTiling(ExportOptions exportOptions, WriteOptions writeOptions) throws ExecutionException {
        if (tilingOptions != null) {
            if (tilingOptions.isSkipEmptyTiles()) {
                writeOptions.setSkipEmptyTiles(true);
            }

            return Optional.ofNullable(tilingOptions.getTiling());
        }

        return exportOptions.getTiling();
    }

    protected ExportOptions getExportOptions() throws ExecutionException {
        ExportOptions exportOptions;
        try {
            exportOptions = helper.getConfig().getOrElse(ExportOptions.class, ExportOptions::new);
        } catch (ConfigException e) {
            throw new ExecutionException("Failed to get export options from config.", e);
        }

        if (threadsOptions != null && threadsOptions.getNumberOfThreads() != null) {
            exportOptions.setNumberOfThreads(threadsOptions.getNumberOfThreads());
        }

        if (crsOptions != null && crsOptions.getTargetSrs() != null) {
            exportOptions.setTargetSrs(crsOptions.getTargetSrs());
        }

        if (transformOptions != null) {
            exportOptions.setAffineTransform(transformOptions.getTransformationMatrix());
        }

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

        if (numberOfTextureBuckets != null) {
            getAppearanceOptions(exportOptions).setNumberOfTextureBuckets(numberOfTextureBuckets);
        }

        return exportOptions;
    }

    protected WriteOptions getWriteOptions(ExportOptions exportOptions, DatabaseAdapter adapter) throws ExecutionException {
        WriteOptions writeOptions;
        try {
            writeOptions = helper.getConfig().getOrElse(WriteOptions.class, WriteOptions::new);
        } catch (ConfigException e) {
            throw new ExecutionException("Failed to get write options from config.", e);
        }

        if (failFast != null) {
            writeOptions.setFailFast(failFast);
        }

        if (tempDirectory != null) {
            writeOptions.setTempDirectory(helper.resolveAgainstWorkingDir(tempDirectory));
        }

        if (threadsOptions != null && threadsOptions.getNumberOfThreads() != null) {
            writeOptions.setNumberOfThreads(threadsOptions.getNumberOfThreads());
        }

        if (outputFileOptions.getEncoding() != null) {
            writeOptions.setEncoding(outputFileOptions.getEncoding());
        }

        if (crsOptions != null && crsOptions.getName() != null) {
            writeOptions.setSrsName(crsOptions.getName());
        } else if (writeOptions.getSrsName().isEmpty()) {
            SrsReference targetSrs = exportOptions.getTargetSrs().orElse(null);
            if (targetSrs != null && targetSrs.getIdentifier().isPresent()) {
                writeOptions.setSrsName(targetSrs.getIdentifier().get());
            } else if (targetSrs != null && targetSrs.getSRID().isPresent()) {
                writeOptions.setSrsName(adapter.getGeometryAdapter().getSrsHelper()
                        .getDefaultIdentifier(targetSrs.getSRID().get()));
            } else {
                writeOptions.setSrsName(adapter.getDatabaseMetadata().getSpatialReference().getIdentifier());
            }
        }

        return writeOptions.setGeographicCoordinates(getTargetSrs(exportOptions, adapter).isGeographic());
    }

    protected SpatialReference getTargetSrs(ExportOptions exportOptions, DatabaseAdapter adapter) throws ExecutionException {
        try {
            return adapter.getGeometryAdapter().getSrsHelper()
                    .getSpatialReference(exportOptions.getTargetSrs().orElse(null))
                    .orElse(adapter.getDatabaseMetadata().getSpatialReference());
        } catch (SrsException | SQLException e) {
            throw new ExecutionException("The requested target SRS is not supported.", e);
        }
    }

    private void beforeExport(ExportOptions exportOptions, WriteOptions writeOptions, List<FeatureExportProcessor> processors, DatabaseAdapter adapter) throws ExecutionException {
        beforeExport(exportOptions, writeOptions, adapter);
        for (FeatureExportProcessor processor : processors) {
            processor.beforeExport(exportOptions, writeOptions, adapter);
        }
    }

    private void afterExport(boolean success, FeatureStatistics statistics, List<FeatureExportProcessor> processors) throws ExecutionException {
        ExecutionException exception = null;
        try {
            afterExport(success, statistics);
        } catch (ExecutionException e) {
            if (success) {
                exception = e;
            }
        }

        for (FeatureExportProcessor processor : processors) {
            try {
                processor.afterExport(success, statistics);
            } catch (ExecutionException e) {
                if (success && exception == null) {
                    exception = e;
                }
            }
        }

        if (exception != null) {
            throw exception;
        }
    }

    private Feature processFeature(Feature feature, List<FeatureExportProcessor> processors) throws ExecutionException {
        feature = processFeature(feature);
        if (feature == null) {
            return null;
        }

        for (FeatureExportProcessor processor : processors) {
            feature = processor.process(feature);
            if (feature == null) {
                return null;
            }
        }

        return feature;
    }

    private FeatureWriter createWriter(OutputFile file, WriteOptions options, Query query, IOAdapter ioAdapter) throws WriteException {
        FeatureWriter writer = ioAdapter.createWriter(file, options);
        return query.getSorting().isPresent()
                ? SequentialWriter.of(writer)
                : writer;
    }

    private AppearanceOptions getAppearanceOptions(ExportOptions exportOptions) {
        AppearanceOptions appearanceOptions = exportOptions.getAppearanceOptions()
                .orElseGet(AppearanceOptions::new);
        exportOptions.setAppearanceOptions(appearanceOptions);
        return appearanceOptions;
    }

    private String getTileCounter(ExportQueryHelper queryHelper, Tile tile) {
        return queryHelper.isUseTiling()
                ? "[" + (tile.getRow() * queryHelper.getTileMatrix().getColumns() + tile.getColumn() + 1) + "|"
                + queryHelper.getTileMatrix().size() + "] "
                : "";
    }

    private Path getOutputFile(Path outputFile, Tile tile, ExportQueryHelper queryHelper) {
        if (queryHelper.isUseTiling()) {
            String input = outputFile.toString();
            String resolved = TokenReplacer.replaceTileTokens(input, tile);

            if (!resolved.equals(input)) {
                return Path.of(resolved);
            } else if (queryHelper.getTileMatrix().size() > 1) {
                return getDefaultOutputFile(outputFile, tile);
            }
        }

        return outputFile;
    }

    private Path getDefaultOutputFile(Path file, Tile tile) {
        String suffix = "_" + tile.getColumn() + "_" + tile.getRow();
        String fileName = file.getFileName().toString();
        int index = fileName.lastIndexOf('.');
        return file.resolveSibling(index > 0
                ? fileName.substring(0, index) + suffix + fileName.substring(index)
                : fileName + suffix);
    }

    private void logStatistics(FeatureStatistics statistics, String title, Level level) {
        if (!statistics.isEmpty()) {
            logger.atLevel(level).log(title);
            statistics.logFeatureSummary(level);
        } else {
            logger.atLevel(level).log("No features exported.");
        }
    }

    private void abort(Feature feature, long id, FeatureWriter writer, Throwable e) {
        synchronized (lock) {
            if (shouldRun) {
                shouldRun = false;
                logger.warn("Database export aborted due to an error.");
                helper.logException(feature == null
                        ? "Failed to export feature (ID: " + id + ")."
                        : "Failed to export " + feature.getFeatureType().getLocalName()
                        + feature.getObjectId().map(objectId -> " '" + objectId + "'").orElse("") +
                        " (ID: " + id + ").", e);
                writer.cancel();
            }
        }
    }
}
