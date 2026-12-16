/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.schema;

import org.citydb.database.schema.GeometryType;
import org.citydb.database.schema.SimpleType;
import org.citydb.util.schema.PropertyDescription.Multiplicity;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class SchemaTextBuilder {
    private static final String INDENT = "  ";
    private static final String COLUMN_SEPARATOR = "  ";

    private boolean withDescriptions;

    protected SchemaTextBuilder() {
    }

    public static SchemaTextBuilder newInstance() {
        return new SchemaTextBuilder();
    }

    public SchemaTextBuilder withDescriptions(boolean withDescriptions) {
        this.withDescriptions = withDescriptions;
        return this;
    }

    public void buildOverview(List<TypeDescription> types, Consumer<String> consumer) {
        buildOverview("Top-level feature types", TypeDescription::isTopLevel, types, consumer);
        buildOverview("Feature types", type -> type.kind() == TypeDescription.Kind.FEATURE_TYPE, types, consumer);
        buildOverview("Data types", type -> type.kind() == TypeDescription.Kind.DATA_TYPE, types, consumer);
    }

    public void build(List<TypeDescription> types, Consumer<String> consumer) {
        types.forEach(type -> build(type, consumer));
    }

    public void build(TypeDescription type, Consumer<String> consumer) {
        consumer.accept(getTitle(type.name() + " (" + getKind(type) + ")"));
        type.description().ifPresent(description -> consumer.accept("Description: " + description));
        consumer.accept("Supertype: " + type.superType().orElse("none"));
        consumer.accept("Subtypes: " + (type.subTypes().isEmpty() ? "none" : String.join(", ", type.subTypes())));
        type.valueType().or(type::arrayType).ifPresent(valueType -> consumer.accept("Value type: " + valueType +
                type.valueProperty().map(property -> " (from " + property + ")").orElse("")));

        List<PropertyDescription> attributes = new ArrayList<>();
        List<PropertyDescription> geometries = new ArrayList<>();
        List<PropertyDescription> relatedObjects = new ArrayList<>();
        for (PropertyDescription property : type.properties()) {
            if (property.target().isEmpty()) {
                attributes.add(property);
            } else if (isGeometry(property)) {
                geometries.add(property);
            } else {
                relatedObjects.add(property);
            }
        }

        int nameWidth = getNameWidth(type.properties(), INDENT);
        int multiplicityWidth = getMultiplicityWidth(type.properties());
        buildGroup("Attributes", attributes, nameWidth, multiplicityWidth, consumer);
        buildGroup("Geometries", geometries, nameWidth, multiplicityWidth, consumer);
        buildGroup("Related objects", relatedObjects, nameWidth, multiplicityWidth, consumer);
    }

    private void buildOverview(String title, Predicate<TypeDescription> filter, List<TypeDescription> types,
                               Consumer<String> consumer) {
        List<TypeDescription> candidates = types.stream()
                .filter(filter)
                .toList();
        if (!candidates.isEmpty()) {
            consumer.accept(getTitle(title));
            candidates.forEach(type -> consumer.accept(type.name()));
        }
    }

    private void buildGroup(String title, List<PropertyDescription> properties, int nameWidth, int multiplicityWidth,
                            Consumer<String> consumer) {
        if (!properties.isEmpty()) {
            consumer.accept(title + ":");
            buildProperties(properties, INDENT, nameWidth, multiplicityWidth, consumer);
        }
    }

    private void buildProperties(List<PropertyDescription> properties, String indent, int nameWidth,
                                 int multiplicityWidth, Consumer<String> consumer) {
        for (PropertyDescription property : properties) {
            String line = pad(indent + property.name(), nameWidth) + COLUMN_SEPARATOR;
            if (multiplicityWidth > 0) {
                line += pad(getMultiplicity(property), multiplicityWidth) + COLUMN_SEPARATOR;
            }

            consumer.accept((line + getType(property)).stripTrailing());
            if (withDescriptions) {
                property.description().ifPresent(description -> consumer.accept(indent + INDENT + INDENT + description));
            }

            buildProperties(property.properties(), indent + INDENT, nameWidth, multiplicityWidth, consumer);
        }
    }

    private int getNameWidth(List<PropertyDescription> properties, String indent) {
        return properties.stream()
                .mapToInt(property -> Math.max(indent.length() + property.name().length(),
                        getNameWidth(property.properties(), indent + INDENT)))
                .max().orElse(0);
    }

    private int getMultiplicityWidth(List<PropertyDescription> properties) {
        return properties.stream()
                .mapToInt(property -> Math.max(getMultiplicity(property).length(),
                        getMultiplicityWidth(property.properties())))
                .max().orElse(0);
    }

    private String getTitle(String title) {
        return "=== " + title + " ===";
    }

    private String getKind(TypeDescription type) {
        String kind = type.kind() == TypeDescription.Kind.FEATURE_TYPE ? "feature type" : "data type";
        return (type.isAbstract() ? "abstract " : "") + (type.isTopLevel() ? "top-level " : "") + kind;
    }

    private String getMultiplicity(PropertyDescription property) {
        return property.multiplicity()
                .map(multiplicity -> multiplicity.minOccurs() + ".." + getMaxOccurs(multiplicity))
                .orElse("");
    }

    private String getMaxOccurs(Multiplicity multiplicity) {
        return multiplicity.isUnbounded() ? "*" : String.valueOf(multiplicity.maxOccurs());
    }

    private String getType(PropertyDescription property) {
        if (property.target().isPresent()) {
            return isGeometry(property)
                    ? property.target().get()
                    : "-> " + property.target().get() + property.relationType()
                    .map(relationType -> " (" + relationType.getName() + ")")
                    .orElse("");
        }

        Optional<String> valueType = property.valueType().or(property::arrayType).map(SimpleType::getIdentifier);
        return property.type()
                .map(type -> type + valueType.map(value -> " (" + value + ")").orElse(""))
                .or(() -> valueType)
                .orElse("");
    }

    private boolean isGeometry(PropertyDescription property) {
        return property.target().map(GeometryType::of).isPresent();
    }

    private String pad(String value, int width) {
        return value + " ".repeat(Math.max(0, width - value.length()));
    }
}
