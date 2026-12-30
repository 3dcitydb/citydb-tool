/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader.preprocess;

import org.citydb.io.citygml.reader.options.EmptyFeatureMode;
import org.citydb.io.citygml.reader.options.LodOptions;
import org.citydb.io.citygml.reader.util.FeatureHelper;
import org.citygml4j.core.model.cityobjectgroup.CityObjectGroup;
import org.citygml4j.core.model.common.GeometryInfo;
import org.citygml4j.core.model.core.AbstractFeature;
import org.citygml4j.core.visitor.ObjectWalker;
import org.xmlobjects.gml.model.GMLObject;
import org.xmlobjects.gml.model.base.AbstractProperty;
import org.xmlobjects.gml.model.feature.FeatureProperty;
import org.xmlobjects.gml.model.geometry.Envelope;
import org.xmlobjects.model.Child;

import java.util.*;

public class LodFilter {
    private final boolean[] lods = {false, false, false, false, false};

    private Mode mode = Mode.KEEP;
    private boolean updateExtents;
    private CityObjectGroupRemover groupRemover;
    private EmptyFeatureMode emptyFeatures = EmptyFeatureMode.REMOVE;

    public enum Mode {
        KEEP,
        REMOVE,
        MINIMUM,
        MAXIMUM;

        @Override
        public String toString() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    static LodFilter of(LodOptions options) {
        if (options == null) {
            return null;
        }

        Mode mode = switch (options.getMode()) {
            case KEEP -> Mode.KEEP;
            case REMOVE -> Mode.REMOVE;
            case MINIMUM -> Mode.MINIMUM;
            case MAXIMUM -> Mode.MAXIMUM;
        };

        int[] lods;
        if (options.hasLods()) {
            lods = options.getLods().stream().mapToInt(Integer::intValue).toArray();
        } else if (mode == Mode.MINIMUM || mode == Mode.MAXIMUM) {
            lods = new int[]{0, 1, 2, 3, 4};
        } else {
            return null;
        }

        return new LodFilter()
                .withLods(lods)
                .setMode(mode)
                .emptyFeatures(options.getEmptyFeatures())
                .updateExtents(options.isUpdateExtents());
    }

    LodFilter withLods(int... lods) {
        Arrays.fill(this.lods, false);
        for (int lod : lods) {
            if (lod >= 0 && lod < this.lods.length) {
                this.lods[lod] = true;
            }
        }

        return this;
    }

    LodFilter setMode(Mode mode) {
        this.mode = mode != null ? mode : Mode.KEEP;
        return this;
    }

    LodFilter updateExtents(boolean updateExtents) {
        this.updateExtents = updateExtents;
        return this;
    }

    LodFilter withCityObjectGroupRemover(CityObjectGroupRemover groupRemover) {
        this.groupRemover = groupRemover;
        return this;
    }

    LodFilter emptyFeatures(EmptyFeatureMode emptyFeatures) {
        this.emptyFeatures = emptyFeatures != null ? emptyFeatures : EmptyFeatureMode.REMOVE;
        return this;
    }

    boolean filter(AbstractFeature feature) {
        return filter(feature, emptyFeatures);
    }

    private boolean filter(AbstractFeature feature, EmptyFeatureMode emptyFeatures) {
        GeometryInfo geometryInfo = feature.getGeometryInfo(true);
        boolean[] filter = createLodFilter(geometryInfo);

        List<AbstractProperty<?>> geometries = new ArrayList<>();
        for (int lod = 0; lod < filter.length; lod++) {
            if (filter[lod] ^ mode != Mode.REMOVE) {
                geometries.addAll(geometryInfo.getGeometries(lod));
                geometries.addAll(geometryInfo.getImplicitGeometries(lod));
            }
        }

        boolean remove = false;
        if (!geometries.isEmpty()) {
            FeatureInfo featureInfo = new FeatureInfo();
            Set<String> removedFeatureIds = new HashSet<>();

            removeGeometries(geometries, featureInfo, emptyFeatures == EmptyFeatureMode.KEEP);
            remove = removeEmptyFeatures(feature, true, featureInfo, emptyFeatures, removedFeatureIds);
            removeAppearances(geometries, remove, feature);
            removeFeatureProperties(removedFeatureIds, remove, feature);

            if (!remove && updateExtents) {
                feature.accept(new ExtentUpdater());
            }
        }

        return !remove;
    }

    public void postprocess() {
        if (groupRemover != null && groupRemover.hasCityObjectGroups()) {
            for (CityObjectGroup group : groupRemover.getCityObjectGroups()) {
                if (!filter(group, EmptyFeatureMode.KEEP)) {
                    group.setGroupMembers(null);
                }
            }

            groupRemover.postprocess();
        }
    }

