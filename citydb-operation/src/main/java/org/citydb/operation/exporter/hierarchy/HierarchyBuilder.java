/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter.hierarchy;

import org.citydb.database.schema.Column;
import org.citydb.database.schema.Value;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.feature.Feature;
import org.citydb.model.property.Attribute;
import org.citydb.model.property.DataType;
import org.citydb.model.property.ImplicitGeometryProperty;
import org.citydb.model.property.Property;
import org.citydb.model.property.PropertyDescriptor;
import org.citydb.model.property.RelationType;
import org.citydb.operation.exporter.ExportException;
import org.citydb.operation.exporter.ExportHelper;
import org.citydb.operation.exporter.address.AddressExporter;
import org.citydb.operation.exporter.appearance.AppearanceExporter;
import org.citydb.operation.exporter.feature.FeatureExporter;
import org.citydb.operation.exporter.geometry.GeometryExporter;
import org.citydb.operation.exporter.geometry.ImplicitGeometryExporter;
import org.citydb.operation.exporter.geometry.ImplicitGeometryReprojector;
import org.citydb.operation.exporter.options.AppearanceOptions;
import org.citydb.operation.exporter.property.PropertyExporter;
import org.citydb.operation.exporter.property.PropertyStub;
import org.citydb.operation.exporter.util.ImplicitGeometryRegistry;
import org.citydb.operation.exporter.util.LodFilter;
import org.citydb.operation.exporter.util.PropertyFilter;
import org.citydb.operation.exporter.util.PropertyProjection;
import org.citydb.operation.exporter.util.TableHelper;
import org.citydb.operation.exporter.util.ValidityFilter;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

public class HierarchyBuilder {
    private static final Set<Name> TERRAIN_INTERSECTION_CURVES = Set.of(
            Name.of("lod0TerrainIntersectionCurve", Namespaces.DEPRECATED),
            Name.of("lod1TerrainIntersectionCurve", Namespaces.CORE),
            Name.of("lod2TerrainIntersectionCurve", Namespaces.CORE),
            Name.of("lod3TerrainIntersectionCurve", Namespaces.CORE),
            Name.of("lod4TerrainIntersectionCurve", Namespaces.DEPRECATED));

    private final long rootId;
    private final ExportHelper helper;
    private final ImplicitGeometryRegistry implicitGeometryRegistry;
    private final ValidityFilter validityFilter;
    private final LodFilter lodFilter;
    private final PropertyFilter propertyFilter;
    private final TableHelper tableHelper;
    private final PropertyBuilder propertyBuilder;
    private final Hierarchy hierarchy = new Hierarchy();
    private final Map<Long, List<PropertyStub>> propertyStubs = new HashMap<>();
    private final boolean exportAppearances;

    private HierarchyBuilder(long rootId, ExportHelper helper) {
        this.rootId = rootId;
        this.helper = helper;

        implicitGeometryRegistry = helper.getImplicitGeometryRegistry();
        validityFilter = helper.getValidityFilter();
        lodFilter = helper.getLodFilter();
        propertyFilter = helper.getPropertyFilter();
        tableHelper = helper.getTableHelper();
        propertyBuilder = new PropertyBuilder(helper);
        exportAppearances = helper.getOptions().getAppearanceOptions()
                .orElseGet(AppearanceOptions::new)
                .isExportAppearances();
    }

    public static HierarchyBuilder newInstance(long rootId, ExportHelper helper) {
        return new HierarchyBuilder(rootId, helper);
    }

    public HierarchyBuilder initialize(ResultSet rs) throws ExportException, SQLException {
        loadFeatures(rs);
        if (hierarchy.getFeature(rootId) != null) {
            if (lodFilter.requiresAvailableLods()) {
                setAvailableLods();
            }

            loadResources();
        }

        return this;
    }

