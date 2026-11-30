/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.importer;

import org.citydb.core.cache.PersistentMapStore;
import org.citydb.core.file.FileLocator;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.schema.SchemaMapping;
import org.citydb.database.schema.Table;
import org.citydb.model.common.ExternalFile;
import org.citydb.model.common.Referencable;
import org.citydb.model.feature.Feature;
import org.citydb.model.feature.FeatureDescriptor;
import org.citydb.model.geometry.ImplicitGeometry;
import org.citydb.model.property.*;
import org.citydb.model.util.AffineTransformer;
import org.citydb.operation.importer.common.DatabaseImporter;
import org.citydb.operation.importer.feature.FeatureImporter;
import org.citydb.operation.importer.property.*;
import org.citydb.operation.importer.reference.CacheType;
import org.citydb.operation.importer.reference.ReferenceCache;
import org.citydb.operation.importer.reference.ReferenceManager;
import org.citydb.operation.importer.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class ImportHelper {
    private final Logger logger = LoggerFactory.getLogger(ImportHelper.class);
    private final DatabaseAdapter adapter;
    private final ImportOptions options;
    private final ReferenceManager referenceManager;
    private final PersistentMapStore store;
    private final ImportLogger importLogger;
    private final Connection connection;
    private final SchemaMapping schemaMapping;
    private final TableHelper tableHelper;
    private final SequenceGenerator sequenceGenerator;
    private final AffineTransformer transformer;
    private final Map<CacheType, ReferenceCache> caches = new EnumMap<>(CacheType.class);
    private final List<ImportLogEntry> logEntries = new ArrayList<>();
    private final Importer.TransactionMode transactionMode;
    private final boolean ownsConnection;
    private final boolean failFast;
    private final int batchSize;

    private OffsetDateTime importTime;
    private Lifespan inheritedLifespan = Lifespan.NONE;
    private SequenceValues sequenceValues;
    private boolean shouldCommit;
    private boolean closed;

    ImportHelper(DatabaseAdapter adapter, ImportOptions options, ReferenceManager referenceManager,
                 PersistentMapStore store, ImportLogger importLogger, Connection connection,
                 Importer.TransactionMode transactionMode) throws SQLException {
        this.adapter = adapter;
        this.options = options;
        this.referenceManager = referenceManager;
        this.store = store;
        this.importLogger = importLogger;

        ownsConnection = connection == null;
        this.transactionMode = ownsConnection ? transactionMode : null;
        this.connection = ownsConnection ? adapter.getPool().getConnection(false) : connection;

        schemaMapping = adapter.getSchemaAdapter().getSchemaMapping();
        tableHelper = new TableHelper(this);
        sequenceGenerator = new SequenceGenerator(this);
        transformer = options.getAffineTransform().map(AffineTransformer::of).orElse(null);
        failFast = options.isFailFast();
        batchSize = adapter.getSchemaAdapter().getDefaultBatchSize();
    }

    public DatabaseAdapter getAdapter() {
        return adapter;
    }

    public ImportOptions getOptions() {
        return options;
    }

    public SchemaMapping getSchemaMapping() {
        return schemaMapping;
    }

    public Connection getConnection() {
        return connection;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public TableHelper getTableHelper() {
        return tableHelper;
    }

    public OffsetDateTime getImportTime() {
        return importTime;
    }

    public Lifespan getInheritedLifespan() {
        return inheritedLifespan;
    }

    public void setInheritedLifespan(Lifespan inheritedLifespan) {
        this.inheritedLifespan = inheritedLifespan != null ? inheritedLifespan : Lifespan.NONE;
    }

    public SequenceValues getSequenceValues() {
        return sequenceValues;
    }

    public void logOrThrow(Level level, String message, Throwable cause) throws ImportException {
        if (!failFast) {
            logger.atLevel(level).setCause(cause).log(message);
        } else {
            throw new ImportException(message, cause);
        }
    }

    public void logOrThrow(Level level, String message) throws ImportException {
        logOrThrow(level, message, null);
    }

    public String formatMessage(Feature feature, String message) {
        return getObjectSignature(feature) + ": " + message;
    }

    public String formatMessage(Referencable object, String message) {
        return getObjectSignature(object) + ": " + message;
    }

    public String getObjectSignature(Feature feature) {
        String objectId = feature.getObjectId().orElse(null);
        return schemaMapping.getPrefixedName(feature.getFeatureType()) +
                (objectId != null ? " '" + objectId + "'" : "");
    }

    public String getObjectSignature(Referencable object) {
        String objectId = object.getObjectId().orElse(null);
        return object.getClass().getSimpleName() +
                (objectId != null ? " '" + objectId + "'" : "");
    }

    public ReferenceCache getOrCreateReferenceCache(CacheType type) {
        return caches.computeIfAbsent(type, v -> new ReferenceCache(type));
    }

    public FileLocator getFileLocator(ExternalFile file) {
        if (file != null) {
            return file.getPath().map(FileLocator::of)
                    .orElseGet(() -> FileLocator.of(file.getFileLocation()));
        }

        return null;
    }

    public boolean lookupAndPut(ImplicitGeometry implicitGeometry) {
        String objectId = implicitGeometry.getObjectId().orElse(null);
        return objectId != null && store.getOrCreateMap("implicit-geometries").putIfAbsent(objectId, true) != null;
    }

    public boolean lookupAndPut(ExternalFile externalFile) {
        String objectId = externalFile.getObjectId().orElse(null);
        return objectId != null && store.getOrCreateMap("external-files").putIfAbsent(objectId, true) != null;
    }

    FeatureDescriptor importFeature(Feature feature) throws ImportException {
        try {
            if (transformer != null) {
                transformer.transform(feature);
            }

            importTime = options.getImportTime().orElseGet(() -> OffsetDateTime.now().withNano(0));
            inheritedLifespan = Lifespan.NONE;
            sequenceValues = sequenceGenerator.generateNextValues(feature);
            FeatureDescriptor descriptor = tableHelper.getOrCreateImporter(FeatureImporter.class).doImport(feature);

            if (importLogger != null) {
                logEntries.add(ImportLogEntry.of(feature, descriptor));
            }

            executeBatch(false, transactionMode == Importer.TransactionMode.COMMIT_BATCHES);
            return descriptor;
        } catch (Exception e) {
            throw new ImportException("Failed to import feature.", e);
        }
    }

    PropertyDescriptor importProperty(Property<?> property, long featureId) throws ImportException {
        return importProperties(List.of(new PropertyImport(property, featureId))).getFirst();
    }

    List<PropertyDescriptor> importProperties(List<PropertyImport> imports) throws ImportException {
        try {
            List<Property<?>> properties = new ArrayList<>(imports.size());
            for (PropertyImport propertyImport : imports) {
                if (transformer != null) {
                    transformer.transform(propertyImport.property());
                }

                properties.add(propertyImport.property());
            }

            importTime = options.getImportTime().orElseGet(() -> OffsetDateTime.now().withNano(0));
            inheritedLifespan = Lifespan.NONE;
            sequenceValues = sequenceGenerator.generateNextValues(properties);

            List<PropertyDescriptor> descriptors = new ArrayList<>(imports.size());
            for (PropertyImport propertyImport : imports) {
                descriptors.add(doImport(propertyImport.property(), propertyImport.featureId()));
            }

            executeBatch(false, transactionMode == Importer.TransactionMode.COMMIT_BATCHES);
            return descriptors;
        } catch (Exception e) {
            throw new ImportException("Failed to import properties.", e);
        }
    }

    private PropertyDescriptor doImport(Property<?> property, long featureId) throws ImportException, SQLException {
        return switch (property) {
            case FeatureProperty featureProperty -> tableHelper.getOrCreateImporter(FeaturePropertyImporter.class)
                    .doImport(featureProperty, featureId);
            case GeometryProperty geometryProperty -> tableHelper.getOrCreateImporter(GeometryPropertyImporter.class)
                    .doImport(geometryProperty, featureId);
            case ImplicitGeometryProperty implicitGeometryProperty ->
                    tableHelper.getOrCreateImporter(ImplicitGeometryPropertyImporter.class)
                            .doImport(implicitGeometryProperty, featureId);
            case AddressProperty addressProperty -> tableHelper.getOrCreateImporter(AddressPropertyImporter.class)
                    .doImport(addressProperty, featureId);
            case AppearanceProperty appearanceProperty ->
                    tableHelper.getOrCreateImporter(AppearancePropertyImporter.class)
                            .doImport(appearanceProperty, featureId);
            case Attribute attribute -> tableHelper.getOrCreateImporter(AttributeImporter.class)
                    .doImport(attribute, featureId);
        };
    }

    public void executeBatch(Table table) throws SQLException {
        for (Table candidate : tableHelper.getCommitOrder(table)) {
            for (DatabaseImporter importer : tableHelper.getImporters(candidate)) {
                importer.executeBatch();
            }
        }

        shouldCommit = true;
    }

    void executeBatch(boolean force, boolean commit) throws ImportException, SQLException {
        if (force || shouldCommit) {
            try {
                for (Table table : tableHelper.getCommitOrder()) {
                    for (DatabaseImporter importer : tableHelper.getImporters(table)) {
                        importer.executeBatch();
                    }
                }

                for (ReferenceCache cache : caches.values()) {
                    referenceManager.storeReferences(cache);
                }

                if (commit && ownsConnection) {
                    connection.commit();
                } else if (transactionMode == Importer.TransactionMode.ROLLBACK) {
                    connection.rollback();
                }

                updateImportLog(commit && ownsConnection);
            } catch (SQLException e) {
                if (ownsConnection) {
                    connection.rollback();
                }

                throw e;
            } finally {
                shouldCommit = false;
            }
        }
    }

    private void updateImportLog(boolean commit) throws ImportException {
        if (importLogger != null && !logEntries.isEmpty()) {
            try {
                for (ImportLogEntry logEntry : logEntries) {
                    importLogger.log(logEntry.setCommitted(commit));
                }
            } finally {
                logEntries.clear();
            }
        }
    }

    void close() throws ImportException, SQLException {
        if (closed) {
            return;
        }

        try {
            updateImportLog(false);
            logEntries.clear();
            sequenceGenerator.close();
            tableHelper.close();
        } finally {
            closed = true;
            if (ownsConnection) {
                connection.close();
            }
        }
    }
}