    private void removeGeometries(List<AbstractProperty<?>> geometries, FeatureInfo featureInfo, boolean keepEmptyObjects) {
        for (AbstractProperty<?> geometry : geometries) {
            Child child = geometry.getParent();
            if (child instanceof GMLObject parent) {
                parent.unsetProperty(geometry, true);
            }

            if (!keepEmptyObjects) {
                featureInfo.add(child instanceof AbstractFeature feature
                        ? feature
                        : geometry.getParent(AbstractFeature.class));
            }
        }
    }

    private boolean removeEmptyFeatures(AbstractFeature feature, boolean isTopLevel, FeatureInfo featureInfo, EmptyFeatureMode emptyFeatures, Set<String> removedFeatureIds) {
        boolean empty = true;
        for (AbstractFeature child : featureInfo.getChildren(feature)) {
            if (!removeEmptyFeatures(child, false, featureInfo, emptyFeatures, removedFeatureIds)) {
                empty = false;
            }
        }

        if (empty && emptyFeatures != EmptyFeatureMode.KEEP
                && !(isTopLevel && emptyFeatures == EmptyFeatureMode.KEEP_TOP_LEVEL)) {
            GeometryInfo geometryInfo = feature.getGeometryInfo(true);
            if (!geometryInfo.hasLodGeometries() && !geometryInfo.hasLodImplicitGeometries()) {
                if (feature.getParent() != null && feature.getParent().getParent() instanceof GMLObject parent) {
                    parent.unsetProperty(feature.getParent(), true);
                }

                if (groupRemover != null) {
                    groupRemover.removeMembers(feature);
                }

                if (feature.getId() != null) {
                    removedFeatureIds.add(feature.getId());
                }

                return true;
            }
        }

        return false;
    }

    private void removeAppearances(List<AbstractProperty<?>> geometries, boolean remove, AbstractFeature root) {
        if (!remove) {
            AppearanceRemover appearanceRemover = new AppearanceRemover(root);
            geometries.forEach(appearanceRemover::removeTarget);
            appearanceRemover.postprocess();
        }
    }

    private void removeFeatureProperties(Set<String> removedIds, boolean remove, AbstractFeature root) {
        if (!remove && !removedIds.isEmpty()) {
            root.accept(new ObjectWalker() {
                @Override
                public void visit(FeatureProperty<?> property) {
                    if (property.getHref() != null
                            && removedIds.contains(FeatureHelper.getIdFromReference(property.getHref()))) {
                        Child child = property.getParent();
                        if (child instanceof GMLObject parent) {
                            parent.unsetProperty(property, true);
                        }
                    }

                    super.visit(property);
                }
            });
        }
    }

    private boolean[] createLodFilter(GeometryInfo geometryInfo) {
        if (mode == Mode.KEEP || mode == Mode.REMOVE) {
            return lods;
        } else {
            List<Integer> availableLods = geometryInfo.getLods().stream()
                    .filter(lod -> lod >= 0 && lod < this.lods.length && this.lods[lod])
                    .toList();
            List<Integer> candidates = availableLods.stream()
                    .filter(lod -> !hasOnlyTerrainIntersectionCurves(geometryInfo, lod))
                    .toList();

            boolean[] lods = new boolean[this.lods.length];
            (candidates.isEmpty() ? availableLods : candidates).stream()
                    .min(mode == Mode.MINIMUM ? Comparator.naturalOrder() : Comparator.reverseOrder())
                    .ifPresent(lod -> lods[lod] = true);

            return lods;
        }
    }

    private boolean hasOnlyTerrainIntersectionCurves(GeometryInfo geometryInfo, int lod) {
        return !geometryInfo.hasImplicitGeometries(lod)
                && geometryInfo.getGeometries(lod).stream().allMatch(FeatureHelper::isTerrainIntersectionCurve);
    }

    private static class ExtentUpdater extends ObjectWalker {

        @Override
        public void visit(AbstractFeature feature) {
            if (feature.getBoundedBy() != null && feature.getBoundedBy().isSetEnvelope()) {
                Envelope envelope = feature.computeEnvelope();
                if (!envelope.isEmpty()) {
                    feature.getBoundedBy().getEnvelope().setLowerCorner(envelope.getLowerCorner());
                    feature.getBoundedBy().getEnvelope().setUpperCorner(envelope.getUpperCorner());
                } else {
                    feature.setBoundedBy(null);
                }
            }

            super.visit(feature);
        }
    }

    private static class FeatureInfo {
        private final Map<AbstractFeature, Set<AbstractFeature>> tree = new IdentityHashMap<>();

        void add(AbstractFeature feature) {
            AbstractFeature parent = feature;
            while ((parent = parent.getParent(AbstractFeature.class)) != null) {
                if (tree.computeIfAbsent(parent, k -> Collections.newSetFromMap(new IdentityHashMap<>()))
                        .add(feature)) {
                    feature = parent;
                } else {
                    return;
                }
            }
        }

        Set<AbstractFeature> getChildren(AbstractFeature feature) {
            return tree.getOrDefault(feature, Collections.emptySet());
        }
    }
}
