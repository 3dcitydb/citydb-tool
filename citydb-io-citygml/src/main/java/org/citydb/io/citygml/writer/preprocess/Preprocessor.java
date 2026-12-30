/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.writer.preprocess;

import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.feature.Feature;
import org.citydb.model.feature.FeatureType;
import org.citydb.model.geometry.GeometryType;
import org.citydb.model.geometry.ImplicitGeometry;
import org.citydb.model.property.GeometryProperty;
import org.citydb.model.property.ImplicitGeometryProperty;
import org.citydb.model.walker.ModelWalker;

import java.util.HashMap;
import java.util.Map;

public class Preprocessor {
    private final Processor processor = new Processor();
    private final Map<String, ImplicitGeometry> implicitGeometries = new HashMap<>();

    private boolean checkForDeprecatedLod4Geometry;
    private boolean hasLod3Geometry;
    private boolean hasDeprecatedLod4Geometry;
    private boolean hasLod4TerrainIntersectionCurve;

    public Preprocessor checkForDeprecatedLod4Geometry(boolean checkForDeprecatedLod4Geometry) {
        this.checkForDeprecatedLod4Geometry = checkForDeprecatedLod4Geometry;
        return this;
    }

    public void process(Feature feature) {
        feature.accept(processor);
    }

    public boolean isUseLod4AsLod3() {
        return hasDeprecatedLod4Geometry
                || (hasLod4TerrainIntersectionCurve && !hasLod3Geometry);
    }

    public ImplicitGeometry lookupImplicitGeometry(String objectId) {
        return implicitGeometries.get(objectId);
    }

    public void clear() {
        hasLod3Geometry = false;
        hasDeprecatedLod4Geometry = false;
        hasLod4TerrainIntersectionCurve = false;
        implicitGeometries.clear();
    }

    private class Processor extends ModelWalker {
        @Override
        public void visit(GeometryProperty property) {
            checkLod(property.getName(), property.getLod().orElse(null), isSupported(property));
        }

        @Override
        public void visit(ImplicitGeometryProperty property) {
            checkLod(property.getName(), property.getLod().orElse(null), isSupported(property));
            property.getObject().ifPresent(implicitGeometry ->
                    implicitGeometries.put(implicitGeometry.getOrCreateObjectId(), implicitGeometry));
        }

        private void checkLod(Name name, String lod, boolean isSupported) {
            if (checkForDeprecatedLod4Geometry) {
                if ("3".equals(lod)) {
                    hasLod3Geometry = true;
                } else if ("4".equals(lod) && name.getNamespace().equals(Namespaces.DEPRECATED)) {
                    if (name.getLocalName().equals("lod4TerrainIntersectionCurve")) {
                        hasLod4TerrainIntersectionCurve = true;
                    } else if (isSupported) {
                        hasDeprecatedLod4Geometry = true;
                    }
                }
            }
        }

        private boolean isSupported(GeometryProperty property) {
            GeometryType type = property.getObject().getGeometryType();
            return type != GeometryType.POINT && type != GeometryType.MULTI_POINT;
        }

        private boolean isSupported(ImplicitGeometryProperty property) {
            Name featureType = property.getParent(Feature.class).getFeatureType();
            return !featureType.equals(FeatureType.DOOR_SURFACE.getName())
                    && !featureType.equals(FeatureType.WINDOW_SURFACE.getName());
        }
    }
}
