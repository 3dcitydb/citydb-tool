/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.schema;

import org.citydb.core.json.Json;
import org.citydb.util.schema.PropertyDescription.Multiplicity;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

public class SchemaJsonBuilder {

    protected SchemaJsonBuilder() {
    }

    public static SchemaJsonBuilder newInstance() {
        return new SchemaJsonBuilder();
    }

    public ObjectNode build(DatabaseDescription database, List<TypeDescription> types) {
        ObjectNode object = Json.objectNode();
        object.putObject("database")
                .put("name", database.name())
                .put("version", database.version().toString());
        ArrayNode array = object.putArray("types");
        types.forEach(type -> array.add(build(type)));
        return object;
    }

    public ObjectNode build(TypeDescription type) {
        ObjectNode object = Json.objectNode()
                .put("name", type.name())
                .put("kind", type.kind() == TypeDescription.Kind.FEATURE_TYPE ? "featureType" : "dataType");
        type.objectClassId().ifPresent(objectClassId -> object.put("objectClassId", objectClassId));
        type.description().ifPresent(description -> object.put("description", description));
        object.put("abstract", type.isAbstract());
        if (type.kind() == TypeDescription.Kind.FEATURE_TYPE) {
            object.put("topLevel", type.isTopLevel());
        }

        type.valueType().ifPresent(valueType -> object.put("valueType", valueType.getIdentifier()));
        type.arrayType().ifPresent(arrayType -> object.put("arrayType", arrayType.getIdentifier()));
        type.valueProperty().ifPresent(valueProperty -> object.put("valueProperty", valueProperty));
        type.superType().ifPresent(superType -> object.put("superType", superType));
        if (!type.subTypes().isEmpty()) {
            object.set("subTypes", Json.arrayOf(type.subTypes()));
        }

        List<PropertyDescription> properties = type.properties().stream()
                .filter(property -> property.declaredIn().equals(type.name()))
                .toList();
        if (!properties.isEmpty()) {
            object.set("properties", buildProperties(properties));
        }

        return object;
    }

    private ArrayNode buildProperties(List<PropertyDescription> properties) {
        ArrayNode array = Json.arrayNode();
        properties.forEach(property -> array.add(buildProperty(property)));
        return array;
    }

    private ObjectNode buildProperty(PropertyDescription property) {
        ObjectNode object = Json.objectNode()
                .put("name", property.name());
        property.description().ifPresent(description -> object.put("description", description));
        property.type().ifPresent(type -> object.put("type", type));
        property.target().ifPresent(target -> object.put("target", target));
        property.relationType().ifPresent(relationType -> object.put("relationType", relationType.getName()));
        property.valueType().ifPresent(valueType -> object.put("valueType", valueType.getIdentifier()));
        property.arrayType().ifPresent(arrayType -> object.put("arrayType", arrayType.getIdentifier()));
        property.multiplicity().ifPresent(multiplicity -> putMultiplicity(object, multiplicity));
        if (!property.properties().isEmpty()) {
            object.set("properties", buildProperties(property.properties()));
        }

        return object;
    }

    private void putMultiplicity(ObjectNode object, Multiplicity multiplicity) {
        object.put("minOccurs", multiplicity.minOccurs());
        if (multiplicity.isUnbounded()) {
            object.put("maxOccurs", "unbounded");
        } else {
            object.put("maxOccurs", multiplicity.maxOccurs());
        }
    }
}
