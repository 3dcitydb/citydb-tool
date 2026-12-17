/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.deleter;

import org.citydb.cli.CommandHelper;
import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.*;
import org.citydb.cli.deleter.options.MetadataOptions;
import org.citydb.cli.deleter.options.QueryOptions;
import org.citydb.cli.util.IdListHelper;
import org.citydb.config.ConfigException;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.operation.deleter.Deleter;
import org.citydb.operation.deleter.options.DeleteMode;
import org.citydb.query.Query;
import org.citydb.query.builder.sql.SqlBuildOptions;
import org.citydb.query.executor.QueryExecutor;
import org.citydb.query.executor.QueryResult;
import org.citydb.query.filter.encoding.FilterParseException;
import org.citydb.query.temptable.FeatureIdTable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import picocli.CommandLine;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicLong;

@CommandLine.Command(
        name = "delete",
        description = "Delete features from the database.")
public class DeleteCommand implements Command {
    enum Mode {delete, terminate}

    @CommandLine.Option(names = "--temp-dir", paramLabel = "<dir>",
            description = "Store temporary files in this directory.")
    private Path tempDirectory;

    @CommandLine.Option(names = {"-m", "--delete-mode"}, paramLabel = "<mode>", defaultValue = "terminate",
            description = "Delete mode: ${COMPLETION-CANDIDATES} (default: ${DEFAULT-VALUE}).")
    private Mode mode;

    @CommandLine.Option(names = "--preview",
            description = "Run in preview mode. Features will not be deleted.")
    private boolean preview;

    @CommandLine.Option(names = {"-c", "--commit"}, paramLabel = "<number>",
            description = "Commit after deleting this number of features.")
    private int commit;

    @CommandLine.ArgGroup(exclusive = false,
            heading = "Metadata options for terminate operations:%n")
    private MetadataOptions metadataOptions;

    @CommandLine.ArgGroup(exclusive = false,
            heading = "Query and filter options:%n")
    private QueryOptions queryOptions;

    @CommandLine.ArgGroup(exclusive = false,
            heading = "ID list options:%n")
    private DatabaseIdListOptions idListOptions;

    @CommandLine.ArgGroup(exclusive = false,
            heading = "Time-based feature history options:%n")
    private ValidityOptions validityOptions;

    @CommandLine.ArgGroup(exclusive = false,
            heading = "Database connection options:%n")
    private ConnectionOptions connectionOptions;

    @CommandLine.Spec
    private CommandLine.Model.CommandSpec commandSpec;

    @Inject
    private CommandHelper helper;

    private final Logger logger = LoggerFactory.getLogger(DeleteCommand.class);
    private final Object lock = new Object();
    private volatile boolean shouldRun = true;

    @Override
    public Integer call() throws ExecutionException {
        DatabaseAdapter databaseAdapter = helper.connect(connectionOptions);
        DeleteOptions deleteOptions = getDeleteOptions();
        Query query = getQuery(deleteOptions);

        try (Connection connection = databaseAdapter.getPool().getConnection(false);
             FeatureIdTable idTable = createIdTable(deleteOptions, connection, databaseAdapter)) {
            if (idTable != null) {
                query.addTempTableFilter(idTable.createFilter());
            }

            return deleteFeatures(query, deleteOptions, connection, databaseAdapter)
                    ? CommandLine.ExitCode.OK
                    : CommandLine.ExitCode.SOFTWARE;
        } catch (SQLException e) {
            throw new ExecutionException("Failed to query the features to delete.", e);
        }
    }