    private void loadFeatures(ResultSet rs) throws ExportException, SQLException {
        Set<Long> propertyIds = new HashSet<>();
        Set<Long> featureIds = new HashSet<>();
        Map<Long, Integer> referees = new HashMap<>();
        Map<Long, Integer> containers = new HashMap<>();

        while (rs.next()) {
            if (!propertyIds.add(rs.getLong("id"))) {
                continue;
            }

            long parentFeatureId = rs.getLong("feature_id");
            if (rs.wasNull()) {
                continue;
            }

            long featureId = rs.getLong("val_feature_id");
            if (!rs.wasNull()) {
                featureIds.add(featureId);
            }

            PropertyStub propertyStub = tableHelper.getOrCreateExporter(PropertyExporter.class)
                    .doExport(parentFeatureId, rs);
            if (propertyStub != null) {
                propertyStubs.computeIfAbsent(parentFeatureId, v -> new ArrayList<>()).add(propertyStub);
                if (propertyStub.getDataType() == DataType.FEATURE_PROPERTY) {
                    referees.merge(featureId, 1, Integer::sum);
                    if (propertyStub.getRelationType() == RelationType.CONTAINS) {
                        containers.merge(featureId, 1, Integer::sum);
                    }
                }
            }
        }

        if (!featureIds.isEmpty()) {
            Set<Long> removedFeatureIds = new HashSet<>();
            Map<Long, Feature> features = tableHelper.getOrCreateExporter(FeatureExporter.class).doExport(featureIds);
            Feature root = features.get(rootId);

            for (Map.Entry<Long, Feature> entry : features.entrySet()) {
                long featureId = entry.getKey();
                Feature feature = entry.getValue();
                if (!removedFeatureIds.contains(featureId)) {
                    if (featureId != rootId && !validityFilter.filter(feature, root)) {
                        removeFeature(featureId, removedFeatureIds, referees, containers);
                    } else {
                        hierarchy.addFeature(featureId, feature);
                    }
                }
            }

            if (propertyFilter.isEnabled()) {
                removeExcludedProperties(removedFeatureIds, referees, containers);
            }

            if (!removedFeatureIds.isEmpty()) {
                hierarchy.getFeatures().keySet().removeAll(removedFeatureIds);
            }
        }
    }

    private void removeExcludedProperties(Set<Long> removedFeatureIds, Map<Long, Integer> referees,
                                          Map<Long, Integer> containers) {
        for (Map.Entry<Long, Feature> entry : hierarchy.getFeatures().entrySet()) {
            long featureId = entry.getKey();
            if (propertyFilter.isRootOnly() && featureId != rootId) {
                continue;
            }

            List<PropertyStub> propertyStubs = !removedFeatureIds.contains(featureId)
                    ? this.propertyStubs.get(featureId)
                    : null;
            if (propertyStubs == null) {
                continue;
            }

            Name featureType = entry.getValue().getFeatureType();
            Set<Long> removedPropertyIds = new HashSet<>();
            Map<Long, List<PropertyStub>> children = new HashMap<>();
            for (PropertyStub propertyStub : propertyStubs) {
                long parentId = propertyStub.getDescriptor().getParentId();
                if (parentId != 0) {
                    children.computeIfAbsent(parentId, v -> new ArrayList<>()).add(propertyStub);
                }
            }

            for (PropertyStub propertyStub : propertyStubs) {
                if (propertyStub.getDescriptor().getParentId() == 0) {
                    applyFilter(propertyStub, featureType, List.of(), children, removedPropertyIds);
                }
            }

            if (removedPropertyIds.isEmpty()) {
                continue;
            }

            Deque<Long> parentIds = new ArrayDeque<>(removedPropertyIds);
            while (!parentIds.isEmpty()) {
                for (PropertyStub child : children.getOrDefault(parentIds.pop(), List.of())) {
                    long childId = child.getDescriptor().getId();
                    if (removedPropertyIds.add(childId)) {
                        parentIds.push(childId);
                    }
                }
            }

            Iterator<PropertyStub> iterator = propertyStubs.iterator();
            while (iterator.hasNext()) {
                PropertyStub propertyStub = iterator.next();
                if (removedPropertyIds.contains(propertyStub.getDescriptor().getId())) {
                    iterator.remove();
                    propertyFilter.removed(propertyStub);
                    if (propertyStub.getDataType() == DataType.FEATURE_PROPERTY) {
                        release(propertyStub, removedFeatureIds, referees, containers);
                    }
                }
            }
        }
    }

