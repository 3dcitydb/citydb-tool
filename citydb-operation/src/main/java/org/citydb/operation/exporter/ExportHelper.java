/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter;

import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.schema.SchemaMapping;
import org.citydb.database.srs.SpatialReference;
import org.citydb.database.srs.SrsException;
import org.citydb.database.util.OperationHelper;
import org.citydb.model.address.Address;
import org.citydb.model.appearance.SurfaceData;
import org.citydb.model.common.ExternalFile;
import org.citydb.model.feature.Feature;
import org.citydb.model.geometry.ImplicitGeometry;
import org.citydb.model.util.IdCreator;
import org.citydb.operation.exporter.feature.FeatureHierarchyExporter;
import org.citydb.operation.exporter.geometry.ImplicitGeometryExporter;
import org.citydb.operation.exporter.options.LodOptions;
import org.citydb.operation.exporter.util.*;
import org.citydb.sqlbuilder.query.Selection;
import org.citydb.sqlbuilder.schema.Column;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;

public class ExportHelper {
    private final DatabaseAdapter adapter;
    private final ExportOptions options;
    private final ImplicitGeometryRegistry implicitGeometryRegistry;
    private final Connection connection;
    private final SchemaMapping schemaMapping;
    private final SpatialReference targetSrs;
    private final boolean reprojectImplicitGeometries;
    private final ValidityFilter validityFilter;
    private final LodFilter lodFilter;
    private final PropertyFilter propertyFilter;
    private final Postprocessor postprocessor;
    private final TableHelper tableHelper;
    private final SurfaceDataMapper surfaceDataMapper = new SurfaceDataMapper();
    private final Set<String> featureIdCache = new HashSet<>();
    private final Set<String> surfaceDataIdCache = new HashSet<>();
    private final Set<String> implicitGeometryIdCache = new HashSet<>();
    private final Set<String> addressIdCache = new HashSet<>();
    private final Set<String> externalFileIdCache = new HashSet<>();

    ExportHelper(DatabaseAdapter adapter, ExportOptions options, ImplicitGeometryRegistry implicitGeometryRegistry,
                 PropertyProjection propertyProjection) throws SQLException, SrsException {
        this.adapter = adapter;
        this.options = options;
        this.implicitGeometryRegistry = implicitGeometryRegistry;

        connection = adapter.getPool().getConnection();
        schemaMapping = adapter.getSchemaAdapter().getSchemaMapping();
        targetSrs = adapter.getGeometryAdapter().getSrsHelper().getSpatialReference(options.getTargetSrs().orElse(null))
                .orElse(adapter.getDatabaseMetadata().getSpatialReference());
        SpatialReference databaseSrs = adapter.getDatabaseMetadata().getSpatialReference();
        reprojectImplicitGeometries = databaseSrs.getSRID() != targetSrs.getSRID() && !databaseSrs.isGeographic();
        validityFilter = new ValidityFilter(options.getValidity());
        lodFilter = new LodFilter(options.getLodOptions().orElseGet(LodOptions::new));
        propertyFilter = new PropertyFilter(propertyProjection);
        postprocessor = new Postprocessor(this);
        tableHelper = new TableHelper(this);
    }

    public DatabaseAdapter getAdapter() {
        return adapter;
    }

    public ExportOptions getOptions() {
        return options;
    }

    public ImplicitGeometryRegistry getImplicitGeometryRegistry() {
        return implicitGeometryRegistry;
    }

    public SchemaMapping getSchemaMapping() {
        return schemaMapping;
    }

    public Connection getConnection() {
        return connection;
    }

    public ValidityFilter getValidityFilter() {
        return validityFilter;
    }

    public LodFilter getLodFilter() {
        return lodFilter;
    }

    public PropertyFilter getPropertyFilter() {
        return propertyFilter;
    }

    public SurfaceDataMapper getSurfaceDataMapper() {
        return surfaceDataMapper;
    }

    public TableHelper getTableHelper() {
        return tableHelper;
    }

    public OperationHelper getOperationHelper() {
        return adapter.getSchemaAdapter().getOperationHelper();
    }

    public int getSRID() {
        return targetSrs.getSRID();
    }

    public String getSrsIdentifier() {
        return targetSrs.getIdentifier();
    }

    public boolean isReprojectImplicitGeometries() {
        return reprojectImplicitGeometries;
    }

    public String createId() {
        return IdCreator.getInstance().createId();
    }

    public boolean lookupAndPut(Feature feature) {
        String objectId = feature.getObjectId().orElse(null);
        return objectId != null && !featureIdCache.add(objectId);
    }

    public boolean lookupAndPut(SurfaceData<?> surfaceData) {
        String objectId = surfaceData.getObjectId().orElse(null);
        return objectId != null && !surfaceDataIdCache.add(objectId);
    }

    public boolean lookupAndPut(ImplicitGeometry geometry) {
        String objectId = geometry.getObjectId().orElse(null);
        return objectId != null && !implicitGeometryIdCache.add(objectId);
    }

    public boolean lookupAndPut(Address address) {
        String objectId = address.getObjectId().orElse(null);
        return objectId != null && !addressIdCache.add(objectId);
    }

    public boolean lookupAndPut(ExternalFile externalFile) {
        String objectId = externalFile.getObjectId().orElse(null);
        return objectId != null && !externalFileIdCache.add(objectId);
    }

    public Selection<?> getTransformOperator(Column column) {
        return adapter.getDatabaseMetadata().getSpatialReference().getSRID() == getSRID()
                ? column
                : adapter.getGeometryAdapter().getSpatialOperationHelper()
                .transform(column, getSRID())
                .as(column.getName());
    }

    Feature exportFeature(long id, long sequenceId) throws ExportException {
        try {
            Feature feature = tableHelper.getOrCreateExporter(FeatureHierarchyExporter.class).doExport(id);
            if (feature != null) {
                feature.getDescriptor().ifPresent(descriptor -> descriptor.setSequenceId(sequenceId));
                postprocessor.process(feature);
            }

            return feature;
        } catch (Exception e) {
            throw new ExportException("Failed to export feature (ID: " + id + ").", e);
        } finally {
            clear();
        }
    }

    ImplicitGeometry exportImplicitGeometry(long id) throws ExportException {
        try {
            ImplicitGeometry implicitGeometry = tableHelper.getOrCreateExporter(ImplicitGeometryExporter.class)
                    .doExport(id);
            if (implicitGeometry != null) {
                postprocessor.process(implicitGeometry);
            }

            return implicitGeometry;
        } catch (Exception e) {
            throw new ExportException("Failed to export implicit geometry (ID: " + id + ").", e);
        } finally {
            clear();
        }
    }

    private void clear() {
        lodFilter.reset();
        propertyFilter.reset();
        surfaceDataMapper.clear();
        featureIdCache.clear();
        surfaceDataIdCache.clear();
        implicitGeometryIdCache.clear();
        addressIdCache.clear();
        externalFileIdCache.clear();
    }

    protected void close() throws ExportException, SQLException {
        try {
            tableHelper.close();
        } finally {
            connection.close();
        }
    }
}