    private boolean deleteFeatures(Query query, DeleteOptions deleteOptions, Connection connection, DatabaseAdapter databaseAdapter) throws ExecutionException {
        int commitAfter = deleteOptions.getCommitAfter();
        boolean autoCommit = !preview && commitAfter > 0;

        DeleteLogger deleteLogger = new DeleteLogger(autoCommit, databaseAdapter);
        Deleter.TransactionMode transactionMode = Deleter.TransactionMode.COMMIT_SESSION;

        QueryExecutor executor = helper.getQueryExecutor(query,
                SqlBuildOptions.defaults().omitDistinct(true),
                helper.resolveAgainstWorkingDir(tempDirectory),
                connection,
                databaseAdapter);

        AtomicLong counter = new AtomicLong();
        boolean successful = false;

        helper.logIndexStatus(Level.INFO, databaseAdapter);
        logger.info("{} features in the database.",
                deleteOptions.getMode() == DeleteMode.TERMINATE ? "Terminating" : "Deleting");

        if (preview) {
            logger.info("Delete is running in preview mode. Features will not be deleted.");
            if (commitAfter > 0) {
                transactionMode = Deleter.TransactionMode.ROLLBACK;
            }
        } else if (autoCommit) {
            logger.info("Committing delete operation after {} feature(s).", commitAfter);
            transactionMode = Deleter.TransactionMode.COMMIT_BATCHES;
        } else {
            logger.info("Committing delete operation in a single transaction.");
        }

        try {
            logger.debug("Querying features for deletion...");
            logger.trace("Using SQL query:\n{}", helper.getFormattedSql(executor.getSelect(), databaseAdapter));

            try (Deleter deleter = Deleter.newInstance();
                 QueryResult result = executor.executeQuery()) {
                deleter.setDeleteLogger(deleteLogger)
                        .setTransactionMode(transactionMode)
                        .startSession(databaseAdapter, deleteOptions);

                while (shouldRun && result.hasNext()) {
                    long id = result.getId();
                    deleteLogger.add(id, result.getObjectClassId());

                    deleter.deleteFeature(id).whenComplete((success, t) -> {
                        if (success != Boolean.TRUE) {
                            abort(id, t);
                            return;
                        }

                        long count = counter.incrementAndGet();
                        if (count % 1000 == 0) {
                            logger.info("{} features processed.", count);
                        }
                    });
                }

                if (shouldRun && deleter.wasSuccessful()) {
                    if (preview) {
                        deleter.flush();
                        deleter.abortSession();
                    } else {
                        deleter.completeSession();
                    }
                } else {
                    deleter.abortSession();
                }

                successful = deleter.wasSuccessful();
            }
        } catch (Throwable e) {
            logger.warn("Database delete aborted due to an error.");
            throw new ExecutionException("A fatal error has occurred during delete.", e);
        } finally {
            if ((successful || autoCommit)
                    && !deleteLogger.getStatistics().isEmpty()) {
                logger.info(!preview ? "Delete summary:" : "Preview of features to be deleted:");
                deleteLogger.getStatistics().logFeatureSummary(Level.INFO);
            } else {
                logger.info("No features deleted.");
            }
        }

        return shouldRun;
    }

    private FeatureIdTable createIdTable(DeleteOptions deleteOptions, Connection connection, DatabaseAdapter adapter) throws ExecutionException {
        IdList idList = deleteOptions.getIdList().orElse(null);
        return idList != null
                ? IdListHelper.of(idList).createIdTable(connection, adapter)
                : null;
    }

    private Query getQuery(DeleteOptions deleteOptions) throws ExecutionException {
        try {
            Query query = queryOptions != null
                    ? queryOptions.getQuery()
                    : deleteOptions.getQuery().orElseGet(Query::new);

            return helper.setValidity(query, validityOptions);
        } catch (FilterParseException e) {
            throw new ExecutionException("Failed to parse the provided CQL2 filter expression.", e);
        }
    }

    private DeleteOptions getDeleteOptions() throws ExecutionException {
        DeleteOptions deleteOptions;
        try {
            deleteOptions = helper.getConfig().getOrElse(DeleteOptions.class, DeleteOptions::new);
        } catch (ConfigException e) {
            throw new ExecutionException("Failed to get delete options from config.", e);
        }

        if (Command.hasMatchedOption("--delete-mode", commandSpec)) {
            deleteOptions.setMode(mode == Mode.terminate ? DeleteMode.TERMINATE : DeleteMode.DELETE);
        }

        if (Command.hasMatchedOption("--commit", commandSpec)) {
            deleteOptions.setCommitAfter(commit);
        }

        if (idListOptions != null) {
            deleteOptions.setIdList(idListOptions.getIdList());
        }

        if (metadataOptions != null) {
            if (metadataOptions.getTerminationDate() != null) {
                deleteOptions.setTerminationDate(metadataOptions.getTerminationDate());
            }

            if (metadataOptions.getLineage() != null) {
                deleteOptions.setLineage(metadataOptions.getLineage());
            }

            if (metadataOptions.getUpdatingPerson() != null) {
                deleteOptions.setUpdatingPerson(metadataOptions.getUpdatingPerson());
            }

            if (metadataOptions.getReasonForUpdate() != null) {
                deleteOptions.setReasonForUpdate(metadataOptions.getReasonForUpdate());
            }
        }

        return deleteOptions;
    }

    @Override
    public void preprocess(CommandLine commandLine) {
        if (Command.hasMatchedOption("--commit", commandSpec) && commit <= 0) {
            throw new CommandLine.ParameterException(commandLine,
                    "Error: The number for --commit must be a positive integer but was '" + commit + "'");
        }
    }

    private void abort(long id, Throwable e) {
        synchronized (lock) {
            if (shouldRun) {
                shouldRun = false;
                logger.warn("Database delete aborted due to an error.");
                helper.logException("Failed to delete feature (ID: " + id + ").", e);
            }
        }
    }
}