    private boolean applyFilter(PropertyStub propertyStub, Name featureType, List<Name> parentPath,
                                Map<Long, List<PropertyStub>> children, Set<Long> removedPropertyIds) {
        List<Name> path = new ArrayList<>(parentPath);
        path.add(propertyStub.getName());

        PropertyProjection.Decision decision = propertyFilter.getDecision(featureType, path);
        boolean keep = switch (decision) {
            case KEEP -> true;
            case EXCLUDE -> false;
            case KEEP_MEMBERS, EXCLUDE_MEMBERS -> {
                boolean hasMembers = removeExcludedValues(propertyStub, featureType, path);
                for (PropertyStub child : children.getOrDefault(propertyStub.getDescriptor().getId(), List.of())) {
                    hasMembers |= applyFilter(child, featureType, path, children, removedPropertyIds);
                }

                yield hasMembers
                        || propertyStub.getAddressId() != null
                        || (decision == PropertyProjection.Decision.EXCLUDE_MEMBERS && propertyStub.hasValue());
            }
        };

        if (!keep) {
            removedPropertyIds.add(propertyStub.getDescriptor().getId());
        }

        return keep;
    }

    private boolean removeExcludedValues(PropertyStub propertyStub, Name featureType, List<Name> path) {
        if (propertyStub.getDataType() == null) {
            return false;
        }

        boolean hasValues = false;
        for (org.citydb.database.schema.Property member : helper.getSchemaMapping()
                .getDataType(propertyStub.getDataType().getName())
                .getProperties().values()) {
            String column = member.getJoin().isEmpty() ? getValueColumn(member) : null;
            if (column != null && propertyStub.hasValue(column)) {
                List<Name> memberPath = new ArrayList<>(path);
                memberPath.add(member.getName());
                if (propertyFilter.getDecision(featureType, memberPath) == PropertyProjection.Decision.EXCLUDE) {
                    propertyStub.removeValue(column);
                } else {
                    hasValues = true;
                }
            }
        }

        return hasValues;
    }

    private String getValueColumn(org.citydb.database.schema.Property property) {
        return property.getValue()
                .or(() -> property.getType().flatMap(org.citydb.database.schema.DataType::getValue))
                .flatMap(Value::getColumn)
                .map(Column::getName)
                .orElse(null);
    }

    private void loadResources() throws ExportException, SQLException {
        Set<Long> geometryIds = new HashSet<>();
        Set<Long> addressIds = new HashSet<>();
        Set<Long> appearanceIds = new HashSet<>();
        Set<Long> implicitGeometryIds = new HashSet<>();

        for (Map.Entry<Long, List<PropertyStub>> entry : this.propertyStubs.entrySet()) {
            Iterator<PropertyStub> iterator = entry.getValue().iterator();
            while (iterator.hasNext()) {
                PropertyStub propertyStub = iterator.next();
                if (propertyStub.getGeometryId() != null) {
                    if (lodFilter.filter(propertyStub.getLod())) {
                        geometryIds.add(propertyStub.getGeometryId());
                    } else {
                        iterator.remove();
                        lodFilter.removedFrom(hierarchy.getFeature(entry.getKey()));
                    }
                }

                if (propertyStub.getAddressId() != null) {
                    addressIds.add(propertyStub.getAddressId());
                }

                if (exportAppearances && propertyStub.getAppearanceId() != null) {
                    appearanceIds.add(propertyStub.getAppearanceId());
                }

                if (propertyStub.getImplicitGeometryId() != null) {
                    if (lodFilter.filter(propertyStub.getLod())) {
                        implicitGeometryIds.add(propertyStub.getImplicitGeometryId());
                    } else {
                        iterator.remove();
                        lodFilter.removedFrom(hierarchy.getFeature(entry.getKey()));
                    }
                }
            }
        }

        if (!geometryIds.isEmpty()) {
            tableHelper.getOrCreateExporter(GeometryExporter.class)
                    .doExport(geometryIds, false)
                    .forEach(hierarchy::addGeometry);
        }

        if (!addressIds.isEmpty()) {
            tableHelper.getOrCreateExporter(AddressExporter.class)
                    .doExport(addressIds)
                    .forEach(hierarchy::addAddress);
        }

        Set<Long> implicitGeometryIdsToExport = implicitGeometryRegistry.claim(implicitGeometryIds);
        try {
            if (exportAppearances) {
                tableHelper.getOrCreateExporter(AppearanceExporter.class)
                        .doExport(appearanceIds, implicitGeometryIdsToExport)
                        .forEach(hierarchy::addAppearance);
            }

            if (!implicitGeometryIdsToExport.isEmpty()) {
                implicitGeometryRegistry.resolve(implicitGeometryIdsToExport, ids ->
                                tableHelper.getOrCreateExporter(ImplicitGeometryExporter.class)
                                        .doExport(ids, hierarchy.getImplicitGeometryAppearances()))
                        .forEach(hierarchy::addImplicitGeometry);
            }
        } catch (Exception e) {
            implicitGeometryRegistry.fail(implicitGeometryIdsToExport, e);
            throw e;
        }
    }

