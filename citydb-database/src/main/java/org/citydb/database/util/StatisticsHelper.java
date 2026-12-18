/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.util;

import org.citydb.core.tuple.Pair;
import org.citydb.database.DatabaseException;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.geometry.GeometryException;
import org.citydb.database.metadata.DatabaseSize;
import org.citydb.database.schema.DataType;
import org.citydb.database.schema.FeatureType;
import org.citydb.database.schema.SchemaMapping;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.geometry.Envelope;
import org.citydb.model.geometry.GeometryType;
import org.citydb.sqlbuilder.function.Function;
import org.citydb.sqlbuilder.join.Join;
import org.citydb.sqlbuilder.join.Joins;
import org.citydb.sqlbuilder.literal.IntegerLiteral;
import org.citydb.sqlbuilder.operation.Case;
import org.citydb.sqlbuilder.operation.Exists;
import org.citydb.sqlbuilder.operation.Operators;
import org.citydb.sqlbuilder.query.Select;
import org.citydb.sqlbuilder.query.Selection;
import org.citydb.sqlbuilder.schema.Column;
import org.citydb.sqlbuilder.schema.Table;
import org.citydb.sqlbuilder.schema.WildcardColumn;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

public abstract class StatisticsHelper {
    public static final String NULL_THEME = "<none>";
    protected final DatabaseAdapter adapter;

    protected StatisticsHelper(DatabaseAdapter adapter) {
        this.adapter = adapter;
    }

    public enum FeatureScope {
        ALL,
        ACTIVE,
        TERMINATED
    }

    public abstract DatabaseSize getDatabaseSize(Connection connection) throws DatabaseException, SQLException;

    protected abstract Selection<?> getGeometryType(Table geometryData);

    public record FeatureInfo(long count, Envelope extent) {
    }

    public record SurfaceDataInfo(boolean hasMaterials, boolean hasTextures, boolean hasGeoreferencedTextures) {
    }

    public record GenericAttributeInfo(FeatureType featureType, Optional<String> set, String name, DataType dataType,
                                       long count) {
    }

