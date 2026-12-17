/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.util.schema;

import org.citydb.database.schema.GeometryType;
import org.citydb.database.schema.SimpleType;
import org.citydb.util.schema.PropertyDescription.Multiplicity;

import java.util.*;
import java.util.function.Consumer;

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

    public void buildList(List<TypeDescription> types, Consumer<String> consumer) {
        buildList("Feature types", TypeDescription.Kind.FEATURE_TYPE, types, consumer);
        buildList("Data types", TypeDescription.Kind.DATA_TYPE, types, consumer);
    }

    public void buildList(TypeDescription type, List<TypeDescription> types, Consumer<String> consumer) {
        Hierarchy hierarchy = new Hierarchy(type, types);
        List<TypeDescription> subTypes = new ArrayList<>();
        hierarchy.collect(type, subTypes);
        subTypes.sort(Comparator.comparing(TypeDescription::name));

        consumer.accept(getTitle(type.name() + " and its subtypes"));
        subTypes.forEach(subType -> consumer.accept(getLabel(subType)));
    }

    public void buildTree(List<TypeDescription> types, Consumer<String> consumer) {
        buildTree("Feature type hierarchy", TypeDescription.Kind.FEATURE_TYPE, types, consumer);
        buildTree("Data type hierarchy", TypeDescription.Kind.DATA_TYPE, types, consumer);
    }

    public void buildTree(TypeDescription type, List<TypeDescription> types, Consumer<String> consumer) {
        Hierarchy hierarchy = new Hierarchy(type, types);
        List<TypeDescription> chain = hierarchy.getChain(type);

        consumer.accept(getTitle("Hierarchy of " + type.name()));
        String prefix = "";
        for (int i = 0; i < chain.size(); i++) {
            TypeDescription current = chain.get(i);
            String marker = current.name().equals(type.name()) ? "* " : "";
            consumer.accept(i == 0
                    ? marker + getLabel(current)
                    : prefix + "`-- " + marker + getLabel(current));
            if (i > 0) {
                prefix += "    ";
            }
        }

        buildTree(type, prefix, hierarchy, consumer);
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
        type.genericAttributes().ifPresent(genericAttributes -> buildGenericAttributes(genericAttributes, consumer));
    }

    private void buildList(String title, TypeDescription.Kind kind, List<TypeDescription> types,
                           Consumer<String> consumer) {
        List<TypeDescription> candidates = types.stream()
                .filter(type -> type.kind() == kind)
                .sorted(Comparator.comparing(TypeDescription::name))
                .toList();
        if (!candidates.isEmpty()) {
            consumer.accept(getTitle(title));
            candidates.forEach(type -> consumer.accept(getLabel(type)));
        }
    }

    private void buildTree(String title, TypeDescription.Kind kind, List<TypeDescription> types,
                           Consumer<String> consumer) {
        List<TypeDescription> candidates = types.stream()
                .filter(type -> type.kind() == kind)
                .toList();
        if (!candidates.isEmpty()) {
            Hierarchy hierarchy = new Hierarchy(null, candidates);
            consumer.accept(getTitle(title));
            for (TypeDescription root : hierarchy.getRoots()) {
                consumer.accept(getLabel(root));
                buildTree(root, "", hierarchy, consumer);
            }
        }
    }

    private void buildTree(TypeDescription type, String prefix, Hierarchy hierarchy, Consumer<String> consumer) {
        List<TypeDescription> children = hierarchy.getChildren(type);
        for (int i = 0; i < children.size(); i++) {
            boolean isLast = i == children.size() - 1;
            consumer.accept(prefix + (isLast ? "`-- " : "|-- ") + getLabel(children.get(i)));
            buildTree(children.get(i), prefix + (isLast ? "    " : "|   "), hierarchy, consumer);
        }
    }

    private String getLabel(TypeDescription type) {
        return type.isTopLevel() ? type.name() + " (top-level)" : type.name();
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

    private void buildGenericAttributes(List<GenericAttributeDescription> genericAttributes,
                                        Consumer<String> consumer) {
        if (genericAttributes.isEmpty()) {
            consumer.accept("Generic attributes: none");
        } else {
            consumer.accept("Generic attributes:");
            buildGenericAttributes(genericAttributes, INDENT, getGenericNameWidth(genericAttributes, INDENT), consumer);
        }
    }

    private void buildGenericAttributes(List<GenericAttributeDescription> genericAttributes, String indent,
                                        int nameWidth, Consumer<String> consumer) {
        for (GenericAttributeDescription genericAttribute : genericAttributes) {
            consumer.accept(pad(indent + genericAttribute.name(), nameWidth) + COLUMN_SEPARATOR +
                    String.join(", ", genericAttribute.types()));
            buildGenericAttributes(genericAttribute.attributes(), indent + INDENT, nameWidth, consumer);
        }
    }

    private int getGenericNameWidth(List<GenericAttributeDescription> genericAttributes, String indent) {
        return genericAttributes.stream()
                .mapToInt(genericAttribute -> Math.max(indent.length() + genericAttribute.name().length(),
                        getGenericNameWidth(genericAttribute.attributes(), indent + INDENT)))
                .max().orElse(0);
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
        return (type.isAbstract() ? "abstract " : "") + (type.isTopLevel() ? "top-level " : "") + kind +
                type.objectClassId().map(objectClassId -> ", object class " + objectClassId).orElse("");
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

    private static class Hierarchy {
        private final Map<String, TypeDescription> types = new HashMap<>();
        private final Map<String, List<TypeDescription>> children = new HashMap<>();
        private final List<TypeDescription> roots = new ArrayList<>();

        Hierarchy(TypeDescription type, List<TypeDescription> types) {
            types.forEach(candidate -> this.types.put(candidate.name(), candidate));
            if (type != null) {
                this.types.putIfAbsent(type.name(), type);
            }

            for (TypeDescription candidate : this.types.values()) {
                if (candidate.superType().filter(this.types::containsKey).isPresent()) {
                    children.computeIfAbsent(candidate.superType().get(), k -> new ArrayList<>()).add(candidate);
                } else {
                    roots.add(candidate);
                }
            }

            Comparator<TypeDescription> comparator = Comparator.comparing(TypeDescription::name);
            children.values().forEach(list -> list.sort(comparator));
            roots.sort(comparator);
        }

        List<TypeDescription> getRoots() {
            return roots;
        }

        List<TypeDescription> getChildren(TypeDescription type) {
            return children.getOrDefault(type.name(), List.of());
        }

        List<TypeDescription> getChain(TypeDescription type) {
            LinkedList<TypeDescription> chain = new LinkedList<>();
            Set<String> visited = new HashSet<>();
            TypeDescription current = types.get(type.name());
            while (current != null && visited.add(current.name())) {
                chain.addFirst(current);
                current = current.superType().map(types::get).orElse(null);
            }

            return chain;
        }

        void collect(TypeDescription type, List<TypeDescription> result) {
            result.add(type);
            getChildren(type).forEach(child -> collect(child, result));
        }
    }
}