    public Hierarchy build() throws ExportException, SQLException {
        Feature root = hierarchy.getFeature(rootId);
        if (root != null) {
            helper.lookupAndPut(root);

            for (List<PropertyStub> propertyStubs : this.propertyStubs.values()) {
                Iterator<PropertyStub> iterator = propertyStubs.iterator();
                while (iterator.hasNext()) {
                    PropertyStub propertyStub = iterator.next();
                    hierarchy.addProperty(propertyStub.getDescriptor().getId(),
                            propertyBuilder.build(propertyStub, hierarchy));
                    iterator.remove();
                }
            }

            if (helper.isReprojectImplicitGeometries()) {
                reprojectImplicitGeometries();
            }

            for (Property<?> property : hierarchy.getProperties().values()) {
                long parentId = property.getDescriptor().map(PropertyDescriptor::getParentId).orElse(0L);
                if (parentId != 0) {
                    Attribute attribute = hierarchy.getProperty(parentId, Attribute.class);
                    if (attribute != null) {
                        attribute.addProperty(property);
                    }
                } else {
                    long featureId = property.getDescriptor().map(PropertyDescriptor::getFeatureId).orElse(0L);
                    Feature feature = hierarchy.getFeature(featureId);
                    if (feature != null) {
                        feature.addProperty(property);
                    }
                }
            }
        }

        return hierarchy;
    }

    private void reprojectImplicitGeometries() throws ExportException, SQLException {
        List<ImplicitGeometryProperty> properties = hierarchy.getProperties().values().stream()
                .filter(ImplicitGeometryProperty.class::isInstance)
                .map(ImplicitGeometryProperty.class::cast)
                .toList();
        if (!properties.isEmpty()) {
            tableHelper.getOrCreateExporter(ImplicitGeometryReprojector.class).reproject(properties);
        }
    }

    private void removeFeature(long featureId, Set<Long> removedFeatureIds, Map<Long, Integer> referees,
                               Map<Long, Integer> containers) {
        removedFeatureIds.add(featureId);
        List<PropertyStub> propertyStubs = this.propertyStubs.remove(featureId);
        if (propertyStubs != null) {
            for (PropertyStub propertyStub : propertyStubs) {
                if (propertyStub.getDataType() == DataType.FEATURE_PROPERTY) {
                    release(propertyStub, removedFeatureIds, referees, containers);
                }
            }
        }
    }

    private void release(PropertyStub propertyStub, Set<Long> removedFeatureIds, Map<Long, Integer> referees,
                         Map<Long, Integer> containers) {
        long featureId = propertyStub.getFeatureId();
        boolean unreferenced = referees.merge(featureId, -1, Integer::sum) == 0;
        boolean uncontained = propertyStub.getRelationType() == RelationType.CONTAINS
                && containers.merge(featureId, -1, Integer::sum) == 0;
        if ((unreferenced || uncontained)
                && featureId != rootId
                && !removedFeatureIds.contains(featureId)) {
            removeFeature(featureId, removedFeatureIds, referees, containers);
        }
    }

    private void setAvailableLods() {
        Set<String> lods = new HashSet<>();
        Set<String> terrainIntersectionLods = new HashSet<>();
        for (List<PropertyStub> propertyStubs : this.propertyStubs.values()) {
            for (PropertyStub propertyStub : propertyStubs) {
                if (propertyStub.getGeometryId() != null || propertyStub.getImplicitGeometryId() != null) {
                    String lod = propertyStub.getLod();
                    if (lod != null) {
                        if (TERRAIN_INTERSECTION_CURVES.contains(propertyStub.getName())) {
                            terrainIntersectionLods.add(lod);
                        } else {
                            lods.add(lod);
                        }
                    }
                }
            }
        }

        lodFilter.setAvailableLods(lods, terrainIntersectionLods);
    }
}