    public Map<FeatureType, Long> getFeatureCount(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getFeatureCount(scope, connection);
        }
    }

    public Map<FeatureType, Long> getFeatureCount(FeatureScope scope, Connection connection) throws SQLException {
        Table feature = Table.of(org.citydb.database.schema.Table.FEATURE.getName(), getSchema());
        Column objectClassId = feature.column("objectclass_id");
        Column terminationDate = feature.column("termination_date");

        Select select = Select.newInstance()
                .select(objectClassId, Function.of("count", feature.column("id")))
                .from(feature)
                .groupBy(objectClassId);

        switch (scope) {
            case ACTIVE -> select.where(terminationDate.isNull());
            case TERMINATED -> select.where(terminationDate.isNotNull());
        }

        Map<FeatureType, Long> featureCount = new IdentityHashMap<>();
        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            SchemaMapping schemaMapping = getSchemaMapping();
            while (rs.next()) {
                FeatureType featureType = schemaMapping.getFeatureType(rs.getInt(1));
                featureCount.put(featureType, rs.getLong(2));
            }
        }

        return featureCount;
    }

    public Map<FeatureType, FeatureInfo> getFeatureCountAndExtent(FeatureScope scope) throws DatabaseException, SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getFeatureCountAndExtent(scope, connection);
        }
    }

    public Map<FeatureType, FeatureInfo> getFeatureCountAndExtent(FeatureScope scope, Connection connection) throws DatabaseException, SQLException {
        Table feature = Table.of(org.citydb.database.schema.Table.FEATURE.getName(), getSchema());
        Column objectClassId = feature.column("objectclass_id");
        Column terminationDate = feature.column("termination_date");

        Select select = Select.newInstance()
                .select(objectClassId, Function.of("count", feature.column("id")),
                        adapter.getGeometryAdapter().getSpatialOperationHelper().extent(feature.column("envelope")))
                .from(feature)
                .groupBy(objectClassId);

        switch (scope) {
            case ACTIVE -> select.where(terminationDate.isNull());
            case TERMINATED -> select.where(terminationDate.isNotNull());
        }

        Map<FeatureType, FeatureInfo> featureCount = new IdentityHashMap<>();
        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            SchemaMapping schemaMapping = getSchemaMapping();
            while (rs.next()) {
                FeatureType featureType = schemaMapping.getFeatureType(rs.getInt(1));
                Envelope envelope = adapter.getGeometryAdapter().getEnvelope(rs.getObject(3));
                featureCount.put(featureType, new FeatureInfo(rs.getLong(2), envelope != null
                        ? envelope.setSRID(adapter.getDatabaseMetadata().getSpatialReference().getSRID())
                        : Envelope.empty()));
            }
        } catch (GeometryException e) {
            throw new DatabaseException("Failed to query and aggregate feature extents.", e);
        }

        return featureCount;
    }

    public Map<String, Long> getFeatureCountByLod(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getFeatureCountByLod(scope, connection);
        }
    }

    public Map<String, Long> getFeatureCountByLod(FeatureScope scope, Connection connection) throws SQLException {
        return getCountByLod("feature_id", scope, connection);
    }

    public Map<GeometryType, Long> getGeometryCount(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getGeometryCount(scope, connection);
        }
    }

    public Map<GeometryType, Long> getGeometryCount(FeatureScope scope, Connection connection) throws SQLException {
        Table geometryData = Table.of(org.citydb.database.schema.Table.GEOMETRY_DATA.getName(), getSchema());
        Selection<?> type = getGeometryType(geometryData);

        Select select = Select.newInstance()
                .select(type, Function.of("count", geometryData.column("id")))
                .from(geometryData)
                .groupBy(type);

        if (scope != FeatureScope.ALL) {
            joinFeatures(scope, select, geometryData.column("feature_id"), Joins.LEFT_JOIN);
        }

        Map<GeometryType, Long> geometryCount = new EnumMap<>(GeometryType.class);
        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                GeometryType geometryType = GeometryType.fromDatabaseValue(rs.getInt(1));
                geometryCount.put(geometryType, rs.getLong(2));
            }
        }

        return geometryCount;
    }

    public Map<String, Long> getGeometryCountByLod(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getGeometryCountByLod(scope, connection);
        }
    }

    public Map<String, Long> getGeometryCountByLod(FeatureScope scope, Connection connection) throws SQLException {
        return getCountByLod("val_geometry_id", scope, connection);
    }

    public Pair<FeatureType, Long> getImplicitGeometryCount() throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getImplicitGeometryCount(connection);
        }
    }

    public Pair<FeatureType, Long> getImplicitGeometryCount(Connection connection) throws SQLException {
        Table implicitGeometry = Table.of(org.citydb.database.schema.Table.IMPLICIT_GEOMETRY.getName(), getSchema());

        Select select = Select.newInstance()
                .select(Function.of("count", implicitGeometry.column("id")))
                .from(implicitGeometry);

        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            FeatureType featureType = getSchemaMapping().getFeatureType(Name.of("ImplicitGeometry", Namespaces.CORE));
            return Pair.of(featureType, rs.next() ? rs.getLong(1) : 0);
        }
    }

    public Set<String> getLods(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getLods(scope, connection);
        }
    }

    public Set<String> getLods(FeatureScope scope, Connection connection) throws SQLException {
        Table property = Table.of(org.citydb.database.schema.Table.PROPERTY.getName(), getSchema());
        Column lod = property.column("val_lod");

        Select select = Select.newInstance()
                .distinct(true)
                .select(lod)
                .from(property)
                .where(lod.isNotNull());

        if (scope != FeatureScope.ALL) {
            joinFeatures(scope, select, property.column("feature_id"), Joins.INNER_JOIN);
        }

        Set<String> lods = new HashSet<>();
        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                lods.add(rs.getString(1));
            }
        }

        return lods;
    }

    public Map<String, Long> getAppearanceCountByTheme(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getAppearanceCountByTheme(scope, connection);
        }
    }

    public Map<String, Long> getAppearanceCountByTheme(FeatureScope scope, Connection connection) throws SQLException {
        Table appearance = Table.of(org.citydb.database.schema.Table.APPEARANCE.getName(), getSchema());
        Column theme = appearance.column("theme");

        Select select = Select.newInstance()
                .select(theme, Function.of("count", appearance.column("id")))
                .from(appearance)
                .groupBy(theme);

        if (scope != FeatureScope.ALL) {
            joinFeatures(scope, select, appearance.column("feature_id"), Joins.LEFT_JOIN);
        }

        Map<String, Long> appearanceCount = new HashMap<>();
        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                String name = rs.getString(1);
                appearanceCount.put(name != null ? name : NULL_THEME, rs.getLong(2));
            }
        }

        return appearanceCount;
    }

    public Set<String> getThemes(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getThemes(scope, connection);
        }
    }

    public Set<String> getThemes(FeatureScope scope, Connection connection) throws SQLException {
        Table appearance = Table.of(org.citydb.database.schema.Table.APPEARANCE.getName(), getSchema());

        Select select = Select.newInstance()
                .distinct(true)
                .select(appearance.column("theme"))
                .from(appearance);

        if (scope != FeatureScope.ALL) {
            joinFeatures(scope, select, appearance.column("feature_id"), Joins.LEFT_JOIN);
        }

        Set<String> themes = new HashSet<>();
        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                String theme = rs.getString(1);
                themes.add(theme != null ? theme : NULL_THEME);
            }
        }

        return themes;
    }

    public SurfaceDataInfo hasSurfaceData(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return hasSurfaceData(scope, connection);
        }
    }

    public SurfaceDataInfo hasSurfaceData(FeatureScope scope, Connection connection) throws SQLException {
        Table geometryData = Table.of(org.citydb.database.schema.Table.GEOMETRY_DATA.getName(), getSchema());
        Table surfaceDataMapping = Table.of(org.citydb.database.schema.Table.SURFACE_DATA_MAPPING.getName(),
                getSchema());

        Select template = Select.newInstance()
                .select(IntegerLiteral.of(1))
                .from(surfaceDataMapping)
                .join(geometryData).on(geometryData.column("id").eq(surfaceDataMapping.column("geometry_data_id")))
                .fetch(1);

        if (scope != FeatureScope.ALL) {
            joinFeatures(scope, template, geometryData.column("feature_id"), Joins.LEFT_JOIN);
        }

        Select select = Select.newInstance()
                .select(Case.newInstance()
                        .when(Exists.of(Select.of(template)
                                .where(surfaceDataMapping.column("material_mapping").isNotNull())))
                        .then(IntegerLiteral.of(1))
                        .orElse(IntegerLiteral.of(0)).as("material_mapping"))
                .select(Case.newInstance()
                        .when(Exists.of(Select.of(template)
                                .where(surfaceDataMapping.column("texture_mapping").isNotNull())))
                        .then(IntegerLiteral.of(1))
                        .orElse(IntegerLiteral.of(0)).as("texture_mapping"))
                .select(Case.newInstance()
                        .when(Exists.of(Select.of(template)
                                .where(surfaceDataMapping.column("georeferenced_texture_mapping").isNotNull())))
                        .then(IntegerLiteral.of(1))
                        .orElse(IntegerLiteral.of(0)).as("georeferenced_texture_mapping"));

        adapter.getSchemaAdapter().getDummyTable().ifPresent(select::from);

        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            return rs.next()
                    ? new SurfaceDataInfo(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3))
                    : new SurfaceDataInfo(false, false, false);
        }
    }

    public Map<FeatureType, Long> getSurfaceDataCount(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getSurfaceDataCount(scope, connection);
        }
    }

    public Map<FeatureType, Long> getSurfaceDataCount(FeatureScope scope, Connection connection) throws SQLException {
        Table surfaceData = Table.of(org.citydb.database.schema.Table.SURFACE_DATA.getName(), getSchema());
        Column objectClassId = surfaceData.column("objectclass_id");

        Select select = Select.newInstance()
                .select(objectClassId, Function.of("count", surfaceData.column("id")))
                .from(surfaceData)
                .groupBy(objectClassId);

        if (scope != FeatureScope.ALL) {
            Table mapping = Table.of(org.citydb.database.schema.Table.SURFACE_DATA_MAPPING.getName(), getSchema());
            Table geometryData = Table.of(org.citydb.database.schema.Table.GEOMETRY_DATA.getName(), getSchema());

            Select inner = Select.newInstance()
                    .select(mapping.column("surface_data_id"))
                    .from(mapping)
                    .join(geometryData).on(geometryData.column("id").eq(mapping.column("geometry_data_id")));

            joinFeatures(scope, inner, geometryData.column("feature_id"), Joins.LEFT_JOIN);
            select.where(surfaceData.column("id").in(inner));
        }

        Map<FeatureType, Long> surfaceDataCount = new IdentityHashMap<>();
        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            SchemaMapping schemaMapping = getSchemaMapping();
            while (rs.next()) {
                FeatureType featureType = schemaMapping.getFeatureType(rs.getInt(1));
                surfaceDataCount.put(featureType, rs.getLong(2));
            }
        }

        return surfaceDataCount;
    }

    public boolean hasGlobalAppearances() throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return hasGlobalAppearances(connection);
        }
    }

    public boolean hasGlobalAppearances(Connection connection) throws SQLException {
        Table appearance = Table.of(org.citydb.database.schema.Table.APPEARANCE.getName(), getSchema());

        Select select = Select.newInstance()
                .select(IntegerLiteral.of(1))
                .from(appearance)
                .where(appearance.column("feature_id").isNull()
                        .and(appearance.column("implicit_geometry_id").isNull()))
                .fetch(1);

        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            return rs.next();
        }
    }

    public Map<FeatureType, Map<String, Set<DataType>>> getGenericAttributes(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getGenericAttributes(scope, connection);
        }
    }

    public Map<FeatureType, Map<String, Set<DataType>>> getGenericAttributes(FeatureScope scope, Connection connection) throws SQLException {
        Map<FeatureType, Map<String, Set<DataType>>> genericAttributes = new IdentityHashMap<>();
        for (GenericAttributeInfo attribute : getGenericAttributeInfo(scopeJoin(scope, Set.of()), false,
                StatementOptions.defaults(), connection)) {
            genericAttributes.computeIfAbsent(attribute.featureType(), k -> new HashMap<>())
                    .computeIfAbsent(attribute.name(), k -> new HashSet<>())
                    .add(attribute.dataType());
        }

        return genericAttributes;
    }

    public List<GenericAttributeInfo> getGenericAttributeInfo(FeatureScope scope) throws SQLException {
        return getGenericAttributeInfo(scope, List.of());
    }

    public List<GenericAttributeInfo> getGenericAttributeInfo(FeatureScope scope, Connection connection) throws SQLException {
        return getGenericAttributeInfo(scope, List.of(), connection);
    }

    public List<GenericAttributeInfo> getGenericAttributeInfo(FeatureScope scope, Collection<FeatureType> featureTypes) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getGenericAttributeInfo(scope, featureTypes, connection);
        }
    }

    public List<GenericAttributeInfo> getGenericAttributeInfo(FeatureScope scope, Collection<FeatureType> featureTypes, Connection connection) throws SQLException {
        Set<Integer> objectClassIds = featureTypes.isEmpty() ?
                Set.of() :
                getSchemaMapping().getObjectClassIds(featureTypes);
        return !featureTypes.isEmpty() && objectClassIds.isEmpty() ?
                new ArrayList<>() :
                getGenericAttributeInfo(scopeJoin(scope, objectClassIds), true, StatementOptions.defaults(),
                        connection);
    }

    public List<GenericAttributeInfo> getGenericAttributeInfo(Table features, StatementOptions options, Connection connection) throws SQLException {
        return getGenericAttributeInfo((select, featureId) -> {
            select.join(Joins.inner(features, "id", Operators.EQUAL_TO, featureId));
            return features;
        }, true, options, connection);
    }

    private List<GenericAttributeInfo> getGenericAttributeInfo(FeatureJoin featureJoin, boolean includeSetMembers, StatementOptions options, Connection connection) throws SQLException {
        SchemaMapping schemaMapping = getSchemaMapping();
        int namespaceId = schemaMapping.getNamespaceByURI(Namespaces.GENERICS).getId();
        DataType setType = schemaMapping.getDataType(Name.of("GenericAttributeSet", Namespaces.GENERICS));
        List<GenericAttributeInfo> attributes = new ArrayList<>();

        StatementOptions statementOptions = StatementOptions.of(options).fetchSize(0);

        Select select = Select.newInstance();
        Table property = Table.of(org.citydb.database.schema.Table.PROPERTY.getName(), getSchema());
        Table feature = featureJoin.join(select, property.column("feature_id"));
        select.select(feature.column("objectclass_id"), property.column("name"), property.column("datatype_id"),
                        Function.of("count", WildcardColumn.newInstance()))
                .from(property)
                .where(property.column("namespace_id").eq(namespaceId),
                        property.column("parent_id").isNull())
                .groupBy(feature.column("objectclass_id"), property.column("name"), property.column("datatype_id"));

        boolean hasSets = false;
        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                statementOptions);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                FeatureType featureType = schemaMapping.getFeatureType(rs.getInt(1));
                String name = rs.getString(2);
                if (!isSchemaProperty(featureType, name)) {
                    DataType dataType = schemaMapping.getDataType(rs.getInt(3));
                    attributes.add(new GenericAttributeInfo(featureType, Optional.empty(), name, dataType,
                            rs.getLong(4)));
                    hasSets |= dataType == setType;
                }
            }
        }

        if (includeSetMembers && hasSets) {
            Select nested = Select.newInstance();
            Table member = Table.of(org.citydb.database.schema.Table.PROPERTY.getName(), getSchema());
            Table set = Table.of(org.citydb.database.schema.Table.PROPERTY.getName(), getSchema());
            nested.join(Joins.inner(set, "id", Operators.EQUAL_TO, member.column("parent_id")));
            Table memberFeature = featureJoin.join(nested, member.column("feature_id"));
            nested.select(memberFeature.column("objectclass_id"), set.column("name"), member.column("name"),
                            member.column("datatype_id"), Function.of("count", WildcardColumn.newInstance()))
                    .from(member)
                    .where(member.column("namespace_id").eq(namespaceId),
                            set.column("namespace_id").eq(namespaceId),
                            set.column("datatype_id").eq(setType.getId()),
                            set.column("parent_id").isNull())
                    .groupBy(memberFeature.column("objectclass_id"), set.column("name"), member.column("name"),
                            member.column("datatype_id"));

            try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(nested,
                    connection, statementOptions);
                 ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    attributes.add(new GenericAttributeInfo(schemaMapping.getFeatureType(rs.getInt(1)),
                            Optional.of(rs.getString(2)), rs.getString(3), schemaMapping.getDataType(rs.getInt(4)),
                            rs.getLong(5)));
                }
            }
        }

        return attributes;
    }

    private FeatureJoin scopeJoin(FeatureScope scope, Set<Integer> objectClassIds) {
        return (select, featureId) -> {
            Table feature = joinFeatures(scope, select, featureId, Joins.INNER_JOIN);
            if (!objectClassIds.isEmpty()) {
                select.where(Operators.in(feature.column("objectclass_id"), objectClassIds));
            }

            return feature;
        };
    }

    private boolean isSchemaProperty(FeatureType featureType, String name) {
        return Namespaces.GENERICS.equals(featureType.getName().getNamespace())
                && featureType.getDeclaredProperties().containsKey(Name.of(name, Namespaces.GENERICS));
    }

    public Pair<FeatureType, Long> getAddressCount(FeatureScope scope) throws SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getAddressCount(scope, connection);
        }
    }

    public Pair<FeatureType, Long> getAddressCount(FeatureScope scope, Connection connection) throws SQLException {
        Table address = Table.of(org.citydb.database.schema.Table.ADDRESS.getName(), getSchema());

        Select select = Select.newInstance()
                .select(Function.of("count", address.column("id")))
                .from(address);

        if (scope != FeatureScope.ALL) {
            Table property = Table.of(org.citydb.database.schema.Table.PROPERTY.getName(), getSchema());

            Select inner = Select.newInstance()
                    .select(property.column("val_address_id"))
                    .from(property);

            joinFeatures(scope, inner, property.column("feature_id"), Joins.INNER_JOIN);
            select.where(address.column("id").in(inner));
        }

        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            FeatureType featureType = getSchemaMapping().getFeatureType(Name.of("Address", Namespaces.CORE));
            return Pair.of(featureType, rs.next() ? rs.getLong(1) : 0);
        }
    }

    public DatabaseSize getDatabaseSize() throws DatabaseException, SQLException {
        try (Connection connection = adapter.getPool().getConnection(true)) {
            return getDatabaseSize(connection);
        }
    }

    private Map<String, Long> getCountByLod(String propertyColumn, FeatureScope scope, Connection connection) throws SQLException {
        Table property = Table.of(org.citydb.database.schema.Table.PROPERTY.getName(), getSchema());
        Column lod = property.column("val_lod");

        Select select = Select.newInstance()
                .select(lod, Function.of("count", property.column(propertyColumn)))
                .from(property)
                .where(lod.isNotNull())
                .groupBy(lod);

        if (scope != FeatureScope.ALL) {
            joinFeatures(scope, select, property.column("feature_id"), Joins.INNER_JOIN);
        }

        Map<String, Long> featureCount = new HashMap<>();
        try (PreparedStatement stmt = adapter.getSchemaAdapter().getSqlHelper().prepareStatement(select, connection,
                StatementOptions.defaults().fetchSize(0));
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                featureCount.put(rs.getString(1), rs.getLong(2));
            }
        }

        return featureCount;
    }

    private Table joinFeatures(FeatureScope scope, Select select, Column column, String joinType) {
        Table feature = Table.of(org.citydb.database.schema.Table.FEATURE.getName(), getSchema());
        Column terminationDate = feature.column("termination_date");

        select.join(Join.of(joinType, feature.column("id"), Operators.EQUAL_TO, column));

        switch (scope) {
            case ACTIVE -> select.where(terminationDate.isNull());
            case TERMINATED -> select.where(terminationDate.isNotNull());
        }

        return feature;
    }

    private SchemaMapping getSchemaMapping() {
        return adapter.getSchemaAdapter().getSchemaMapping();
    }

    private String getSchema() {
        return adapter.getConnectionDetails().getSchema();
    }

    @FunctionalInterface
    private interface FeatureJoin {
        Table join(Select select, Column featureId);
    }
}
