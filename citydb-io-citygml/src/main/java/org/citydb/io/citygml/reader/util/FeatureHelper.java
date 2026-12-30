/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader.util;

import org.citygml4j.core.model.core.AbstractPhysicalSpace;
import org.citygml4j.core.model.deprecated.bridge.DeprecatedPropertiesOfAbstractBridge;
import org.citygml4j.core.model.deprecated.bridge.DeprecatedPropertiesOfBridgeConstructiveElement;
import org.citygml4j.core.model.deprecated.building.DeprecatedPropertiesOfAbstractBuilding;
import org.citygml4j.core.model.deprecated.cityfurniture.DeprecatedPropertiesOfCityFurniture;
import org.citygml4j.core.model.deprecated.generics.DeprecatedPropertiesOfGenericOccupiedSpace;
import org.citygml4j.core.model.deprecated.tunnel.DeprecatedPropertiesOfAbstractTunnel;
import org.xmlobjects.gml.model.base.AbstractGML;
import org.xmlobjects.gml.model.geometry.GeometryProperty;
import org.xmlobjects.gml.util.id.DefaultIdCreator;

public class FeatureHelper {

    private FeatureHelper() {
    }

    public static String formatMessage(AbstractGML object, String message) {
        return getObjectSignature(object) + ": " + message;
    }

    public static String getObjectSignature(AbstractGML object) {
        return object.getClass().getSimpleName()
                + " '" + (object.getId() != null ? object.getId() : "unknown ID") + "'";
    }

    public static String getIdFromReference(String reference) {
        if (reference != null) {
            int index = reference.lastIndexOf("#");
            return index != -1 ? reference.substring(index + 1) : reference;
        } else {
            return null;
        }
    }

    public static boolean isTerrainIntersectionCurve(GeometryProperty<?> property) {
        return switch (property.getParent()) {
            case AbstractPhysicalSpace space -> property == space.getLod1TerrainIntersectionCurve()
                    || property == space.getLod2TerrainIntersectionCurve()
                    || property == space.getLod3TerrainIntersectionCurve();
            case DeprecatedPropertiesOfAbstractBridge properties ->
                    property == properties.getLod4TerrainIntersectionCurve();
            case DeprecatedPropertiesOfAbstractBuilding properties ->
                    property == properties.getLod4TerrainIntersectionCurve();
            case DeprecatedPropertiesOfAbstractTunnel properties ->
                    property == properties.getLod4TerrainIntersectionCurve();
            case DeprecatedPropertiesOfBridgeConstructiveElement properties ->
                    property == properties.getLod4TerrainIntersectionCurve();
            case DeprecatedPropertiesOfCityFurniture properties ->
                    property == properties.getLod4TerrainIntersectionCurve();
            case DeprecatedPropertiesOfGenericOccupiedSpace properties ->
                    property == properties.getLod0TerrainIntersectionCurve()
                            || property == properties.getLod4TerrainIntersectionCurve();
            case null, default -> false;
        };
    }

    public static String createId() {
        return DefaultIdCreator.getInstance().createId();
    }

    public static String getOrCreateId(AbstractGML object) {
        if (object.getId() == null) {
            object.setId(createId());
        }

        return object.getId();
    }
}
